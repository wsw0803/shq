package com.tencent.tim;

import android.content.SharedPreferences;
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

    private TextView tvDpi, tvGlass, tvBright, tvCorner;
    private TextView tvTokenKey;
    private SeekBar seekDpi, seekGlass, seekBright, seekCorner;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        Button back = findViewById(R.id.btn_back);
        Button checkUpdate = findViewById(R.id.btn_check_update);
        if (checkUpdate != null) {
            checkUpdate.setOnClickListener(v -> com.tencent.tim.MainActivity.checkForUpdates(this));
        }
        Button reset = findViewById(R.id.btn_reset);
        tvDpi = findViewById(R.id.tv_dpi);
        tvGlass = findViewById(R.id.tv_glass);
        tvBright = findViewById(R.id.tv_bright);
        tvCorner = findViewById(R.id.tv_corner);
        seekDpi = findViewById(R.id.seek_dpi);
        seekGlass = findViewById(R.id.seek_glass);
        seekBright = findViewById(R.id.seek_bright);
        seekCorner = findViewById(R.id.seek_corner);

        SharedPreferences p = Ui.prefs(this);
        seekDpi.setProgress(p.getInt(Ui.KEY_DPI, 100) - 50);
        seekGlass.setProgress(p.getInt(Ui.KEY_GLASS, 40));
        seekBright.setProgress(p.getInt(Ui.KEY_BRIGHT, 70));
        seekCorner.setProgress(p.getInt(Ui.KEY_CORNER, Ui.CORNER_DEFAULT) - 8);
        labels();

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
            }
        });
        seekCorner.setOnSeekBarChangeListener(new L() {
            @Override public void onProgressChanged(SeekBar sb, int v, boolean u) {
                Ui.prefs(SettingsActivity.this).edit().putInt(Ui.KEY_CORNER, v + 8).apply();
                labels();
                Ui.apply(SettingsActivity.this);
            }
        });
        seekBright.setOnSeekBarChangeListener(new L() {
            @Override public void onProgressChanged(SeekBar sb, int v, boolean u) {
                Ui.prefs(SettingsActivity.this).edit().putInt(Ui.KEY_BRIGHT, v).apply();
                labels();
                Ui.apply(SettingsActivity.this);
            }
        });

        int[] thIds = {R.id.th_dark, R.id.th_light, R.id.th_auto};
        for (int i = 0; i < thIds.length; i++) {
            final int v = i;
            Button b = findViewById(thIds[i]);
            b.setOnClickListener(x -> {
                Ui.prefs(this).edit().putInt(Ui.KEY_THEME, v).apply();
                recreate();
            });
        }

        back.setOnClickListener(v -> finish());
        reset.setOnClickListener(v -> {
            Ui.prefs(this).edit()
                    .putInt(Ui.KEY_DPI, 100)
                    .putInt(Ui.KEY_GLASS, 40)
                    .putInt(Ui.KEY_BRIGHT, 70)
                    .putInt(Ui.KEY_CORNER, Ui.CORNER_DEFAULT)
                    .putInt(Ui.KEY_BG, 0)
                    .apply();
            seekDpi.setProgress(50);
            seekGlass.setProgress(40);
            seekBright.setProgress(70);
            seekCorner.setProgress(Ui.CORNER_DEFAULT - 8);
            labels();
            Ui.apply(this);
        });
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
        tvTokenKey.setText(TokenStore.isDefaultKey()
                ? "当前: 默认密钥" : "当前: 已自定义密钥");
    }

    private void showTokenKeyDialog() {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine(true);
        input.setHint("输入新密钥（默认 123456）");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad, pad, pad);

        new android.app.AlertDialog.Builder(this)
                .setTitle("设置 Token 密钥")
                .setMessage("修改后会立即用新密钥重新加密所有已保存的 token 和备份。请牢记新密钥，忘记后无法恢复。")
                .setView(input)
                .setPositiveButton("保存", (d, w) -> {
                    final String newKey = input.getText().toString().trim();
                    if (newKey.isEmpty()) {
                        android.widget.Toast.makeText(this, "密钥不能为空", android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    new Thread(() -> {
                        final boolean ok = TokenStore.setEncryptionKey(newKey);
                        final String err = TokenStore.lastError;
                        runOnUiThread(() -> {
                            updateTokenKeyState();
                            if (ok) {
                                android.widget.Toast.makeText(SettingsActivity.this, "Token 密钥已更新", android.widget.Toast.LENGTH_LONG).show();
                            } else {
                                android.widget.Toast.makeText(SettingsActivity.this,
                                        "设置失败: " + (err == null || err.isEmpty() ? "未知错误" : err),
                                        android.widget.Toast.LENGTH_LONG).show();
                            }
                        });
                    }).start();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void labels() {
        SharedPreferences p = Ui.prefs(this);
        tvDpi.setText("DPI: " + p.getInt(Ui.KEY_DPI, 100) + "%");
        tvGlass.setText("玻璃透明度: " + p.getInt(Ui.KEY_GLASS, 40) + "%");
        tvBright.setText("亮度: " + p.getInt(Ui.KEY_BRIGHT, 70) + "%");
        tvCorner.setText("圆角: " + p.getInt(Ui.KEY_CORNER, Ui.CORNER_DEFAULT) + "dp");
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
