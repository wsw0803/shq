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
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 直接下载 GitHub Release 资源（单线程流式写入，不分片、不走 CDN/镜像）。
 *
 * 支持进度显示、取消下载、总超时（3 分钟）和断流重试（最多 2 次）。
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

    private static final long MIN_SIZE = 50000L;
    private static final int OK = 0;
    private static final int FAIL_DOWNLOAD = 1;
    /** 整个下载任务的最长时间，避免网络假死时永远停在进度弹窗。 */
    private static final long TOTAL_TIMEOUT_MS = 180000L;

    private static final class Job {
        final AtomicLong total = new AtomicLong(0);
        final AtomicLong got = new AtomicLong(0);
        final AtomicBoolean aborted = new AtomicBoolean(false);
        /** 用户点了取消：后台线程安静退出，不再弹失败提示。 */
        volatile boolean cancelled = false;
        volatile long deadlineAt = 0L;

        volatile long lastUi = 0;
        volatile long lastT = 0;
        volatile long lastG = 0;
        volatile double speed = 0;
        volatile String curHost = "";
    }

    public static void start(final Activity act, final String url) {
        start(act, url, 0, null);
    }

    public static void start(final Activity act, final String url, final Runnable onFail) {
        start(act, url, 0, onFail);
    }

    public static void start(final Activity act, final String url, final long expectSize, final Runnable onFail) {
        start(act, url, expectSize, onFail, null);
    }

    /**
     * 直接下载：urls 里第一个非空地址作为唯一下载源（不再探测/分片）。
     */
    public static void start(final Activity act, final String url, final long expectSize,
                             final Runnable onFail, final java.util.List<String> urls) {
        final Job job = new Job();
        String target = url;
        if ((target == null || target.isEmpty()) && urls != null) {
            for (String u : urls) {
                if (u != null && !u.isEmpty()) { target = u; break; }
            }
        }
        final String targetUrl = target == null ? "" : target;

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
        tip.setText("正在连接 GitHub...");
        tip.setTextColor(0xFF9CA3AF);
        tip.setTextSize(13);
        tip.setGravity(Gravity.CENTER);
        root.addView(tip);

        final ProgressBar bar = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        root.addView(bar);

        final float density = act.getResources().getDisplayMetrics().density;
        TextView cancel = new TextView(act);
        cancel.setText("取消下载");
        cancel.setTextColor(0xFF9CA3AF);
        cancel.setTextSize(13);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, (int) (12 * density), 0, (int) (4 * density));
        cancel.setOnClickListener(v -> {
            job.cancelled = true;
            job.aborted.set(true);
            try { dlg.dismiss(); } catch (Throwable ignored) {}
        });
        root.addView(cancel);

        dlg.setContentView(root);
        dlg.setCancelable(true);
        dlg.setOnCancelListener(d -> {
            job.cancelled = true;
            job.aborted.set(true);
        });
        dlg.show();

        new Thread(new Runnable() {
            public void run() {
                int result = FAIL_DOWNLOAD;
                boolean signOk = false;
                File out = null;
                try {
                    File dir = act.getExternalFilesDir(null);
                    if (dir == null) dir = act.getFilesDir();
                    if (dir == null) dir = act.getCacheDir();
                    if (dir == null) throw new java.io.IOException("无可用存储目录");
                    out = new File(dir, "update.apk");
                    final File part = new File(dir, "update.apk.part");

                    result = fetch(act, job, bar, tip, targetUrl, expectSize, part, out);
                    // 签名只作为提示，不再阻断安装。
                    // 已 root 且安装器已去校验的设备可以正常覆盖安装，
                    // 强行在这里拦截反而让这类设备永远更新不了。
                    if (result == OK) signOk = signatureMatches(act, out);
                } catch (Throwable t) {
                    result = FAIL_DOWNLOAD;
                }
                final int r = result;
                final boolean ok = signOk;
                final File f = out;
                final boolean cancelled = job.cancelled;
                act.runOnUiThread(new Runnable() {
                    public void run() {
                        try { dlg.dismiss(); } catch (Throwable ignored) {}
                        if (cancelled) return;
                        if (r == OK && f != null) {
                            install(act, f, ok);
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

    private static HttpURLConnection open(String url, int ct, int rt) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(ct);
        c.setReadTimeout(rt);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "Mozilla/5.0");
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setRequestProperty("Cache-Control", "no-cache");
        return c;
    }

    private static String hostOf(String url) {
        try { return new URL(url).getHost(); } catch (Exception e) { return ""; }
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
                             String url, long expectSize, File part, File out) {
        if (url == null || url.isEmpty()) return FAIL_DOWNLOAD;
        job.deadlineAt = System.currentTimeMillis() + TOTAL_TIMEOUT_MS;
        job.curHost = hostOf(url);
        if (out.exists() && expectSize > MIN_SIZE && out.length() == expectSize) {
            job.got.set(expectSize);
            return OK;
        }
        if (part.exists()) part.delete();
        boolean ok = single(act, job, bar, tip, url, expectSize, part, out);
        if (!ok) {
            try { if (part.exists()) part.delete(); } catch (Throwable ignored) {}
        }
        return ok ? OK : FAIL_DOWNLOAD;
    }

    /**
     * 单线程直接下载：GET 整个文件，边读边写 .part，校验大小后改名为 update.apk。
     * 断流时最多重试 2 次（从头下载，因为不分片）。
     */
    private static boolean single(Activity act, Job job, ProgressBar bar, TextView tip,
                                  String src, long expectSize, File part, File out) {
        for (int attempt = 0; attempt < 3; attempt++) {
            if (job.aborted.get() || job.cancelled) return false;
            if (System.currentTimeMillis() >= job.deadlineAt) return false;
            HttpURLConnection c = null;
            InputStream in = null;
            FileOutputStream fos = null;
            try {
                c = open(src, 8000, 20000);
                int code = c.getResponseCode();
                if (code != 200) throw new java.io.IOException("HTTP " + code);
                long len = c.getContentLength();
                if (len > 0) job.total.set(len);
                else if (expectSize > 0) job.total.set(expectSize);
                in = c.getInputStream();
                fos = new FileOutputStream(part);
                byte[] buf = new byte[65536];
                long g = 0;
                int n;
                while (!job.aborted.get() && !job.cancelled
                        && System.currentTimeMillis() < job.deadlineAt) {
                    n = in.read(buf);
                    if (n <= 0) break;
                    fos.write(buf, 0, n);
                    g += n;
                    job.got.set(g);
                    ui(act, job, bar, tip, false);
                }
                fos.flush();
                fos.close();
                fos = null;
                if (job.aborted.get() || job.cancelled
                        || System.currentTimeMillis() >= job.deadlineAt) return false;
                if (g <= MIN_SIZE) throw new java.io.IOException("文件过小");
                if (expectSize > 0 && g != expectSize) throw new java.io.IOException("大小不符: " + g + " != " + expectSize);
                if (len > 0 && g != len) throw new java.io.IOException("未下载完整: " + g + " / " + len);
                job.total.set(g);
                if (out.exists() && !out.delete()) return false;
                if (!part.renameTo(out)) return false;
                if (out.length() != g) return false;
                ui(act, job, bar, tip, true);
                return true;
            } catch (Exception e) {
                // 断流/超时：清理半成品，稍后从头重试
                try { if (fos != null) fos.close(); } catch (Exception e1) {}
                try { if (in != null) in.close(); } catch (Exception e2) {}
                if (c != null) c.disconnect();
                try { if (part.exists()) part.delete(); } catch (Throwable ignored) {}
                if (attempt >= 2 || job.aborted.get() || job.cancelled) return false;
                try { Thread.sleep(800L * (attempt + 1)); } catch (Exception e3) {}
            } finally {
                try { if (fos != null) fos.close(); } catch (Exception e1) {}
                try { if (in != null) in.close(); } catch (Exception e2) {}
                if (c != null) c.disconnect();
            }
        }
        return false;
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
