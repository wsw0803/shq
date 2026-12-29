package com.tencent.tim;

import android.app.Dialog;
import android.content.DialogInterface;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public class TokenDialog {

    public interface OnPick {
        void onPick(TokenStore.Entry e);
    }

    /** 弹窗玻璃底：与全局同一套公式（naozhong 配色 + 可调圆角/透明度）。 */
    public static GradientDrawable glass(Context c, int radiusDp, boolean accent) {
        int g = Ui.prefs(c).getInt(Ui.KEY_GLASS, 40);
        int corner = Ui.prefs(c).getInt(Ui.KEY_CORNER, Ui.CORNER_DEFAULT);
        float op = Math.max(0, Math.min(100, g)) / 100f;
        float density = c.getResources().getDisplayMetrics().density;
        boolean light = Ui.isLightMode(c);
        int fill;
        int border;
        if (light) {
            fill = (int) ((0.04f + op * 0.66f) * 255f);
            border = (int) ((0.12f + op * 0.50f) * 255f);
            if (fill < 200) fill = 200;
            if (border < 90) border = 90;
        } else {
            fill = (int) ((0.02f + op * 0.28f) * 255f);
            border = (int) ((0.04f + op * 0.26f) * 255f);
            if (fill < 44) fill = 44;
            if (border < 60) border = 60;
        }
        // 圆角一律跟随全局设置（参数保留只为兼容旧调用），保证弹窗与主界面一致
        int rd = corner;
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(rd * density);
        d.setColor(Color.argb(Math.min(255, fill), 255, 255, 255));
        d.setStroke(Math.max(1, (int) density),
                accent ? 0x992B6CF6 : Color.argb(Math.min(255, border), 255, 255, 255));
        return d;
    }
    private static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density);
    }


            private static final java.util.List<String[]> _stage = new java.util.ArrayList<String[]>();

    public static void showChooseGameForTokens(final Context c, final TokenStore.ImportResult res) {
        if (c == null) return;
        if (res == null) { show(c, "", null); return; }
        _stage.clear();
        showChooseNext(c, res, res.unknownLines);
    }

    private static void showChooseNext(final Context c, final TokenStore.ImportResult res, final java.util.List<String> tokens) {
        if (tokens == null || tokens.isEmpty()) { finishImport(c, res); return; }
        final java.util.List<String> rest0 = new java.util.ArrayList<String>(tokens);
        final String line0 = rest0.get(0);
        final int total = rest0.size();
        final int autoCnt = res == null ? 0 : res.resolved.size();
        final TokenStore.Entry pe0 = TokenStore.parseLine(line0, "");
        String preview = (pe0 == null) ? line0 : ((pe0.time != null && pe0.time.length() > 0) ? pe0.time : ((pe0.accessToken == null || pe0.accessToken.length() == 0) ? (line0.length() > 40 ? line0.substring(0, 40) + "..." : line0) : pe0.accessToken));
        
        java.util.List<String> gl = new java.util.ArrayList<String>(TokenStore.importGames());
        for (String ag : TokenStore.allGames()) { if (ag != null && ag.length() > 0 && !gl.contains(ag)) gl.add(ag); }
        if (!gl.contains("其他")) gl.add("其他");
        final String[] games = gl.toArray(new String[0]);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(glass(c, 22, true));
        int p = dp(c, 16);
        root.setPadding(p, p, p, p);
        TextView title = new TextView(c);
        title.setText("逐条选择游戏标签");
        title.setTextColor(0xFFF5F7FA);
        title.setTextSize(17);
        title.setGravity(Gravity.CENTER);
        root.addView(title);
        TextView tip = new TextView(c);
        tip.setText("自动识别 " + autoCnt + " 条，需手动归类 " + total + " 条\n已归类 " + _stage.size() + " 条，当前: " + preview + "\n（全部选完并确认后才会写入，中途退出不会保存）");
        tip.setTextColor(0xFF8A9BB8);
        tip.setTextSize(11);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(c, 8), 0, dp(c, 12));
        root.addView(tip);
        TextView tokView = new TextView(c);
        tokView.setText("日期: " + preview);
        tokView.setTextColor(0xFF34D399);
        tokView.setTextSize(10); tokView.setTextIsSelectable(true);
        tokView.setGravity(Gravity.CENTER);
        tokView.setPadding(0, 0, 0, dp(c, 10));
        root.addView(tokView);
        final Dialog dlg = new Dialog(c);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (dlg.getWindow() != null) dlg.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        dlg.setOnKeyListener(new DialogInterface.OnKeyListener() {
            public boolean onKey(DialogInterface dialog, int keyCode, KeyEvent event) {
                if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    _stage.clear();
                    dlg.dismiss();
                    android.widget.Toast.makeText(c, "已取消，本次导入未写入任何内容", android.widget.Toast.LENGTH_SHORT).show();
                    show(c, "", null);
                    return true;
                }
                return false;
            }
        });
        LinearLayout cols = new LinearLayout(c);
        cols.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout colA = new LinearLayout(c);
        colA.setOrientation(LinearLayout.VERTICAL);
        LinearLayout colB = new LinearLayout(c);
        colB.setOrientation(LinearLayout.VERTICAL);
        cols.addView(colA, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        cols.addView(colB, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        for (int i = 0; i < games.length; i++) {
            final String g = games[i];
            TextView btn = new TextView(c);
            btn.setText(g);
            btn.setTextColor(0xFF22D3EE);
            btn.setTextSize(15);
            btn.setGravity(Gravity.CENTER);
            btn.setPadding(0, dp(c, 14), 0, dp(c, 14));
            btn.setBackground(glass(c, 12, false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(c, 4);
            lp.rightMargin = dp(c, 4);
            lp.bottomMargin = dp(c, 8);
            btn.setLayoutParams(lp);
            btn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    String aid2 = TokenStore.appidOfGame(g);
                    if (aid2 == null) aid2 = "";
                    if (aid2.isEmpty()) { String _u = (pe0 == null) ? null : TokenStore.appidOfUrl(pe0.raw); if (_u != null) aid2 = _u; }
                    if (aid2.isEmpty()) aid2 = firstAppid(line0);
                    if (aid2.isEmpty()) { askAppidForOne2(c, dlg, g, res, rest0); return; }
                    String now = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA).format(new java.util.Date());
                    String keep = (pe0 == null || pe0.raw.isEmpty()) ? line0 : TokenStore.joinLine(pe0.note, pe0.time.isEmpty() ? now : pe0.time, aid2, pe0.raw.replace("|", "%7C"), pe0.mode);
                    _stage.add(new String[]{g, keep});
                    dlg.dismiss();
                    showChooseNext(c, res, new java.util.ArrayList<String>(rest0.subList(1, rest0.size())));
                }
            });
            if (i % 2 == 0) colA.addView(btn); else colB.addView(btn);
        }
        root.addView(cols);
        TextView skip = new TextView(c);
        skip.setText("跳过这条");
        skip.setTextColor(0xFFFBBF24);
        skip.setTextSize(12);
        skip.setGravity(Gravity.CENTER);
        skip.setPadding(0, dp(c, 12), 0, 0);
        skip.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
                showChooseNext(c, res, new java.util.ArrayList<String>(rest0.subList(1, rest0.size())));
            }
        });
        root.addView(skip);
        TextView cancel = new TextView(c);
        cancel.setText("放弃本次导入");
        cancel.setTextColor(0xFFF87171);
        cancel.setTextSize(12);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, dp(c, 8), 0, 0);
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                _stage.clear();
                dlg.dismiss();
                android.widget.Toast.makeText(c, "已取消，未写入任何内容", android.widget.Toast.LENGTH_SHORT).show();
                show(c, "", null);
            }
        });
        root.addView(cancel);
        dlg.setContentView(root);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams wp = w.getAttributes();
            wp.width = (int) (c.getResources().getDisplayMetrics().widthPixels * 0.94f);
            wp.height = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.80f);
            w.setAttributes(wp);
        }
        dlg.show();
    }
    private static void askAppidForOne2(final Context c, final Dialog parent, final String g, final TokenStore.ImportResult res, final java.util.List<String> tokens) {
        final Dialog d = new Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setBackground(glass(c, 20, true));
        int p2 = dp(c, 16);
        r.setPadding(p2, p2, p2, p2);
        TextView t = new TextView(c);
        t.setText("请输入「" + g + "」的 appid（仅当前这条）");
        t.setTextColor(0xFFF5F7FA);
        t.setTextSize(14);
        t.setGravity(Gravity.CENTER);
        r.addView(t);
        final android.widget.EditText e = new android.widget.EditText(c);
        e.setHint("纯数字 appid");
        e.setTextColor(0xFFE6EEF8);
        e.setHintTextColor(0xFF8A9BB8);
        e.setTextSize(13);
        e.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        e.setBackground(glass(c, 12, false));
        r.addView(e);
        TextView ok = new TextView(c);
        ok.setText("确定并继续");
        ok.setTextColor(0xFF34D399);
        ok.setTextSize(14);
        ok.setGravity(Gravity.CENTER);
        ok.setPadding(0, dp(c, 14), 0, dp(c, 6));
        ok.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String aid = e.getText().toString().trim();
                if (aid.isEmpty()) { android.widget.Toast.makeText(c, "appid 不能为空", android.widget.Toast.LENGTH_SHORT).show(); return; }
                String line0 = tokens.get(0);
                TokenStore.Entry pe = TokenStore.parseLine(line0, "");
                String now = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA).format(new java.util.Date());
                String keep = (pe == null || pe.raw.isEmpty()) ? line0 : TokenStore.joinLine(pe.note, pe.time.isEmpty() ? now : pe.time, aid, pe.raw.replace("|", "%7C"), pe.mode);
                _stage.add(new String[]{g, keep});
                d.dismiss();
                if (parent != null && parent.isShowing()) parent.dismiss();
                showChooseNext(c, res, new java.util.ArrayList<String>(tokens.subList(1, tokens.size())));
            }
        });
        r.addView(ok);
        TextView no = new TextView(c);
        no.setText("取消");
        no.setTextColor(0xFF8A9BB8);
        no.setTextSize(12);
        no.setGravity(Gravity.CENTER);
        no.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { d.dismiss(); }
        });
        r.addView(no);
        d.setContentView(r);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams wp = w.getAttributes();
            wp.width = (int) (c.getResources().getDisplayMetrics().widthPixels * 0.86f);
            w.setAttributes(wp);
        }
        d.show();
    }

    private static void finishImport(final Context c, final TokenStore.ImportResult res) {
        java.util.List<String[]> all = new java.util.ArrayList<String[]>();
        if (res != null && res.resolved != null) all.addAll(res.resolved);
        all.addAll(_stage);
        _stage.clear();
        if (all.isEmpty()) {
            android.widget.Toast.makeText(c, "没有可保存的 Token", android.widget.Toast.LENGTH_SHORT).show();
            show(c, "", null);
            return;
        }
        int[] st = TokenStore.saveBatch(all);
        android.widget.Toast.makeText(c, "导入完成：新增 " + st[0] + " 条，已存在 " + st[1] + " 条" + (st[2] > 0 ? ("，失败 " + st[2] + " 条") : ""), android.widget.Toast.LENGTH_LONG).show();
        show(c, "", null);
    }

    public static void showChooseGameForTokens(final Context c, final java.util.List<String> tokens, final int added) {
        TokenStore.ImportResult r = new TokenStore.ImportResult();
        if (tokens != null) r.unknownLines.addAll(tokens);
        showChooseGameForTokens(c, r);
    }

    public static void show(final Context c, String game, final OnPick pick) {
        show(c, game, pick, c instanceof com.tencent.open.agent.AgentActivity);
    }

    public static void show(final Context c, String game, final OnPick pick, final boolean agentStyle) {
        try { TokenStore.cleanEmptyFiles(); } catch (Throwable _t) {}
        if (c == null) return;
        final OnPick cb = pick;
        // 上号页（AgentActivity，横屏）才排两列；主界面「查看 Token」始终单列、不旋转
        final boolean landscape = c.getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        final boolean twoColumns = agentStyle && landscape;
        final Dialog dlg = new Dialog(c);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(glass(c, 22, true));
        int pad = dp(c, 16);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(c);
        title.setText("Token 中心");
        title.setTextColor(0xFFF5F7FA);
        title.setTextSize(17);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        final TextView tip = new TextView(c);
        tip.setTextColor(0xFF8A9BB8);
        tip.setTextSize(11);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(c, 6), 0, dp(c, 8));
        root.addView(tip);

        final List<String> tabs = new ArrayList<String>();
        for (String g : TokenStore.sortedGames()) {
            if (!TokenStore.loadGame(g).isEmpty()) tabs.add(g);
        }

        HorizontalScrollView hs = new HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        final LinearLayout tabRow = new LinearLayout(c);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(tabRow);
        root.addView(hs);
        LinearLayout actionRow = new LinearLayout(c);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] acts = {"手动添加", "导出到Download", "导入文件"};
        for (int ai = 0; ai < acts.length; ai++) {
            final int idx = ai;
            TextView b = new TextView(c);
            b.setText(acts[ai]);
            b.setTextSize(11);
            b.setTextColor(0xFF22D3EE);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8));
            b.setBackground(glass(c, 10, false));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            blp.leftMargin = dp(c, 3);
            blp.rightMargin = dp(c, 3);
            b.setLayoutParams(blp);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (idx == 0) showAddDialog(c, dlg);
                    else if (idx == 1) {
                        int n = TokenStore.exportAll();
                        android.widget.Toast.makeText(c, n > 0 ? ("已导出 " + n + " 条 Token 汇总到 Download/WEI/数据.txt") : "没有可导出的数据", android.widget.Toast.LENGTH_LONG).show();
                    } else {
                        if (c instanceof MainActivity) {
                            ((MainActivity) c).startImportFilePicker();
                        } else {
                            android.widget.Toast.makeText(c, "无法启动文件选择器", android.widget.Toast.LENGTH_SHORT).show();
                        }
                        dlg.dismiss();
                    }
                }
            });
            actionRow.addView(b);
        }
        root.addView(actionRow);


        final ScrollView scroll = new ScrollView(c);
        final LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(c, 10), 0, 0);
        scroll.addView(box);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        final TextView[] last = new TextView[1];
        String tempInit = game;
        if (TextUtils.isEmpty(tempInit) || TokenStore.loadGame(tempInit).isEmpty()) {
            for (String tg : tabs) {
                if (!TokenStore.loadGame(tg).isEmpty()) {
                    tempInit = tg;
                    break;
                }
            }
        }
        if (TextUtils.isEmpty(tempInit) && !tabs.isEmpty()) {
            tempInit = tabs.get(0);
        }
        final String initial = tempInit;

        for (int i = 0; i < tabs.size(); i++) {
            final String g = tabs.get(i);
            final TextView tb = new TextView(c);
            tb.setText(g);
            tb.setTextSize(12);
            tb.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(c, 8);
            tb.setLayoutParams(lp);
            tb.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (last[0] != null) last[0].setBackground(glass(c, 12, false));
                    tb.setBackground(glass(c, 12, true));
                    last[0] = tb;
                    fill(c, box, tip, cb, dlg, g, twoColumns);
                }
            });
            if (g.equals(initial)) {
                tb.setBackground(glass(c, 12, true));
                last[0] = tb;
            } else {
                tb.setBackground(glass(c, 12, false));
            }
            tabRow.addView(tb);
        }

        if (tabs.isEmpty()) {
            tip.setText("");
        } else {
            fill(c, box, tip, cb, dlg, initial, twoColumns);
        }

        TextView close = new TextView(c);
        close.setText("关 闭");
        close.setTextColor(0xFF22D3EE);
        close.setTextSize(13);
        close.setGravity(Gravity.CENTER);
        close.setPadding(0, dp(c, 12), 0, dp(c, 4));
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { dlg.dismiss(); }
        });
        root.addView(close);

        final boolean agentFrosted = agentStyle && landscape;
        Window w = dlg.getWindow();
        final android.view.View blurTarget = (agentFrosted && c instanceof android.app.Activity)
                ? ((android.app.Activity) c).getWindow().getDecorView() : null;
        final boolean liveBlur = blurTarget != null && android.os.Build.VERSION.SDK_INT >= 31;
        final android.widget.ImageView frostedBg;
        if (agentFrosted) {
            // 上号页的 Token 页：整屏毛玻璃背景，内容卡片叠在模糊背景上
            android.widget.FrameLayout page = new android.widget.FrameLayout(c);
            page.setBackgroundColor(0x4D000000);
            frostedBg = new android.widget.ImageView(c);
            frostedBg.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
            page.addView(frostedBg, new android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
            page.addView(root, new android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
            dlg.setContentView(page);
            if (w != null) {
                w.setBackgroundDrawableResource(android.R.color.transparent);
                WindowManager.LayoutParams wp = w.getAttributes();
                wp.width = WindowManager.LayoutParams.MATCH_PARENT;
                wp.height = WindowManager.LayoutParams.MATCH_PARENT;
                wp.dimAmount = 0f;
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    wp.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
                }
                w.setAttributes(wp);
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    try {
                        w.setBackgroundBlurRadius(dp(c, 24));
                    } catch (Throwable ignored) {
                    }
                }
            }
        } else {
            frostedBg = null;
            dlg.setContentView(root);
            if (w != null) {
                w.setBackgroundDrawableResource(android.R.color.transparent);
                WindowManager.LayoutParams wp = w.getAttributes();
                wp.width = (int) (c.getResources().getDisplayMetrics().widthPixels * 0.92f);
                wp.height = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.78f);
                w.setAttributes(wp);
            }
        }

        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                if (liveBlur) {
                    try { blurTarget.setRenderEffect(null); } catch (Throwable ignored) {
                    }
                }
            }
        });

        if (agentFrosted && !liveBlur && c instanceof android.app.Activity
                && android.os.Build.VERSION.SDK_INT >= 26) {
            // Android 11 及以下没有 RenderEffect：抓一帧缩小的快照做模糊底图
            final android.app.Activity act = (android.app.Activity) c;
            final boolean[] shown = new boolean[1];
            final Runnable showNow = new Runnable() {
                @Override
                public void run() {
                    if (shown[0]) return;
                    shown[0] = true;
                    try { dlg.show(); } catch (Throwable ignored) {
                    }
                }
            };
            try {
                android.view.View decor = act.getWindow().getDecorView();
                final int dw = decor.getWidth();
                final int dh = decor.getHeight();
                if (dw <= 0 || dh <= 0) {
                    showNow.run();
                } else {
                    final android.graphics.Bitmap shot = android.graphics.Bitmap.createBitmap(
                            dw, dh, android.graphics.Bitmap.Config.ARGB_8888);
                    android.view.PixelCopy.request(act.getWindow(), shot,
                            new android.view.PixelCopy.OnPixelCopyFinishedListener() {
                                @Override
                                public void onPixelCopyFinished(int copyResult) {
                                    if (copyResult == android.view.PixelCopy.SUCCESS) {
                                        try {
                                            int sw = Math.max(1, dw / 12);
                                            int sh = Math.max(1, dh / 12);
                                            android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(shot, sw, sh, true);
                                            frostedBg.setImageBitmap(small);
                                            if (frostedBg.getDrawable() instanceof android.graphics.drawable.BitmapDrawable) {
                                                ((android.graphics.drawable.BitmapDrawable) frostedBg.getDrawable()).setFilterBitmap(true);
                                            }
                                            frostedBg.setAlpha(0.95f);
                                        } catch (Throwable ignored) {
                                        }
                                        try { shot.recycle(); } catch (Throwable ignored) {
                                        }
                                    }
                                    showNow.run();
                                }
                            }, new android.os.Handler(android.os.Looper.getMainLooper()));
                }
            } catch (Throwable t) {
                showNow.run();
            }
        } else {
            if (liveBlur) {
                try {
                    blurTarget.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                            26f, 26f, android.graphics.Shader.TileMode.CLAMP));
                } catch (Throwable ignored) {
                }
            }
            dlg.show();
        }
    }

    private static void fill(final Context c, final LinearLayout box, final TextView tip,
                             final OnPick cb, final Dialog dlg, final String game,
                             final boolean twoColumns) {
        box.removeAllViews();
        final List<TokenStore.Entry> list = TokenStore.loadGame(game);
        // 按时间正序：时间最早的排在最上面
        TokenStore.sortEntriesByTimeAsc(list);
        tip.setText(game + " · " + list.size() + " 个账号" + (cb == null ? "" : " · 点击即登录"));
        if (list.isEmpty()) {
            return;
        }
        if (!twoColumns) {
            for (TokenStore.Entry e : list) box.addView(card(c, e, cb, dlg));
            return;
        }
        int gap = dp(c, 8);
        LinearLayout gridRow = null;
        for (int i = 0; i < list.size(); i++) {
            TokenStore.Entry e = list.get(i);
            if (i % 2 == 0) {
                gridRow = new LinearLayout(c);
                gridRow.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = gap;
                box.addView(gridRow, rlp);
            }
            View cv = card(c, e, cb, dlg);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i % 2 == 0) {
                clp.rightMargin = gap / 2;
            } else {
                clp.leftMargin = gap / 2;
            }
            cv.setLayoutParams(clp);
            gridRow.addView(cv);
            if (i % 2 == 1) gridRow = null;
        }
        if (gridRow != null) {
            View spacer = new View(c);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, 1, 1f);
            slp.leftMargin = gap / 2;
            gridRow.addView(spacer, slp);
        }
    }

    private static View card(final Context c, final TokenStore.Entry e, final OnPick cb, final Dialog dlg) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(glass(c, 14, false));
        int p = dp(c, 12);
        card.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 10);
        card.setLayoutParams(lp);

        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView head = new TextView(c);
        head.setText(TextUtils.isEmpty(e.time) ? "未记录时间" : e.time);
        head.setTextColor(0xFF34D399);
        head.setTextSize(11);
        info.addView(head);

        TextView tk = new TextView(c);
        tk.setText("access_token  " + e.shortToken());
        tk.setTextColor(0xFFE6EEF8);
        tk.setTextSize(10);
        tk.setPadding(0, dp(c, 4), 0, dp(c, 6));
        info.addView(tk);

        // 不管有没有备注都保留同一行备注位置：没有备注时直接空一行，不显示“备注: 无”
        TextView nt = new TextView(c);
        nt.setText(TextUtils.isEmpty(e.note) ? "" : ("备注: " + e.note));
        nt.setTextColor(0xFFFBBF24);
        nt.setTextSize(11);
        nt.setSingleLine(true);
        nt.setEllipsize(TextUtils.TruncateAt.END);
        nt.setMinHeight(dp(c, 18));
        nt.setPadding(0, 0, 0, dp(c, 6));
        info.addView(nt);
        body.addView(info);

        // 右侧操作列：复制本账号 / 备注 / 删除 依次竖排
        LinearLayout actions = new LinearLayout(c);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setGravity(Gravity.END);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.leftMargin = dp(c, 8);
        actions.setLayoutParams(alp);

        TextView copy = new TextView(c);
        copy.setText("复制本账号");
        copy.setTextColor(0xFF34D399);
        copy.setTextSize(12);
        copy.setGravity(Gravity.END);
        copy.setPadding(dp(c, 8), dp(c, 4), 0, dp(c, 4));
        copy.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { TokenStore.copy(e.game + "账号", segment(e), c); }
        });
        actions.addView(copy);

        TextView noteBtn = new TextView(c);
        noteBtn.setText("备注");
        noteBtn.setTextColor(0xFFFBBF24);
        noteBtn.setTextSize(12);
        noteBtn.setGravity(Gravity.END);
        noteBtn.setPadding(dp(c, 8), dp(c, 4), 0, dp(c, 4));
        noteBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showNoteDialog(c, e, dlg, cb); }
        });
        actions.addView(noteBtn);

        TextView del = new TextView(c);
        del.setText("删除");
        del.setTextColor(0xFFF87171);
        del.setTextSize(12);
        del.setGravity(Gravity.END);
        del.setPadding(dp(c, 8), dp(c, 4), 0, dp(c, 4));
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmDelete(c, e, dlg, cb); }
        });
        actions.addView(del);

        if (cb != null) {
            TextView use = new TextView(c);
            use.setText("用此账号登录 →");
            use.setTextColor(0xFF22D3EE);
            use.setTextSize(12);
            use.setGravity(Gravity.END);
            use.setPadding(dp(c, 8), dp(c, 4), 0, dp(c, 4));
            use.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { dlg.dismiss(); cb.onPick(e); }
            });
            actions.addView(use);
        }

        body.addView(actions);
        card.addView(body);
        return card;
    }

    private static void confirmDelete(final Context c, final TokenStore.Entry e, final Dialog parent, final OnPick cb) {
        final Dialog d = new Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(glass(c, 20, true));
        int p = dp(c, 18);
        root.setPadding(p, p, p, p);
        TextView t = new TextView(c);
        t.setText("确认删除这个账号？");
        t.setTextColor(0xFFF5F7FA);
        t.setTextSize(15);
        t.setGravity(Gravity.CENTER);
        root.addView(t);
        TextView sub = new TextView(c);
        sub.setText((e.game == null ? "" : e.game) + "  " + e.shortToken() + "\n删除后不可恢复");
        sub.setTextColor(0xFF8A9BB8);
        sub.setTextSize(11);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(c, 8), 0, dp(c, 16));
        root.addView(sub);
        LinearLayout btns = new LinearLayout(c);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = new TextView(c);
        cancel.setText("取消");
        cancel.setTextColor(0xFF8A9BB8);
        cancel.setTextSize(13);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, dp(c, 10), 0, dp(c, 10));
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { d.dismiss(); }
        });
        TextView ok = new TextView(c);
        ok.setText("确认删除");
        ok.setTextColor(0xFFF87171);
        ok.setTextSize(13);
        ok.setGravity(Gravity.CENTER);
        ok.setPadding(0, dp(c, 10), 0, dp(c, 10));
        ok.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean done = TokenStore.deleteEntryByLine(e.game, e.line);
                d.dismiss();
                android.widget.Toast.makeText(c, done ? "已删除" : "删除失败", android.widget.Toast.LENGTH_SHORT).show();
                if (done) {
                    if (parent != null) parent.dismiss();
                    show(c, TokenStore.nextGameWithAccounts(e.game), cb);
                }
            }
        });
        btns.addView(cancel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btns.addView(ok, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(btns);
        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams wp = w.getAttributes();
            wp.width = (int) (c.getResources().getDisplayMetrics().widthPixels * 0.78f);
            w.setAttributes(wp);
        }
        d.show();
    }


    private static void showNoteDialog(final Context c, final TokenStore.Entry e, final Dialog parent, final OnPick cb) {
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(c);
        b.setTitle("设置备注");
        final android.widget.EditText et = new android.widget.EditText(c);
        et.setText(e.note);
        et.setHint("输入备注...");
        et.setTextColor(0xFFE6EEF8);
        et.setHintTextColor(0xFF8A9BB8);
        b.setView(et);
        b.setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface dialog, int which) {
                String newNote = et.getText().toString().trim();
                boolean done = TokenStore.updateNote(e.game, e.accessToken, newNote);
                android.widget.Toast.makeText(c, done ? "备注已保存" : "保存失败", android.widget.Toast.LENGTH_SHORT).show();
                if (done) {
                    e.note = newNote;
                    if (parent != null && parent.isShowing()) parent.dismiss();
                    show(c, e.game, cb);
                }
            }
        });
        b.setNegativeButton("取消", null);
        android.app.AlertDialog ad = b.show(); if (ad.getWindow() != null) ad.getWindow().setBackgroundDrawable(glass(c, 22, true));
    }

    public static String segment(TokenStore.Entry e) {
        // 复制文本必须能被 parseAnyInput/parseLine 无损还原：
        // 「备注+时间 | 游戏名 | url | 模式」在读回时，游戏名若不在已知游戏列表里
        // 会被当成备注（备注为空时备注还会被游戏名污染），所以直接复用存档行格式。
        return TokenStore.copyableLine(e);
    }

    // ===== Token 密钥弹窗公共工具 =====

    /** 回到主线程执行（c 是 Activity 时走 runOnUiThread，否则 post 到主线程 Looper）。 */
    private static void uiPost(final Context c, final Runnable r) {
        if (r == null) return;
        if (c instanceof android.app.Activity) {
            ((android.app.Activity) c).runOnUiThread(r);
        } else {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(r);
        }
    }

    /** 主线程 Toast（吞掉 Context 失效等异常）。 */
    private static void toastUi(final Context c, final String msg) {
        if (c == null) return;
        try {
            android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    /** 指纹验证是否可用：只有 Activity 才可能可用。 */
    private static boolean fingerprintAvailable(final Context c) {
        if (!(c instanceof android.app.Activity)) return false;
        try {
            return FingerprintAuth.isAvailable(c);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 密钥输入框统一样式（密码掩码、单行）。 */
    private static android.widget.EditText keyInput(final Context c, final String hint) {
        android.widget.EditText et = new android.widget.EditText(c);
        et.setHint(hint);
        et.setTextColor(0xFFE6EEF8);
        et.setHintTextColor(0xFF8A9BB8);
        et.setTextSize(13);
        et.setSingleLine(true);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        et.setBackground(glass(c, 12, false));
        return et;
    }

    /** 弹窗内容滚动容器：透明玻璃底，最大高度约屏高 82%，小屏可滚动不裁切。 */
    private static ScrollView keyScroll(final Context c, final LinearLayout root) {
        final int maxH = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.82f);
        ScrollView sv = new ScrollView(c) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int hSpec = MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST);
                super.onMeasure(widthMeasureSpec, hSpec);
            }
        };
        sv.setBackground(glass(c, 20, true));
        int p = dp(c, 16);
        sv.setPadding(p, p, p, p);
        sv.addView(root, new ScrollView.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    private static TextView keyText(final Context c, final String text, final int color, final float sizeSp) {
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(sizeSp);
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    /** 展示弹窗：宽屏宽 0.88，高度 WRAP_CONTENT（内容由 ScrollView 限制最大高度）。 */
    private static void showKeyDialogWindow(final Context c, final Dialog d, final ScrollView sv) {
        d.setContentView(sv);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams wp = w.getAttributes();
            wp.width = (int) (c.getResources().getDisplayMetrics().widthPixels * 0.88f);
            wp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            w.setAttributes(wp);
        }
        d.show();
    }

    /**
     * 校验当前密钥（纯 CPU，放后台线程）；不通过或留空时尝试系统指纹验证。
     * 验证通过后在主线程调用 onAuthorized；失败/取消时重置 busy 并 Toast 提示。
     */
    private static void verifyCurrentKeyThenAuthorize(final Context c, final Dialog d, final String typedKey,
                                                      final boolean fpAvail, final boolean[] busy,
                                                      final Runnable onAuthorized) {
        new Thread(new Runnable() {
            public void run() {
                boolean verified = false;
                if (!TextUtils.isEmpty(typedKey)) {
                    try {
                        verified = TokenStore.verifyEncryptionKey(typedKey);
                    } catch (Throwable t) {
                        verified = false;
                    }
                }
                final boolean verifiedFinal = verified;
                uiPost(c, new Runnable() {
                    public void run() {
                        if (verifiedFinal) {
                            if (onAuthorized != null) onAuthorized.run();
                            return;
                        }
                        // 弹窗已关闭或页面正在结束时，不再弹出指纹验证
                        if (d != null && !d.isShowing()) {
                            if (busy != null) busy[0] = false;
                            return;
                        }
                        if (c instanceof android.app.Activity
                                && (((android.app.Activity) c).isFinishing()
                                || (((android.app.Activity) c).isDestroyed()))) {
                            if (busy != null) busy[0] = false;
                            return;
                        }
                        if (fpAvail && c instanceof android.app.Activity) {
                            try {
                                FingerprintAuth.authenticate((android.app.Activity) c,
                                        "验证 Token 密钥", "请验证已录入的指纹以继续",
                                        new FingerprintAuth.Callback() {
                                            public void onSuccess() {
                                                if (onAuthorized != null) onAuthorized.run();
                                            }

                                            public void onError(String message) {
                                                if (busy != null) busy[0] = false;
                                                if (d != null) d.setCancelable(true);
                                                toastUi(c, TextUtils.isEmpty(message) ? "指纹验证未通过" : message);
                                            }
                                        });
                                return;
                            } catch (Throwable ignored) {
                                // 指纹启动失败，按不可用处理
                            }
                        }
                        if (busy != null) busy[0] = false;
                        if (d != null) d.setCancelable(true);
                        if (fpAvail) {
                            toastUi(c, TextUtils.isEmpty(typedKey)
                                    ? "请输入当前密钥，或使用已录入的指纹验证"
                                    : "当前密钥不正确，且指纹验证未通过");
                        } else if (TextUtils.isEmpty(typedKey)) {
                            toastUi(c, "请输入当前密钥");
                        } else {
                            toastUi(c, "当前密钥不正确");
                        }
                    }
                });
            }
        }).start();
    }

    /** 后台重加密所有 Token 与 .bak，完成后回主线程收尾。 */
    private static void doSetEncryptionKey(final Context c, final Dialog d, final String newKey,
                                           final String currentKey,
                                           final Runnable onDone, final boolean[] busy) {
        new Thread(new Runnable() {
            public void run() {
                boolean ok = false;
                String err = null;
                try {
                    ok = TokenStore.setEncryptionKey(newKey, currentKey);
                    err = TokenStore.lastError;
                } catch (Throwable t) {
                    ok = false;
                    err = String.valueOf(t);
                }
                final boolean okFinal = ok;
                final String errFinal = err;
                uiPost(c, new Runnable() {
                    public void run() {
                        if (okFinal) {
                            try {
                                if (d != null && d.isShowing()) d.dismiss();
                            } catch (Throwable ignored) {
                            }
                            toastUi(c, "Token 密钥已更新");
                            if (onDone != null) onDone.run();
                        } else {
                            if (busy != null) busy[0] = false;
                            if (d != null) d.setCancelable(true);
                            toastUi(c, "设置失败: " + (TextUtils.isEmpty(errFinal) ? "未知错误" : errFinal));
                        }
                    }
                });
            }
        }).start();
    }

    /** 后台解密所有 Token 与 .bak 为明文并删除密钥，完成后回主线程收尾。 */
    private static void doClearEncryptionKey(final Context c, final Dialog d, final String currentKey,
                                             final Runnable onDone, final boolean[] busy) {
        new Thread(new Runnable() {
            public void run() {
                boolean ok = false;
                String err = null;
                try {
                    ok = TokenStore.clearEncryptionKey(currentKey);
                    err = TokenStore.lastError;
                } catch (Throwable t) {
                    ok = false;
                    err = String.valueOf(t);
                }
                final boolean okFinal = ok;
                final String errFinal = err;
                uiPost(c, new Runnable() {
                    public void run() {
                        if (okFinal) {
                            try {
                                if (d != null && d.isShowing()) d.dismiss();
                            } catch (Throwable ignored) {
                            }
                            toastUi(c, "Token 密钥已清除，Token 将以明文保存");
                            if (onDone != null) onDone.run();
                        } else {
                            if (busy != null) busy[0] = false;
                            if (d != null) d.setCancelable(true);
                            toastUi(c, "清除失败: " + (TextUtils.isEmpty(errFinal) ? "未知错误" : errFinal));
                        }
                    }
                });
            }
        }).start();
    }

    /** 设置 Token 密钥：外观与「手动添加 Token」一致。 */
    public static void showKeyDialog(final Context c, final Runnable onDone) {
        if (c == null) return;
        final boolean hasKey = TokenStore.hasEncryptionKey();
        final boolean fpAvail = fingerprintAvailable(c);
        final boolean[] busy = new boolean[1];

        final Dialog d = new Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);

        TextView title = keyText(c, "设置 Token 密钥", 0xFFF5F7FA, 16);
        title.setPadding(0, 0, 0, dp(c, 8));
        root.addView(title);

        final android.widget.EditText etCurrent;
        if (hasKey) {
            TextView curLabel = keyText(c, "当前密钥", 0xFFB9C6DA, 12);
            curLabel.setGravity(Gravity.START);
            curLabel.setPadding(0, 0, 0, dp(c, 4));
            root.addView(curLabel);
            etCurrent = keyInput(c, "输入当前密钥（用于验证）");
            root.addView(etCurrent);
            TextView curTip = keyText(c, "输入当前密钥验证；忘记时可使用系统指纹验证", 0xFF8A9BB8, 11);
            curTip.setGravity(Gravity.START);
            curTip.setPadding(0, dp(c, 6), 0, dp(c, 10));
            root.addView(curTip);
        } else {
            etCurrent = null;
        }

        final android.widget.EditText etNew = keyInput(c, "输入新密钥");
        root.addView(etNew);

        final android.widget.EditText etConfirm = keyInput(c, "再次输入新密钥");
        LinearLayout.LayoutParams cflp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cflp.topMargin = dp(c, 8);
        etConfirm.setLayoutParams(cflp);
        root.addView(etConfirm);

        TextView save = keyText(c, "保存新密钥", 0xFF34D399, 14);
        save.setPadding(0, dp(c, 16), 0, dp(c, 8));
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (busy[0]) return;
                final String k1 = etNew.getText().toString().trim();
                final String k2 = etConfirm.getText().toString().trim();
                if (k1.isEmpty()) {
                    toastUi(c, "新密钥不能为空");
                    return;
                }
                if (!k1.equals(k2)) {
                    toastUi(c, "两次输入的新密钥不一致");
                    return;
                }
                busy[0] = true;
                d.setCancelable(false);
                final String typed = etCurrent == null ? "" : etCurrent.getText().toString().trim();
                final Runnable doSet = new Runnable() {
                    public void run() {
                        if (!d.isShowing()) {
                            busy[0] = false;
                            return;
                        }
                        doSetEncryptionKey(c, d, k1, typed, onDone, busy);
                    }
                };
                if (hasKey) {
                    verifyCurrentKeyThenAuthorize(c, d, typed, fpAvail, busy, doSet);
                } else {
                    // 首次设置密钥：还没有已保存的密钥可验证，直接执行，不需要指纹验证
                    doSet.run();
                }
            }
        });
        root.addView(save);

        if (hasKey) {
            TextView clear = keyText(c, "清除 Token 密钥", 0xFFF87171, 14);
            clear.setPadding(0, dp(c, 4), 0, dp(c, 8));
            clear.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (busy[0]) return;
                    busy[0] = true;
                    d.setCancelable(false);
                    final String typed = etCurrent == null ? "" : etCurrent.getText().toString().trim();
                    verifyCurrentKeyThenAuthorize(c, d, typed, fpAvail, busy, new Runnable() {
                        public void run() {
                            if (!d.isShowing()) {
                                busy[0] = false;
                                return;
                            }
                            doClearEncryptionKey(c, d, typed, onDone, busy);
                        }
                    });
                }
            });
            root.addView(clear);
        }

        TextView cancel = keyText(c, "取消", 0xFF8A9BB8, 12);
        cancel.setPadding(0, dp(c, 8), 0, dp(c, 4));
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (busy[0]) return;
                d.dismiss();
            }
        });
        root.addView(cancel);

        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                FingerprintAuth.cancel();
            }
        });
        showKeyDialogWindow(c, d, keyScroll(c, root));
    }

    /** 清除 Token 密钥：仅已设置密钥时可用，需先验证当前密钥或系统指纹。 */
    public static void showClearKeyDialog(final Context c, final Runnable onDone) {
        if (c == null) return;
        if (!TokenStore.hasEncryptionKey()) {
            toastUi(c, "当前未设置 Token 密钥，Token 已明文保存");
            return;
        }
        final boolean fpAvail = fingerprintAvailable(c);
        final boolean[] busy = new boolean[1];

        final Dialog d = new Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);

        TextView title = keyText(c, "清除 Token 密钥", 0xFFF5F7FA, 16);
        title.setPadding(0, 0, 0, dp(c, 8));
        root.addView(title);

        TextView hint = keyText(c, "清除后所有 Token 和 .bak 备份将改为明文保存", 0xFF8A9BB8, 11);
        hint.setPadding(0, 0, 0, dp(c, 12));
        root.addView(hint);

        TextView curLabel = keyText(c, "当前密钥", 0xFFB9C6DA, 12);
        curLabel.setGravity(Gravity.START);
        curLabel.setPadding(0, 0, 0, dp(c, 4));
        root.addView(curLabel);

        final android.widget.EditText etCurrent = keyInput(c, "输入当前密钥（用于验证）");
        root.addView(etCurrent);

        TextView curTip = keyText(c, "输入当前密钥验证；忘记时可使用系统指纹验证", 0xFF8A9BB8, 11);
        curTip.setGravity(Gravity.START);
        curTip.setPadding(0, dp(c, 6), 0, dp(c, 4));
        root.addView(curTip);

        TextView ok = keyText(c, "确认清除", 0xFFF87171, 14);
        ok.setPadding(0, dp(c, 16), 0, dp(c, 8));
        ok.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (busy[0]) return;
                busy[0] = true;
                d.setCancelable(false);
                final String typed = etCurrent.getText().toString().trim();
                verifyCurrentKeyThenAuthorize(c, d, typed, fpAvail, busy, new Runnable() {
                    public void run() {
                        if (!d.isShowing()) {
                            busy[0] = false;
                            return;
                        }
                        doClearEncryptionKey(c, d, typed, onDone, busy);
                    }
                });
            }
        });
        root.addView(ok);

        TextView cancel = keyText(c, "取消", 0xFF8A9BB8, 12);
        cancel.setPadding(0, dp(c, 8), 0, dp(c, 4));
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (busy[0]) return;
                d.dismiss();
            }
        });
        root.addView(cancel);

        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                FingerprintAuth.cancel();
            }
        });
        showKeyDialogWindow(c, d, keyScroll(c, root));
    }

    /** 导入文件时检测到加密内容：弹出密钥输入框。 */
    public interface OnImportKey {
        void onKey(String key);
    }

    public static void showImportKeyDialog(final Context c, final String fileName, final OnImportKey cb) {
        if (c == null || cb == null) return;
        final Dialog d = new Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        TextView title = keyText(c, "导入加密 Token 文件", 0xFFF5F7FA, 16);
        title.setPadding(0, 0, 0, dp(c, 8));
        root.addView(title);
        TextView hint = keyText(c, "检测到该文件已加密，请输入密钥解密后导入"
                + (TextUtils.isEmpty(fileName) ? "" : "\n" + fileName), 0xFF8A9BB8, 11);
        hint.setPadding(0, 0, 0, dp(c, 12));
        root.addView(hint);
        final android.widget.EditText et = keyInput(c, "输入密钥");
        root.addView(et);
        TextView ok = keyText(c, "解密并导入", 0xFF34D399, 14);
        ok.setPadding(0, dp(c, 16), 0, dp(c, 8));
        ok.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String key = et.getText().toString().trim();
                if (key.isEmpty()) {
                    toastUi(c, "密钥不能为空");
                    return;
                }
                d.dismiss();
                cb.onKey(key);
            }
        });
        root.addView(ok);
        TextView cancel = keyText(c, "取消", 0xFF8A9BB8, 12);
        cancel.setPadding(0, dp(c, 8), 0, dp(c, 4));
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { d.dismiss(); }
        });
        root.addView(cancel);
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                FingerprintAuth.cancel();
            }
        });
        showKeyDialogWindow(c, d, keyScroll(c, root));
    }

    /** 手动添加：把（已解密的）文本按行解析并保存到指定游戏，支持一行或多行 Token。 */
    private static void saveManualTokens(final Context c, final Dialog d, final Dialog parent,
                                         final String text, final String note, final String game) {
        String[] lines = text.split("\\r?\\n");
        int added = 0, dup = 0, fail = 0;
        String firstNoAppid = null;
        String now = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA).format(new java.util.Date());
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i] == null ? "" : lines[i].trim();
            if (line.isEmpty()) continue;
            TokenStore.Entry pe = TokenStore.parseAnyInput(line);
            if (pe == null || pe.accessToken == null || pe.accessToken.length() < 4) { fail++; continue; }
            if (pe.accessToken.matches("[0-9]+") || pe.accessToken.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}.*")) { fail++; continue; }
            String time = (pe.time != null && pe.time.length() > 0) ? pe.time : now;
            String n = note;
            if (n.isEmpty() && pe.note != null && !pe.note.trim().isEmpty()) n = pe.note.trim();
            String aid = pe.appid;
            if (aid == null || aid.isEmpty()) aid = TokenStore.appidOfGame(game);
            String rawSafe = pe.raw.replace("|", "%7C");
            String mode = (pe.mode == null || pe.mode.isEmpty()) ? "capture" : pe.mode;
            boolean aidOk = aid != null && aid.length() > 0;
            if (aidOk) { for (int k = 0; k < aid.length(); k++) if (!Character.isDigit(aid.charAt(k))) { aidOk = false; break; } }
            if (!aidOk) {
                if (firstNoAppid == null) firstNoAppid = TokenStore.joinLine(n, time, "", rawSafe, mode);
                continue;
            }
            int rc = TokenStore.addEntry(game, TokenStore.joinLine(n, time, aid, rawSafe, mode));
            if (rc == 1) added++; else if (rc == 0) dup++; else fail++;
        }
        if (firstNoAppid != null) {
            d.dismiss();
            if (parent != null) parent.dismiss();
            java.util.List<String> one = new java.util.ArrayList<String>();
            one.add(firstNoAppid);
            showChooseGameForTokens(c, one, 0);
            return;
        }
        if (added == 0 && dup == 0 && fail > 0) {
            toastUi(c, "未识别到有效 token");
            return;
        }
        String msg = "已保存 " + added + " 条到 " + game;
        if (dup > 0) msg += "，已存在 " + dup + " 条";
        if (fail > 0) msg += "，失败 " + fail + " 条";
        toastUi(c, msg);
        d.dismiss();
        if (parent != null) parent.dismiss();
        show(c, game, null);
    }

    private static void showAddDialog(final Context c, final Dialog parent) {
        final Dialog d = new Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(glass(c, 20, true));
        int p = dp(c, 16);
        root.setPadding(p, p, p, p);
        TextView t = new TextView(c);
        t.setText("手动添加 Token");
        t.setTextColor(0xFFF5F7FA);
        t.setTextSize(16);
        t.setGravity(Gravity.CENTER);
        root.addView(t);
        final String[] games = TokenStore.importGames().toArray(new String[0]);
        final int[] pick = {0};
        final TextView gameBtn = new TextView(c);
        gameBtn.setText("游戏: " + games[0]);
        gameBtn.setTextColor(0xFF22D3EE);
        gameBtn.setTextSize(13);
        gameBtn.setGravity(Gravity.CENTER);
        gameBtn.setPadding(0, dp(c, 12), 0, dp(c, 12));
        gameBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final Dialog gd = new Dialog(c);
                gd.requestWindowFeature(Window.FEATURE_NO_TITLE);
                LinearLayout gl = new LinearLayout(c);
                gl.setOrientation(LinearLayout.VERTICAL);
                gl.setBackground(glass(c, 20, true));
                int gp = dp(c, 16);
                gl.setPadding(gp, gp, gp, gp);
                TextView gt = new TextView(c);
                gt.setText("选择游戏");
                gt.setTextColor(0xFFF5F7FA);
                gt.setTextSize(16);
                gt.setGravity(Gravity.CENTER);
                gt.setPadding(0, 0, 0, dp(c, 12));
                gl.addView(gt);
                int gi = 0;
                while (gi != games.length) {
                    final int w = gi;
                    TextView gb = new TextView(c);
                    gb.setText(games[w]);
                    gb.setTextColor(0xFF22D3EE);
                    gb.setTextSize(14);
                    gb.setGravity(Gravity.CENTER);
                    gb.setPadding(0, dp(c, 12), 0, dp(c, 12));
                    gb.setBackground(glass(c, 12, false));
                    LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    glp.bottomMargin = dp(c, 8);
                    gb.setLayoutParams(glp);
                    gb.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            pick[0] = w;
                            gameBtn.setText("游戏: " + games[w]);
                            gd.dismiss();
                        }
                    });
                    gl.addView(gb);
                    gi++;
                }
                gd.setContentView(gl);
                Window gw = gd.getWindow();
                if (gw != null) {
                    gw.setBackgroundDrawableResource(android.R.color.transparent);
                    WindowManager.LayoutParams gwp = gw.getAttributes();
                    gwp.width = (int) (c.getResources().getDisplayMetrics().widthPixels * 0.78f);
                    gw.setAttributes(gwp);
                }
                gd.show();
            }
        });
        root.addView(gameBtn);
        final android.widget.EditText et = new android.widget.EditText(c);
        et.setHint("粘贴 token 参数、auth:// 链接或含 msg 的 JSON，自动识别");
        et.setTextColor(0xFFE6EEF8);
        et.setHintTextColor(0xFF8A9BB8);
        et.setTextSize(12);
        et.setMinLines(3);
        et.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        et.setBackground(glass(c, 12, false));
        root.addView(et);
        
                final android.widget.EditText noteEt = new android.widget.EditText(c);
        noteEt.setHint("备注（可留空）");
        noteEt.setTextColor(0xFFE6EEF8);
        noteEt.setHintTextColor(0xFF8A9BB8);
        noteEt.setTextSize(12);
        noteEt.setSingleLine(true);
        noteEt.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        noteEt.setBackground(glass(c, 12, false));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(c, 8);
        noteEt.setLayoutParams(nlp);
        root.addView(noteEt);
        TextView ok = new TextView(c);
        ok.setText("保 存");
        ok.setTextColor(0xFF34D399);
        ok.setTextSize(14);
        ok.setGravity(Gravity.CENTER);
        ok.setPadding(0, dp(c, 16), 0, dp(c, 8));
        ok.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final String txt = et.getText().toString().trim();
                if (txt.isEmpty()) { toastUi(c, "内容为空"); return; }
                final String note = noteEt.getText().toString().trim();
                final String game = games[pick[0]];
                // 输入的是加密 Token（SHQENC1:...）时先解密再导入
                if (TokenCrypto.isEncrypted(txt)) {
                    String plain = TokenStore.decryptTokenText(txt, null);
                    if (plain != null) {
                        saveManualTokens(c, d, parent, plain, note, game);
                        return;
                    }
                    showImportKeyDialog(c, "手动添加", new OnImportKey() {
                        public void onKey(final String key) {
                            String p = TokenStore.decryptTokenText(txt, key);
                            if (p == null) {
                                toastUi(c, "密钥不正确，无法解密");
                                showImportKeyDialog(c, "手动添加", this);
                                return;
                            }
                            saveManualTokens(c, d, parent, p, note, game);
                        }
                    });
                    return;
                }
                saveManualTokens(c, d, parent, txt, note, game);
            }
        });
        root.addView(ok);
        TextView cancel = new TextView(c);
        cancel.setText("取消");
        cancel.setTextColor(0xFF8A9BB8);
        cancel.setTextSize(12);
        cancel.setGravity(Gravity.CENTER);
        cancel.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { d.dismiss(); } });
        root.addView(cancel);
        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) { w.setBackgroundDrawableResource(android.R.color.transparent); WindowManager.LayoutParams wp = w.getAttributes(); wp.width = (int) (c.getResources().getDisplayMetrics().widthPixels * 0.86f); w.setAttributes(wp); }
        d.show();
    }

    private static String firstAppid(String line) { if (line == null) return ""; String[] a = line.split(String.valueOf((char)124)); for (String s2 : a) { String t = s2.trim(); if (t.length() >= 6) { boolean nn = true; for (int i = 0; i < t.length(); i++) if (!Character.isDigit(t.charAt(i))) { nn = false; break; } if (nn) return t; } } return ""; }
    private static void askAppid(final Context c, final Dialog dlg, final String g, final java.util.List<String> tokens) { final Dialog d = new Dialog(c); d.requestWindowFeature(Window.FEATURE_NO_TITLE); LinearLayout r = new LinearLayout(c); r.setOrientation(LinearLayout.VERTICAL); r.setBackground(glass(c, 20, true)); int p2 = dp(c, 16); r.setPadding(p2, p2, p2, p2); TextView t = new TextView(c); t.setText("请输入「" + g + "」的 appid"); t.setTextColor(0xFFF5F7FA); t.setTextSize(15); t.setGravity(Gravity.CENTER); r.addView(t); final android.widget.EditText e = new android.widget.EditText(c); e.setHint("纯数字 appid"); e.setTextColor(0xFFE6EEF8); e.setHintTextColor(0xFF8A9BB8); e.setTextSize(13); e.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10)); e.setBackground(glass(c, 12, false)); r.addView(e); TextView ok = new TextView(c); ok.setText("保存"); ok.setTextColor(0xFF34D399); ok.setTextSize(14); ok.setGravity(Gravity.CENTER); ok.setPadding(0, dp(c, 14), 0, dp(c, 6)); ok.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { String aid = e.getText().toString().trim(); if (aid.isEmpty()) return; int n2 = 0; for (String line : tokens) { TokenStore.Entry pe = TokenStore.parseLine(line, ""); String keep = (pe == null || pe.raw.isEmpty()) ? line : TokenStore.joinLine(pe.note, pe.time.isEmpty() ? new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA).format(new java.util.Date()) : pe.time, aid, pe.raw.replace("|", "%7C"), pe.mode); { int _r3 = TokenStore.addEntry(g, keep); if (_r3 == 1) n2++; } } android.widget.Toast.makeText(c, "已保存 " + n2 + " 条到 " + g, android.widget.Toast.LENGTH_SHORT).show(); d.dismiss(); dlg.dismiss(); show(c, g, null); } }); r.addView(ok); TextView no = new TextView(c); no.setText("取消"); no.setTextColor(0xFF8A9BB8); no.setTextSize(12); no.setGravity(Gravity.CENTER); no.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { d.dismiss(); } }); r.addView(no); d.setContentView(r); Window w = d.getWindow(); if (w != null) { w.setBackgroundDrawableResource(android.R.color.transparent); WindowManager.LayoutParams wp = w.getAttributes(); wp.width = (int) (c.getResources().getDisplayMetrics().widthPixels * 0.86f); w.setAttributes(wp); } d.show(); }
}
