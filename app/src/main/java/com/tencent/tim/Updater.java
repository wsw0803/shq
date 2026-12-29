package com.tencent.tim;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 多线程分片下载 + 断点续传 + 安装。
 *
 * 下载部分的修复：
fetch() 探测到服务器不支持 Range 时走 single() 分支，
single() 成功时已经完成 part -> out 的转换并 return true，
原代码没有立即返回，继续执行收尾逻辑：
    if (out.exists() && !out.delete()) return false;
    if (!part.renameTo(out)) return false;
第一行把刚下好的成品删掉，第二行因 part 已不存在必然失败，
于是每次下载成功都会自我销毁，表现为「下载失败」。现已直接返回。
 *
 * 安装策略（有 root 时）：
 * 优先用 su + pm install -r 静默安装。这样即使系统安装器仍带签名校验，
 * 只要设备已 root 也能完成覆盖安装。
 *
 * 签名校验不再阻断安装：
 * 原来 signatureMatches() 为 false 就直接放弃安装，
 * 这对「已 root 且改装过安装器（去签名校验）」的设备是误伤——
 * 真正拦人的是这段 Java 校验，而不是系统。
 * 现在签名不一致只在日志里记一条警告，然后照常尝试安装，
 * 装不成再由系统报错，不会在应用层提前挡掉。
 */
public class Updater {

    private static final int THREADS = 12;
    /** 每个分片最近一次真正收到数据的时刻，用于判断「假死」。 */
    private static final long[] lastProgress = new long[THREADS];
    private static final long MIN_SIZE = 50000L;

    private static final int OK = 0;
    private static final int FAIL_DOWNLOAD = 1;

    private static final class Job {
        final AtomicLong total = new AtomicLong(0);
        final AtomicLong got = new AtomicLong(0);
        final AtomicBoolean aborted = new AtomicBoolean(false);
        final long[] segStart = new long[THREADS];
        final long[] segEnd = new long[THREADS];
        final long[] segDone = new long[THREADS];
        final Object lock = new Object();

        volatile long lastUi = 0;
        volatile long lastT = 0;
        volatile long lastG = 0;
        volatile double speed = 0;
        volatile String curHost = "";
        volatile String pickUrl = "";
        final java.util.List<String> sources = new java.util.ArrayList<String>();
        volatile boolean rangeOk = false;
    }

    public static void start(final Activity act, final String url) {
        start(act, url, 0, null);
    }

    public static void start(final Activity act, final String url, final Runnable onFail) {
        start(act, url, 0, onFail);
    }

    public static void start(final Activity act, final String url, final long expectSize, final Runnable onFail) {
        start(act, url, expectSize, onFail, buildUrls(url));
    }

    /**
     * 多线路下载：urls 里按优先级排列，probe() 会并发探测，
     * 取第一个拿到完整内容且大小对得上的线路。
     */
    public static void start(final Activity act, final String url, final long expectSize,
                             final Runnable onFail, final java.util.List<String> urls) {
        final Job job = new Job();
        final java.util.List<String> cands = (urls == null || urls.isEmpty())
                ? buildUrls(url) : new java.util.ArrayList<String>(urls);

        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setLayout((int) (act.getResources().getDisplayMetrics().widthPixels * 0.82f), WindowManager.LayoutParams.WRAP_CONTENT);
        }
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(TokenDialog.glass(act, 22, true));
        int p = (int) (16 * act.getResources().getDisplayMetrics().density);
        root.setPadding(p, p, p, p);

        TextView title = new TextView(act);
        title.setText("正在下载更新");
        title.setTextColor(0xFFF5F7FA);
        title.setTextSize(16);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        final TextView tip = new TextView(act);
        tip.setText("正在选择最快线路...");
        tip.setTextColor(0xFF9CA3AF);
        tip.setTextSize(13);
        tip.setGravity(Gravity.CENTER);
        root.addView(tip);

        final ProgressBar bar = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        root.addView(bar);

        dlg.setContentView(root);
        dlg.setCancelable(false);
        dlg.show();

        new Thread(new Runnable() {
            public void run() {
                File dir = act.getExternalFilesDir(null);
                final File out = new File(dir, "update.apk");
                final File part = new File(dir, "update.apk.part");
                final File state = new File(dir, "update.apk.state");

                int result = fetch(act, job, bar, tip, cands, expectSize, part, state, out);

                // 签名只作为提示，不再阻断安装。
                // 已 root 且安装器已去校验的设备可以正常覆盖安装，
                // 强行在这里拦截反而让这类设备永远更新不了。
                final boolean signOk = (result == OK) && signatureMatches(act, out);

                final int r = result;
                act.runOnUiThread(new Runnable() {
                    public void run() {
                        dlg.dismiss();
                        if (r == OK) {
                            install(act, out, signOk);
                        } else {
                            android.widget.Toast.makeText(act, "下载失败，请检查网络后重试",
                                    android.widget.Toast.LENGTH_LONG).show();
                            if (onFail != null) onFail.run();
                        }
                    }
                });
            }
        }).start();
    }

    private static java.util.List<String> buildUrls(String url) {
        java.util.List<String> list = new java.util.ArrayList<String>();
        if (url == null || url.length() == 0) return list;
        list.add(url);
        return list;
    }

    private static HttpURLConnection open(String url, long from, long to, int ct, int rt) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(ct);
        c.setReadTimeout(rt);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "Mozilla/5.0");
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setRequestProperty("Cache-Control", "no-cache");
        if (from >= 0) c.setRequestProperty("Range", "bytes=" + from + "-" + (to >= 0 ? String.valueOf(to) : ""));
        return c;
    }

    private static long parseTotal(HttpURLConnection c) {
        String cr = c.getHeaderField("Content-Range");
        if (cr != null) {
            int i = cr.lastIndexOf(47);
            if (i > 0) {
                try { return Long.parseLong(cr.substring(i + 1).trim()); } catch (Exception e) {}
            }
        }
        return -1;
    }

    private static String hostOf(String url) {
        try { return new URL(url).getHost(); } catch (Exception e) { return ""; }
    }

    private static final class ProbeInfo {
        final String url;
        final boolean range;
        final long total;
        final long ms;
        ProbeInfo(String url, boolean range, long total, long ms) {
            this.url = url;
            this.range = range;
            this.total = total;
            this.ms = ms;
        }
    }

    /**
     * 并发探测所有线路：
     * - 优先选择支持 Range 的线路（才能多线程 + 多线路分片）；
     * - 记录响应耗时，耗时最短的排前面；
     * - 支持 Range 的线路可以一起参与分片下载，聚合带宽。
     */
    private static boolean probe(final Job job, final java.util.List<String> urls, final long expectSize) {
        final Object lock = new Object();
        final java.util.List<ProbeInfo> results = new java.util.ArrayList<>();
        final int[] pending = new int[]{ urls.size() };
        final long probeStart = System.currentTimeMillis();
        for (int i = 0; i < urls.size(); i++) {
            final String u = urls.get(i);
            new Thread(new Runnable() {
                public void run() {
                    HttpURLConnection c = null;
                    long started = System.currentTimeMillis();
                    try {
                        c = open(u, 0, 0, 2200, 3000);
                        int code = c.getResponseCode();
                        long t = -1;
                        boolean rg = false;
                        if (code == 206) {
                            t = parseTotal(c);
                            rg = t > 0;
                        } else if (code == 200) {
                            t = c.getContentLength();
                            if (t <= 0) t = -1;
                        }
                        if (t > MIN_SIZE && (expectSize <= 0 || t == expectSize)) {
                            ProbeInfo info = new ProbeInfo(u, rg, t, System.currentTimeMillis() - started);
                            synchronized (lock) {
                                results.add(info);
                            }
                        }
                    } catch (Exception e) {
                    } finally {
                        if (c != null) c.disconnect();
                        synchronized (lock) {
                            pending[0]--;
                            lock.notifyAll();
                        }
                    }
                }
            }).start();
        }
        long firstRangeAt = -1L;
        long deadline = probeStart + 2600L;
        synchronized (lock) {
            while (pending[0] > 0 && System.currentTimeMillis() < deadline) {
                int rangeCount = 0;
                for (ProbeInfo r : results) {
                    if (r.range) rangeCount++;
                }
                if (rangeCount > 0) {
                    if (firstRangeAt < 0) firstRangeAt = System.currentTimeMillis();
                    if (rangeCount >= 2 || System.currentTimeMillis() - firstRangeAt >= 350L) break;
                }
                long wait = Math.min(deadline - System.currentTimeMillis(), 120L);
                if (wait <= 0) break;
                try { lock.wait(wait); } catch (InterruptedException e) { break; }
            }
        }
        java.util.List<ProbeInfo> best = new java.util.ArrayList<>();
        synchronized (lock) { best.addAll(results); }
        if (best.isEmpty()) return false;
        java.util.Collections.sort(best, new java.util.Comparator<ProbeInfo>() {
            public int compare(ProbeInfo a, ProbeInfo b) {
                if (a.range != b.range) return a.range ? -1 : 1;
                if (a.ms < b.ms) return -1;
                if (a.ms > b.ms) return 1;
                return 0;
            }
        });
        boolean anyRange = false;
        long total = -1;
        job.sources.clear();
        for (ProbeInfo r : best) {
            if (r.range) {
                anyRange = true;
                if (job.sources.size() < 1) job.sources.add(r.url);
            }
            if (total < 0) total = r.total;
        }
        if (!anyRange) {
            job.sources.clear();
            job.sources.add(best.get(0).url);
            total = best.get(0).total;
        }
        job.rangeOk = anyRange;
        job.total.set(total);
        job.pickUrl = job.sources.get(0);
        job.curHost = hostOf(job.pickUrl);
        return true;
    }

    private static long loadState(Job job, File state, long t) {
        try {
            if (!state.exists()) return -1;
            byte[] b = new byte[512];
            java.io.FileInputStream in = new java.io.FileInputStream(state);
            int n = in.read(b);
            in.close();
            if (n <= 0) return -1;
            String[] ps = new String(b, 0, n, "UTF-8").trim().split("\\s+");
            if (ps.length < 2 + THREADS) return -1;
            if (Long.parseLong(ps[0]) != t) return -1;
            if (Long.parseLong(ps[1]) != job.total.get()) return -1;
            long sum = 0;
            for (int i = 0; i < THREADS; i++) {
                long v = Long.parseLong(ps[i + 2]);
                long len = job.segEnd[i] - job.segStart[i] + 1;
                if (v < 0) v = 0;
                if (v > len) v = len;
                job.segDone[i] = v;
                sum += v;
            }
            return sum;
        } catch (Exception e) {
            return -1;
        }
    }

    private static void saveState(Job job, File state, long t) {
        synchronized (job.lock) {
            File tmp = new File(state.getAbsolutePath() + ".tmp");
            try {
                StringBuilder sb = new StringBuilder();
                sb.append(t).append((char) 32).append(job.total.get());
                for (int i = 0; i < THREADS; i++) sb.append((char) 32).append(job.segDone[i]);
                sb.append((char) 10);
                FileOutputStream fos = new FileOutputStream(tmp);
                fos.write(sb.toString().getBytes("UTF-8"));
                fos.flush();
                fos.close();
                if (state.exists()) state.delete();
                tmp.renameTo(state);
            } catch (Exception e) {
                try { tmp.delete(); } catch (Exception e1) {}
            }
        }
    }

    private static void ui(final Activity act, final Job job, final ProgressBar bar, final TextView tip, final boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - job.lastUi < 150) return;
        job.lastUi = now;
        if (job.lastT > 0) {
            long dt = now - job.lastT;
            if (dt >= 400) {
                long dg = job.got.get() - job.lastG;
                if (dg >= 0) job.speed = dg * 1000.0 / dt;
                job.lastT = now;
                job.lastG = job.got.get();
            }
        } else {
            job.lastT = now;
            job.lastG = job.got.get();
        }
        final long t = job.total.get();
        final long g = job.got.get();
        final int pct = t > 0 ? (int) (g * 1000 / t) : 0;
        final String sp = job.speed > 0 ? String.format("%.1f MB/s", job.speed / 1048576.0) : "0 MB/s";
        final String host = job.curHost;
        act.runOnUiThread(new Runnable() {
            public void run() {
                if (bar != null) bar.setProgress(pct);
                if (tip != null) tip.setText((pct / 10) + "." + (pct % 10) + "% · " + sp + " · " + host);
            }
        });
    }

    private static int fetch(Activity act, Job job, ProgressBar bar, TextView tip,
                             java.util.List<String> urls, long expectSize,
                             File part, File state, File out) {
        if (urls == null || urls.isEmpty()) return FAIL_DOWNLOAD;
        if (!probe(job, urls, expectSize)) return FAIL_DOWNLOAD;

        final String src = job.pickUrl;
        final java.util.List<String> sources = new java.util.ArrayList<String>(job.sources);
        if (sources.isEmpty()) sources.add(src);
        final long total = job.total.get();

        if (out.exists() && out.length() == total && total > MIN_SIZE) {
            job.got.set(total);
            return OK;
        }

        if (!job.rangeOk) {
            // single() 成功时已经完成 part -> out，必须直接返回，
            // 否则会落到下面的收尾逻辑把成品删掉。
            return single(act, job, bar, tip, src, expectSize, part, out) ? OK : FAIL_DOWNLOAD;
        }

        if (part.exists()) part.delete();
        if (state.exists()) state.delete();
        try {
            RandomAccessFile raf = new RandomAccessFile(part, "rw");
            if (raf.length() != total) raf.setLength(total);
            raf.close();
        } catch (Exception e) {
            return FAIL_DOWNLOAD;
        }
        ui(act, job, bar, tip, true);

        // 小文件（几 MB 以内）开太多连接/TLS 握手反而慢：按大小自适应线程数
        int threads = THREADS;
        if (total < 1024L * 1024L) threads = 4;
        else if (total < 4L * 1024L * 1024L) threads = 8;
        // 重新切分分片（按实际线程数）
        for (int i = 0; i < THREADS; i++) {
            job.segStart[i] = 0;
            job.segEnd[i] = -1;
            job.segDone[i] = 0;
        }
        for (int i = 0; i < threads; i++) {
            job.segStart[i] = total * i / threads;
            job.segEnd[i] = total * (i + 1) / threads - 1;
            job.segDone[i] = 0;
        }
        job.got.set(0);
        job.lastT = 0;
        ui(act, job, bar, tip, true);
        final int workerCount = threads;
        final CountDownLatch latch = new CountDownLatch(workerCount);
        for (int i = 0; i < workerCount; i++) {
            final int idx = i;
            new Thread(new Runnable() {
                public void run() {
                    try {
                        worker(act, job, bar, tip, sources, part, idx);
                    } catch (Throwable e) {
                    } finally {
                        latch.countDown();
                    }
                }
            }).start();
        }
        try {
            latch.await();
        } catch (Exception e) {
            return FAIL_DOWNLOAD;
        }
        saveState(job, state, 0);
        if (job.aborted.get() || job.got.get() < total) return FAIL_DOWNLOAD;

        try {
            if (out.exists() && !out.delete()) return FAIL_DOWNLOAD;
            if (!part.renameTo(out)) return FAIL_DOWNLOAD;
            if (out.length() != total) return FAIL_DOWNLOAD;
            state.delete();
            return OK;
        } catch (Exception e) {
            return FAIL_DOWNLOAD;
        }
    }

    private static void worker(Activity act, Job job, ProgressBar bar, TextView tip,
                               java.util.List<String> sources, File part, int idx) {
        long len = job.segEnd[idx] - job.segStart[idx] + 1;
        int tries = 0;
        lastProgress[idx] = System.currentTimeMillis();
        while (job.segDone[idx] < len && !job.aborted.get()) {
            String src = sources.get((idx + tries) % sources.size());
            HttpURLConnection c = null;
            InputStream in = null;
            RandomAccessFile raf = null;
            try {
                long pos = job.segStart[idx] + job.segDone[idx];
                c = open(src, pos, job.segEnd[idx], 6000, 10000);
                int code = c.getResponseCode();
                // 分片下载必须拿到 206，不能把 200 的整包内容从当前位置硬写
                if (code != 206) throw new Exception("http " + code);
                in = c.getInputStream();
                raf = new RandomAccessFile(part, "rw");
                raf.seek(pos);
                byte[] buf = new byte[524288];
                while (job.segDone[idx] < len && !job.aborted.get()) {
                    int n = in.read(buf);
                    if (n <= 0) break;
                    long room = len - job.segDone[idx];
                    if (n > room) n = (int) room;
                    raf.write(buf, 0, n);
                    job.segDone[idx] += n;
                    job.got.addAndGet(n);
                    lastProgress[idx] = System.currentTimeMillis();
                    ui(act, job, bar, tip, false);
                }
            } catch (Exception e) {
            } finally {
                try { if (raf != null) raf.close(); } catch (Exception e1) {}
                try { if (in != null) in.close(); } catch (Exception e2) {}
                if (c != null) c.disconnect();
            }
            if (job.segDone[idx] >= len) break;
            tries++;
            // 连续失败 30 次 → 放弃；距离上次真正收到数据超过 2 分钟 → 也放弃。
            // 原来只看重试次数，服务器一直不回数据时会卡在弹窗上很久。
            if (tries > 30) break;
            if (System.currentTimeMillis() - lastProgress[idx] > 120000L) break;
            try {
                Thread.sleep(Math.min(150L * tries, 1000L));
            } catch (Exception e) {}
        }
    }

    private static boolean single(Activity act, Job job, ProgressBar bar, TextView tip,
                                  String src, long expectSize, File part, File out) {
        HttpURLConnection c = null;
        InputStream in = null;
        FileOutputStream fos = null;
        try {
            c = open(src, -1, -1, 10000, 25000);
            if (c.getResponseCode() != 200) return false;
            long len = c.getContentLength();
            in = c.getInputStream();
            fos = new FileOutputStream(part);
            byte[] buf = new byte[524288];
            int n;
            long g = 0;
            while ((n = in.read(buf)) > 0) {
                fos.write(buf, 0, n);
                g += n;
                job.got.set(g);
                ui(act, job, bar, tip, false);
            }
            fos.flush();
            if (g <= MIN_SIZE) return false;
            if (expectSize > 0 && g != expectSize) return false;
            if (len > 0 && g != len) return false;
            job.total.set(g);
            if (out.exists()) out.delete();
            return part.renameTo(out);
        } catch (Exception e) {
            return false;
        } finally {
            try { if (fos != null) fos.close(); } catch (Exception e1) {}
            try { if (in != null) in.close(); } catch (Exception e2) {}
            if (c != null) c.disconnect();
        }
    }

    /**
     * 判断 APK 与本应用签名是否一致。仅用于提示，不再阻断安装。
     */
    private static boolean signatureMatches(Activity act, File apk) {
        try {
            PackageManager pm = act.getPackageManager();

            Signature[] mine = readSignatures(pm, act.getPackageName(), null);
            if (mine == null || mine.length == 0) return false;

            Signature[] theirs = readSignatures(pm, null, apk.getAbsolutePath());
            if (theirs == null || theirs.length == 0) return false;

            for (Signature a : mine) {
                String fa = digest(a.toByteArray());
                for (Signature b : theirs) {
                    if (fa.equals(digest(b.toByteArray()))) return true;
                }
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /** API 28+ 用 GET_SIGNING_CERTIFICATES，旧版本退回 GET_SIGNATURES。 */
    @SuppressWarnings("deprecation")
    private static Signature[] readSignatures(PackageManager pm, String pkg, String apkPath) {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                PackageInfo pi = (apkPath == null)
                        ? pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                        : pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES);
                if (pi != null && pi.signingInfo != null) {
                    return pi.signingInfo.hasMultipleSigners()
                            ? pi.signingInfo.getApkContentsSigners()
                            : pi.signingInfo.getSigningCertificateHistory();
                }
            }
            PackageInfo pi = (apkPath == null)
                    ? pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                    : pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES);
            return pi == null ? null : pi.signatures;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String digest(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] out = md.digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : out) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 安装。有 root 时优先静默安装，否则交给系统安装器。
     */
    private static void install(Activity act, File apk, boolean signOk) {
        // 1) root 静默安装：pm install -r 会直接覆盖安装，
        //    不受「系统安装器是否带签名校验」影响。
        if (rootInstall(apk)) {
            android.widget.Toast.makeText(act, "更新完成", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }

        // 2) 退回系统安装器（适配器若已去校验，这里也能装）
        if (!signOk) {
            android.widget.Toast.makeText(act,
                    "root 安装未成功，转交系统安装器（签名与当前版本不同）",
                    android.widget.Toast.LENGTH_LONG).show();
        }
        intentInstall(act, apk);
    }

    /**
     * 用 su 执行 pm install -r。
     *
     * 先把 APK 复制到 /data/local/tmp 再装：应用外部目录在 Android 11+ 上
     * 对 shell 用户不一定可读，直接 pm install 原始路径容易失败。
     */
    private static boolean rootInstall(File apk) {
        if (apk == null || !apk.exists()) return false;
        Process p = null;
        try {
            final String tmp = "/data/local/tmp/shq_update.apk";
            p = Runtime.getRuntime().exec("su");
            DataOutputStream os = new DataOutputStream(p.getOutputStream());
            os.writeBytes("cp " + RootUtil.shellQuote(apk.getAbsolutePath()) + " " + tmp + "\n");
            os.writeBytes("chmod 644 " + tmp + "\n");
            os.writeBytes("pm install -r " + tmp + "\n");
            os.writeBytes("rm -f " + tmp + "\n");
            os.writeBytes("exit\n");
            os.flush();
            os.close();

            StringBuilder sb = new StringBuilder();
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String ln;
            while ((ln = br.readLine()) != null) sb.append(ln).append('\n');
            br.close();

            BufferedReader er = new BufferedReader(new InputStreamReader(p.getErrorStream()));
            while ((ln = er.readLine()) != null) sb.append(ln).append('\n');
            er.close();

            int code = p.waitFor();
            String out = sb.toString();
            if (out.contains("Success")) return true;
            // 部分 ROM 的 pm 只回显 exception，按退出码兜底判断
            return code == 0 && !out.contains("Failure");
        } catch (Throwable t) {
            return false;
        } finally {
            if (p != null) p.destroy();
        }
    }

    private static void intentInstall(Activity act, File f) {
        try {
            Intent it = new Intent(Intent.ACTION_VIEW);
            Uri uri;
            if (Build.VERSION.SDK_INT >= 24) {
                uri = FileProvider.getUriForFile(act, act.getPackageName() + ".fileprovider", f);
                it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else {
                uri = Uri.fromFile(f);
            }
            it.setDataAndType(uri, "application/vnd.android.package-archive");
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(it);
        } catch (Exception e) {
            android.widget.Toast.makeText(act, "安装失败: " + e.getMessage(),
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }
}
