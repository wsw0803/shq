package com.tencent.tim;

import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

public class SettingsActivity extends BaseActivity {

    private static final int REQ_PICK_BG = 1001;
    /** 背景图落到应用私有目录，避免依赖外部 URI 的持久化授权。 */
    private static final String BG_FILE = "bg_custom.img";

    private TextView tvDpi, tvGlass, tvBright, tvCorner, tvPalette;
    private TextView tvTokenKey;
    private SeekBar seekDpi, seekGlass, seekBright, seekCorner;
    private Button[] paletteButtons;
    private Button btnFlowPause, btnReduceMotion;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        Button back = findViewById(R.id.btn_back);
        Button checkUpdate = findViewById(R.id.btn_check_update);
        if (checkUpdate != null) {
            checkUpdate.setOnClickListener(v -> MainActivity.checkForUpdates(this));
        }
        Button reset = findViewById(R.id.btn_reset);
        tvDpi = findViewById(R.id.tv_dpi);
        tvGlass = findViewById(R.id.tv_glass);
        tvBright = findViewById(R.id.tv_bright);
        tvCorner = findViewById(R.id.tv_corner);
        tvPalette = findViewById(R.id.tv_palette);
        seekDpi = findViewById(R.id.seek_dpi);
        seekGlass = findViewById(R.id.seek_glass);
        seekBright = findViewById(R.id.seek_bright);
        seekCorner = findViewById(R.id.seek_corner);

        paletteButtons = new Button[]{
                findViewById(R.id.pal_aurora), findViewById(R.id.pal_lagoon),
                findViewById(R.id.pal_iris), findViewById(R.id.pal_ember)};
        btnFlowPause = findViewById(R.id.btn_flow_pause);
        btnReduceMotion = findViewById(R.id.btn_reduce_motion);

        SharedPreferences p = Ui.prefs(this);
        seekDpi.setProgress(clamp(p.getInt(Ui.KEY_DPI, 100) - 50, 0, 150));
        seekGlass.setProgress(clamp(p.getInt(Ui.KEY_GLASS, Ui.GLASS_DEFAULT), 0, 100));
        seekBright.setProgress(clamp(p.getInt(Ui.KEY_BRIGHT, 70), 0, 100));
        seekCorner.setProgress(clamp(p.getInt(Ui.KEY_CORNER, Ui.CORNER_DEFAULT) - Aurora.RADIUS_MIN,
                0, Aurora.RADIUS_MAX - Aurora.RADIUS_MIN));
        labels();
        syncAppearance();

        tvTokenKey = findViewById(R.id.tv_token_key_status);
        Button tokenKeyBtn = findViewById(R.id.btn_token_key);
        if (tokenKeyBtn != null) {
            tokenKeyBtn.setOnClickListener(v -> showTokenKeyDialog());
        }
        updateTokenKeyState();

        Button pickBg = findViewById(R.id.btn_pick_bg);
        Button clearBg = findViewById(R.id.btn_clear_bg);
        pickBg.setOnClickListener(v -> {
            // 关键：ACTION_GET_CONTENT 拿到的 URI 无法持久化授权，
            // 重启或升级后就读不到了，背景会「消失」。
            // 改用 ACTION_OPEN_DOCUMENT，并在拿到后把图片复制进应用私有目录，
            // 从此不再依赖外部授权。
            android.content.Intent it = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
            it.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            it.setType("image/*");
            it.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(it, REQ_PICK_BG);
        });
        clearBg.setOnClickListener(v -> {
            Ui.prefs(this).edit().remove(Ui.KEY_BG_URI).apply();
            deleteCustomBg();
            Ui.apply(this);
        });

        seekDpi.setOnSeekBarChangeListener(new L() {
            @Override public void onProgressChanged(SeekBar sb, int v, boolean u) {
                tvDpi.setText("DPI: " + (v + 50) + "%");
            }
        });
        seekGlass.setOnSeekBarChangeListener(new L() {
            @Override public void onProgressChanged(SeekBar sb, int v, boolean u) {
                Ui.prefs(SettingsActivity.this).edit().putInt(Ui.KEY_GLASS, v).apply();
                labels();
                Ui.apply(SettingsActivity.this);
                syncAppearance();
            }
        });
        seekCorner.setOnSeekBarChangeListener(new L() {
            @Override public void onProgressChanged(SeekBar sb, int v, boolean u) {
                Ui.prefs(SettingsActivity.this).edit().putInt(Ui.KEY_CORNER, v + Aurora.RADIUS_MIN).apply();
                labels();
                Ui.apply(SettingsActivity.this);
                syncAppearance();
            }
        });
        seekBright.setOnSeekBarChangeListener(new L() {
            @Override public void onProgressChanged(SeekBar sb, int v, boolean u) {
                Ui.prefs(SettingsActivity.this).edit().putInt(Ui.KEY_BRIGHT, v).apply();
                labels();
                Ui.apply(SettingsActivity.this);
                syncAppearance();
            }
        });

        // 氛围色：点击立即生效，不需要重建页面
        for (int i = 0; i < paletteButtons.length; i++) {
            final Aurora.Palette pal = Aurora.Palette.values()[i];
            if (paletteButtons[i] != null) {
                paletteButtons[i].setOnClickListener(v -> {
                    Ui.prefs(this).edit().putString(Aurora.KEY_PALETTE, pal.name()).apply();
                    Ui.apply(this);
                    labels();
                    syncAppearance();
                });
            }
        }

        // 明暗主题：切换后重建当前页，让文字颜色按新主题重新染色
        int[] thIds = {R.id.th_dark, R.id.th_light, R.id.th_auto};
        for (int i = 0; i < thIds.length; i++) {
            final int v = i;
            Button b = findViewById(thIds[i]);
            if (b != null) {
                b.setOnClickListener(x -> {
                    Ui.prefs(this).edit().putInt(Ui.KEY_THEME, v).apply();
                    recreate();
                });
            }
        }

        // 流光暂停 / 减弱动效
        if (btnFlowPause != null) {
            btnFlowPause.setOnClickListener(v -> {
                SharedPreferences prefs = Ui.prefs(this);
                prefs.edit().putBoolean(Aurora.KEY_PAUSED, !prefs.getBoolean(Aurora.KEY_PAUSED, false)).apply();
                Ui.apply(this);
                syncAppearance();
            });
        }
        if (btnReduceMotion != null) {
            btnReduceMotion.setOnClickListener(v -> {
                SharedPreferences prefs = Ui.prefs(this);
                prefs.edit().putBoolean(Aurora.KEY_REDUCE, !prefs.getBoolean(Aurora.KEY_REDUCE, false)).apply();
                Ui.apply(this);
                syncAppearance();
            });
        }

        back.setOnClickListener(v -> finish());
        reset.setOnClickListener(v -> {
            Ui.prefs(this).edit()
                    .putInt(Ui.KEY_DPI, 100)
                    .putInt(Ui.KEY_GLASS, Ui.GLASS_DEFAULT)
                    .putInt(Ui.KEY_BRIGHT, 70)
                    .putInt(Ui.KEY_CORNER, Ui.CORNER_DEFAULT)
                    .putInt(Ui.KEY_BG, 0)
                    .putInt(Ui.KEY_THEME, Aurora.MODE_DARK)
                    .putString(Aurora.KEY_PALETTE, Aurora.Palette.AURORA.name())
                    .putBoolean(Aurora.KEY_PAUSED, false)
                    .putBoolean(Aurora.KEY_REDUCE, false)
                    .apply();
            seekDpi.setProgress(50);
            seekGlass.setProgress(Ui.GLASS_DEFAULT);
            seekBright.setProgress(70);
            seekCorner.setProgress(Ui.CORNER_DEFAULT - Aurora.RADIUS_MIN);
            labels();
            Ui.apply(this);
            syncAppearance();
            // 主题可能从浅色恢复为深色，重建一次把文字颜色还原
            recreate();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncAppearance();
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    /** 刷新氛围色、主题、动效按钮的选中态。 */
    private void syncAppearance() {
        SharedPreferences p = Ui.prefs(this);
        boolean light = Ui.isLightMode(this);
        Aurora.Palette cur = Aurora.palette(this);
        int ink = light ? cur.dayInk : cur.nightInk;
        int secondary = Aurora.secondaryText(!light);
        float density = getResources().getDisplayMetrics().density;
        int corner = p.getInt(Ui.KEY_CORNER, Ui.CORNER_DEFAULT);

        if (paletteButtons != null) {
            for (int i = 0; i < paletteButtons.length; i++) {
                Button b = paletteButtons[i];
                if (b == null) continue;
                boolean selected = Aurora.Palette.values()[i] == cur;
                GradientDrawable g = new GradientDrawable();
                g.setCornerRadius(Math.max(0, corner - 10) * density);
                if (selected) {
                    g.setColor(Aurora.withAlpha(ink, light ? 35 : 68));
                    g.setStroke(Math.max(1, (int) density), Aurora.borderColor(!light));
                } else {
                    g.setColor(0x00000000);
                }
                b.setBackground(g);
                b.setTextColor(selected ? ink : secondary);
                b.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
            }
        }

        int[] thIds = {R.id.th_dark, R.id.th_light, R.id.th_auto};
        int mode = Aurora.mode(this);
        for (int i = 0; i < thIds.length; i++) {
            Button b = findViewById(thIds[i]);
            if (b == null) continue;
            boolean selected = i == mode;
            b.setTextColor(selected ? ink : secondary);
            b.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        }

        boolean paused = p.getBoolean(Aurora.KEY_PAUSED, false);
        boolean reduce = p.getBoolean(Aurora.KEY_REDUCE, false);
        if (btnFlowPause != null) btnFlowPause.setText("流光: " + (paused ? "已暂停" : "播放中"));
        if (btnReduceMotion != null) btnReduceMotion.setText("减弱动效: " + (reduce ? "开" : "关"));
    }

    @Override
    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK_BG && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(
                        uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            // 复制到私有目录：即便外部授权失效、或应用升级换了 UID，背景也不会丢
            if (copyToPrivate(uri)) {
                Ui.prefs(this).edit()
                        .putString(Ui.KEY_BG_URI, Ui.localBgPath(this))
                        .apply();
            } else {
                // 复制失败时退回原 URI，至少本次能用
                Ui.prefs(this).edit().putString(Ui.KEY_BG_URI, uri.toString()).apply();
                android.widget.Toast.makeText(this, "背景已设置（未能复制到本地，重启后可能失效）",
                        android.widget.Toast.LENGTH_LONG).show();
            }
            Ui.apply(this);
        }
    }

    /** 把选中的图片复制到应用私有目录，成功返回 true。 */
    private boolean copyToPrivate(Uri src) {
        InputStream in = null;
        FileOutputStream out = null;
        try {
            in = getContentResolver().openInputStream(src);
            if (in == null) return false;
            File dst = new File(getFilesDir(), BG_FILE);
            out = new FileOutputStream(dst, false);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            return dst.length() > 0;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (out != null) out.close(); } catch (Exception ignored) {}
            try { if (in != null) in.close(); } catch (Exception ignored) {}
        }
    }

    private void deleteCustomBg() {
        try {
            File f = new File(getFilesDir(), BG_FILE);
            if (f.exists()) f.delete();
        } catch (Exception ignored) {
        }
    }

    private void updateTokenKeyState() {
        if (tvTokenKey == null) return;
        boolean hasKey = TokenStore.hasEncryptionKey();
        tvTokenKey.setText(hasKey
                ? "当前: 已设置密钥（Token 加密保存）"
                : "当前: 未设置（Token 明文保存）");
    }

    private void showTokenKeyDialog() {
        TokenDialog.showKeyDialog(this, this::updateTokenKeyState);
    }

    private void labels() {
        SharedPreferences p = Ui.prefs(this);
        if (tvDpi != null) tvDpi.setText("DPI: " + p.getInt(Ui.KEY_DPI, 100) + "%");
        if (tvGlass != null) tvGlass.setText("玻璃透明度: " + p.getInt(Ui.KEY_GLASS, Ui.GLASS_DEFAULT) + "%");
        if (tvBright != null) tvBright.setText("亮度: " + p.getInt(Ui.KEY_BRIGHT, 70) + "%");
        if (tvCorner != null) tvCorner.setText("圆角: " + p.getInt(Ui.KEY_CORNER, Ui.CORNER_DEFAULT) + "dp");
        if (tvPalette != null) tvPalette.setText("氛围色: " + Aurora.palette(this).title);
    }

    private abstract class L implements SeekBar.OnSeekBarChangeListener {
        @Override public void onStartTrackingTouch(SeekBar sb) {}
        @Override public void onStopTrackingTouch(SeekBar sb) {
            if (sb.getId() == R.id.seek_dpi) {
                Ui.prefs(SettingsActivity.this).edit().putInt(Ui.KEY_DPI, sb.getProgress() + 50).apply();
                Ui.applyDpi(SettingsActivity.this);
            }
        }
    }
}
