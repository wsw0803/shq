package com.tencent.tim;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.documentfile.provider.DocumentFile;

import com.tencent.open.agent.AgentActivity;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends BaseActivity {

    private static final String PREF_NAME = "myPrefs";
    private static final String SELECTED_GAME_NAME_KEY = "selected_game_name";
    private static final String SELECTED_GAME_URL_KEY = "selected_game_url";
    private static final String PTLOGIN_BASE = "https://xui.ptlogin2.qq.com/cgi-bin/xlogin?pt_enable_pwd=1&appid=716027609&pt_3rd_aid=%s&daid=381&pt_skey_valid=0&style=35&force_qr=1&autorefresh=1&s_url=http://connect.qq.com&refer_cgi=m_authorize&ucheck=1&fall_to_wv=1&status_os=0&redirect_uri=auth://tauth.qq.com/&client_id=%s&pf=openmobile_web&response_type=token&scope=all&sdkp=a&sdkv=3.5.14&sign=0&status_machine=0&switch=1&time=0&loginfrom=add&h5sig=0&loginty=6";
    private static final String KEY_SYNCED_DATA = "synced_data";
    /** 当前 synced_data 的来源：mirror=镜像列表，local=内置 AppID 列表。 */
    private static final String KEY_GAME_LIST_SOURCE = "game_list_source";
    private static final String KEY_STORAGE_URI = "storage_uri";

    /**
     * 内置本地 AppID 列表：不再依赖云端，本地缓存为空时直接使用这份数据，
     * 不会退化到「加载一条 client_id 为空的登录地址」→「无法获取appid」→ 一直转圈。
     */
    private static final String[][] BUILTIN_GAMES = new String[][]{
            {"和平", "1106467070"},
            {"王者", "1104466820"},
            {"火影", "1104307008"},
            {"使命", "1106838536"},
            {"PUBG", "1106545419"},
            {"穿越火线手游", "1104512706"},
            {"三角洲", "1110543085"},
            {"暗区突围", "1110196838"},
            {"永劫无间", "102150659"},
            {"无畏契约", "1111677210"},
            {"极品飞车", "1108169089"},
            {"香肠派对", "1107970117"},
            {"QQ飞车手游", "1104922185"},
            {"英雄联盟手游", "1106040804"},
            {"腾讯欢乐斗地主", "363"},
            {"金铲铲之战", "1109811436"},
            {"地下城与勇士起源", "1104294055"},
            {"天天酷跑", "100692648"},
            {"洛克王国世界", "1110613799"},
            {"部落冲突", "1105771533"},
            {"高能英雄", "1110329808"},
            {"妄想山海", "1109838467"},
            {"斗地主", "363"}
    };

    private static final int REQUEST_CODE_OPEN_DIRECTORY = 1;
    private static final int REQUEST_STORAGE_PERMISSION = 200;
    private static final int REQUEST_MANAGE_STORAGE = 300;
    private static final int REQUEST_AGENT_ACTIVITY = 400;
    private static final int REQUEST_CODE_IMPORT = 1002;
    private static final String KEY_IMPORT_URI = "import_uri";
    private static final String KEY_FAKE_QR_LOGIN = "fake_normal_qr_login";
    private static final String KEY_FLOATING_SWITCH = "floating_switch_enabled";
    private static final String KEY_MIRROR_APPID = "mirror_appid_enabled";

    private RadioGroup modeRadioGroup;
    private RadioButton radioCaptureMode;
    private RadioButton radioLoginMode;
    private Button selectGameButton;
    private Button startButton;
    private Button hideButton;
    private Button showButton;
    private Button selectDirectoryButton;
    private Button fakeQrLoginButton;
    private Button floatingSwitchButton;
    private Button appidSourceButton;
    private TextView directoryStatusText;
    private TextView storagePermissionStatusText;
    private TextView tvLog;
    private ScrollView scrollLog;
    /** 运行日志面板：默认收起，只留一条标题栏显示最近一行。 */
    private android.widget.LinearLayout cardLog;
    private android.widget.TextView tvLogLast;
    private android.widget.TextView tvLogChevron;
    private boolean logExpanded = false;

    private Window mWindow;

    private List<GameItem> gameList = new ArrayList<>();
    private String selectedGameUrl = "";
    private String selectedGameName = "";
    private Uri storageUri = null;
    private boolean useSaf = false;
    /** 游戏列表来源切换代次：用于丢弃切换前发出的在途镜像请求结果。 */
    private int gameListGeneration = 0;

    /** 一个 GitHub Release 的下载信息。 */
    private static class ReleaseInfo {
        String version = "";
        String title = "";
        String body = "";
        String apkUrl = "";
        long size = 0;
        /** 这个版本是从哪个镜像拿到的，下载时优先复用（同一个域名通常最快）。 */
        String source = "";
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 主界面始终竖屏；上号页的横屏不影响到这里
        try { setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT); } catch (Throwable ignored) {}

        setupImmersiveMode();

        setContentView(R.layout.activity_main);

        initViews();
        setupClickListeners();
        loadSavedMode();
        loadSelectedGame();
        loadStorageMethod();

        getWindow().getDecorView().postDelayed(new Runnable() { public void run() { checkAndRequestAllPermissions(); } }, 300);

        refreshGameList();
        // 不再开机自动检查更新：回退到旧版本的用户会被反复弹窗催更新。
        // 需要时去「设置 → 检查更新」手动触发。
    }

    /** 设置沉浸式效果（保留状态栏）。 */
    private void setupImmersiveMode() {
        mWindow = getWindow();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            mWindow.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            mWindow.setStatusBarColor(Color.parseColor("#0A0F1A"));
            mWindow.setNavigationBarColor(Color.parseColor("#0A0F1A"));
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && mWindow != null) {
            mWindow.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从横屏的上号页返回时，确保主界面恢复竖屏
        try {
            if (getRequestedOrientation() != android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) {
                setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            }
        } catch (Throwable ignored) {
        }
        // 在 AgentActivity 的悬浮窗里切换过模式后，回到主界面同步选中态
        try {
            String mode = getSharedPreferences(PREF_NAME, MODE_PRIVATE).getString("pd_key", "capture");
            RadioButton target;
            if ("login".equals(mode)) {
                target = radioLoginMode;
            } else {
                target = radioCaptureMode;
            }
            if (target != null && !target.isChecked()) {
                target.setChecked(true);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 追加日志，敏感信息统一由 LogScrubber 脱敏。
     * 不再逐行打时间戳——满屏 [10:24:31] 反而把真正的内容挤掉，
     * 需要时间的地方（启动、结束）由调用方自己带。
     */
    private void addLog(final String log) {
        runOnUiThread(() -> {
            String msg = LogScrubber.scrub(log);
            // 主界面 TERMINAL 只保留业务日志：系统/权限/模式这几类噪音不上屏，
            // 终端启动横幅也不再占用最近一行（可直接 return，不追加 tvLog / tvLogLast）。
            if (msg.startsWith("[系统]") || msg.startsWith("[权限]") || msg.startsWith("[模式]")
                    || msg.startsWith("[文件]") || msg.contains("WEI终端已启动")) {
                return;
            }
            String newLog = "› " + msg + "\n";
            if (tvLog != null) tvLog.append(newLog);
            // 流式渐显：新到的一行从轻微模糊过渡到清晰，避免整块文字硬跳
            com.tencent.tim.Ui.fadeInBlur(tvLog);
            if (tvLogLast != null) {
                String one = msg.replace('\n', ' ').trim();
                tvLogLast.setText(one.length() > 42 ? "…" + one.substring(one.length() - 42) : one);
            }
            if (scrollLog != null && logExpanded) {
                scrollLog.post(() -> scrollLog.fullScroll(View.FOCUS_DOWN));
            }
        });
    }

    /**
     * 展开 / 收起运行日志。
     *
     * 收起时卡片只包住标题栏（wrap_content），展开时改成 0dp + weight=1 把
     * 剩余高度全吃掉。两种状态改的是同一份 LayoutParams，不需要两套布局。
     */
    private void setLogExpanded(boolean expanded) {
        logExpanded = expanded;
        try {
            if (cardLog != null) {
                android.widget.LinearLayout.LayoutParams lp =
                        (android.widget.LinearLayout.LayoutParams) cardLog.getLayoutParams();
                if (expanded) {
                    lp.height = 0;
                    lp.weight = 1f;
                } else {
                    lp.height = android.widget.LinearLayout.LayoutParams.WRAP_CONTENT;
                    lp.weight = 0f;
                }
                cardLog.setLayoutParams(lp);
            }
            if (scrollLog != null) {
                scrollLog.setVisibility(expanded ? View.VISIBLE : View.GONE);
                if (expanded) scrollLog.post(() -> scrollLog.fullScroll(View.FOCUS_DOWN));
            }
            if (tvLogLast != null) tvLogLast.setVisibility(expanded ? View.GONE : View.VISIBLE);
            if (tvLogChevron != null) tvLogChevron.setText(expanded ? "收起" : "展开");
            com.tencent.tim.Ui.prefs(this).edit().putBoolean("log_expanded", expanded).apply();
        } catch (Throwable ignored) {
        }
    }

    private void initViews() {
        modeRadioGroup = findViewById(R.id.mode_radio_group);
        radioCaptureMode = findViewById(R.id.radio_capture_mode);
        radioLoginMode = findViewById(R.id.radio_login_mode);
        selectGameButton = findViewById(R.id.btn_select_game);
        fakeQrLoginButton = findViewById(R.id.btn_fake_qr_login);
        if (fakeQrLoginButton != null) {
            fakeQrLoginButton.setOnClickListener(v -> toggleFakeQrLogin());
            updateFakeQrLoginButton();
        }
        floatingSwitchButton = findViewById(R.id.btn_floating_switch);
        if (floatingSwitchButton != null) {
            floatingSwitchButton.setOnClickListener(v -> toggleFloatingSwitch());
            updateFloatingSwitchButton();
        }
        appidSourceButton = findViewById(R.id.btn_appid_source);
        if (appidSourceButton != null) appidSourceButton.setOnClickListener(v -> toggleAppidSource());
        updateAppidSourceButton();
        startButton = findViewById(R.id.btn_start);
        hideButton = findViewById(R.id.btn_hide);
        showButton = findViewById(R.id.btn_show);
        selectDirectoryButton = findViewById(R.id.btn_select_directory);
        directoryStatusText = findViewById(R.id.txt_directory_status);
        storagePermissionStatusText = findViewById(R.id.txt_storage_permission_status);
        tvLog = findViewById(R.id.tv_log);
        scrollLog = findViewById(R.id.scroll_log);
        cardLog = findViewById(R.id.card_log);
        tvLogLast = findViewById(R.id.tv_log_last);
        tvLogChevron = findViewById(R.id.tv_log_chevron);
        android.view.View logHeader = findViewById(R.id.row_log_header);
        if (logHeader != null) logHeader.setOnClickListener(v -> setLogExpanded(!logExpanded));
        setLogExpanded(com.tencent.tim.Ui.prefs(this).getBoolean("log_expanded", false));

        updateSelectGameButtonText();
        updateStorageStatus();
        android.widget.Button viewToken = findViewById(R.id.btn_view_token);
        if (viewToken != null) {
            viewToken.setOnClickListener(v -> {
                // 主界面的查看 Token 始终竖屏单列，不跟随上号页横屏
                try { setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT); } catch (Throwable ignored) {}
                TokenDialog.show(this, "", null, false);
            });
        }
        android.widget.Button sb = findViewById(R.id.btn_settings);
        if (sb == null) return;
        sb.setOnClickListener(v -> startActivity(new android.content.Intent(this, SettingsActivity.class)));
    }

    private void showCopyTokenMenu() {
        final java.util.List<TokenStore.Entry> list = selectedGameName.isEmpty()
                ? TokenStore.loadAll() : TokenStore.loadGame(selectedGameName);
        if (list.isEmpty()) {
            addLog("[Token] 当前游戏没有已保存的 Token");
            Toast.makeText(this, "没有已保存的 Token，目录: " + TokenStore.rootDir().getAbsolutePath(), Toast.LENGTH_LONG).show();
            return;
        }
        TokenStore.Entry e = list.get(list.size() - 1);
        final String[] items = new String[]{
                "复制 access_token",
                "复制 openid",
                "复制 pay_token",
                "复制 expires_in",
                "复制完整链接",
                "复制本账号记录（含备注）",
                "复制全部 token（全部分段逐行）",
                "复制全部记录（含备注，可直接导入）"
        };
        new AlertDialog.Builder(this)
                .setTitle("复制 Token · " + (selectedGameName.isEmpty() ? e.game : selectedGameName))
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: TokenStore.copy("access_token", e.accessToken, this); break;
                        case 1: TokenStore.copy("openid", e.openid, this); break;
                        case 2: TokenStore.copy("pay_token", e.payToken, this); break;
                        case 3: TokenStore.copy("expires_in", e.expiresIn, this); break;
                        case 4: TokenStore.copy("完整链接", TokenStore.rebuildUrl(e), this); break;
                        case 5: TokenStore.copy("账号记录", TokenStore.copyableLine(e), this); break;
                        case 6:
                            TokenStore.copy("全部 token", allSegments(list), this);
                            break;
                        default:
                            TokenStore.copy("全部记录", allRecords(list), this);
                            break;
                    }
                    addLog("[Token] 已复制: " + items[which]);
                })
                .show();
    }

    private String allSegments(java.util.List<TokenStore.Entry> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            TokenStore.Entry e = list.get(i);
            sb.append("[").append(e.game).append("] ").append(e.time);
            if (e.note != null && !e.note.isEmpty()) {
                sb.append("  备注: ").append(e.note);
            }
            sb.append("\n");
            sb.append("access_token=").append(e.accessToken).append("\n");
            sb.append("openid=").append(e.openid).append("\n");
            sb.append("pay_token=").append(e.payToken).append("\n");
            sb.append("expires_in=").append(e.expiresIn).append("\n\n");
        }
        return sb.toString().trim();
    }

    /** 全部记录：每行一条可直接导入的存档行（含备注）。 */
    private String allRecords(java.util.List<TokenStore.Entry> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            TokenStore.Entry e = list.get(i);
            if (i > 0) sb.append("\n");
            sb.append(TokenStore.copyableLine(e));
        }
        return sb.toString().trim();
    }

    public void startImportFilePicker() {
        android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("*/*");
        intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION | android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        android.content.SharedPreferences sp = getSharedPreferences(PREF_NAME, MODE_PRIVATE);
        String dirUri = sp.getString(KEY_IMPORT_URI, "");
        if (dirUri != null && dirUri.length() > 0 && Build.VERSION.SDK_INT >= 26) {
            try { intent.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, android.net.Uri.parse(dirUri)); } catch (Throwable t) {}
        }
        startActivityForResult(intent, REQUEST_CODE_IMPORT);
    }

    private String getFileNameFromUri(android.net.Uri uri) {
        String result = null;
        if ("content".equals(uri.getScheme())) {
            try (android.database.Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                    if (idx != -1) result = cursor.getString(idx);
                }
            } catch (Exception ignored) {}
        }
        if (result == null) {
            result = uri.getPath();
            if (result != null) {
                int cut = result.lastIndexOf('/');
                if (cut != -1) result = result.substring(cut + 1);
            }
        }
        return result;
    }

    private void loadStorageMethod() {
        SharedPreferences prefs = getSharedPreferences(PREF_NAME, MODE_PRIVATE);
        String uriString = prefs.getString(KEY_STORAGE_URI, "");
        if (!uriString.isEmpty()) {
            storageUri = Uri.parse(uriString);
            useSaf = true;
        }
    }

    private void saveStorageUri(Uri uri) {
        storageUri = uri;
        SharedPreferences.Editor editor = getSharedPreferences(PREF_NAME, MODE_PRIVATE).edit();
        editor.putString(KEY_STORAGE_URI, uri.toString());
        editor.apply();
        useSaf = true;
        updateStorageStatus();
    }

    private void updateStorageStatus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                directoryStatusText.setText("● 存储状态: 正常");
                directoryStatusText.setTextColor(getResources().getColor(android.R.color.holo_green_dark));
                storagePermissionStatusText.setText("● 全文件访问: 已授权");
                storagePermissionStatusText.setTextColor(getResources().getColor(android.R.color.holo_green_dark));
            } else {
                directoryStatusText.setText("● 存储状态: 未授权");
                directoryStatusText.setTextColor(getResources().getColor(android.R.color.holo_red_dark));
                storagePermissionStatusText.setText("● 全文件访问: 未授权");
                storagePermissionStatusText.setTextColor(getResources().getColor(android.R.color.holo_red_dark));
            }
        } else if (storageUri != null) {
            directoryStatusText.setText("● 存储状态: SAF 已授权");
            directoryStatusText.setTextColor(getResources().getColor(android.R.color.holo_green_dark));
        } else {
            if (hasStoragePermission()) {
                directoryStatusText.setText("● 存储状态: 已授权");
                directoryStatusText.setTextColor(getResources().getColor(android.R.color.holo_green_dark));
                storagePermissionStatusText.setText("● 传统存储权限: 已授权");
                storagePermissionStatusText.setTextColor(getResources().getColor(android.R.color.holo_green_dark));
            } else {
                directoryStatusText.setText("● 存储状态: 未授权");
                directoryStatusText.setTextColor(getResources().getColor(android.R.color.holo_red_dark));
                storagePermissionStatusText.setText("● 传统存储权限: 未授权");
                storagePermissionStatusText.setTextColor(getResources().getColor(android.R.color.holo_red_dark));
            }
        }
    }

    private boolean hasStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return ContextCompat.checkSelfPermission(this,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            ActivityCompat.requestPermissions(this,
                    new String[]{
                            android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                            android.Manifest.permission.READ_EXTERNAL_STORAGE
                    },
                    REQUEST_STORAGE_PERMISSION);
        }
    }

    private void checkAndRequestAllPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                addLog("[权限] 请求全文件访问权限");
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, REQUEST_MANAGE_STORAGE);
            } else {
                addLog("[权限] 已获得全文件访问权限");
                createDataDirectory();
            }
        } else {
            if (!hasStoragePermission()) {
                addLog("[权限] 请求传统存储权限");
                requestStoragePermission();
            } else {
                addLog("[权限] 已获得存储权限");
                createDataDirectory();
            }
        }
    }

    private void createDataDirectory() {
        try {
            File dir = TokenStore.rootDir();
            if (!dir.exists()) {
                dir.mkdirs();
                addLog("[文件] 创建目录: " + dir.getAbsolutePath());
            } else {
                addLog("[文件] 目录已存在: " + dir.getAbsolutePath());
            }
            addLog("[文件] 采用平铺保存：WEI/游戏名.txt");
        } catch (Exception e) {
            addLog("[错误] 创建目录失败: " + e.getMessage());
        }
    }

    private void setupClickListeners() {
        modeRadioGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.radio_capture_mode) {
                saveMode("capture");
                addLog("[模式] 切换到抓号模式");
            } else if (checkedId == R.id.radio_login_mode) {
                saveMode("login");
                addLog("[模式] 切换到上号模式");
            }
        });

        selectGameButton.setOnClickListener(v -> showGameSelectionDialog());

        startButton.setOnClickListener(v -> {
            addLog("[启动] 开始执行任务");
            startAgentActivity();
        });

        selectDirectoryButton.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, REQUEST_MANAGE_STORAGE);
            } else {
                requestDirectoryPermission();
            }
        });

        hideButton.setOnClickListener(v -> {
            try {
                hidePackage("com.tencent.mobileqq");
                addLog("[Root] 隐藏QQ成功");
                Toast.makeText(this, "隐藏成功", Toast.LENGTH_SHORT).show();
            } catch (IOException e) {
                addLog("[错误] 隐藏QQ失败: " + e.getMessage());
                Toast.makeText(this, "隐藏失败，请给root再重试", Toast.LENGTH_SHORT).show();
            }
        });

        showButton.setOnClickListener(v -> {
            try {
                unhidePackage("com.tencent.mobileqq");
                addLog("[Root] 显示QQ成功");
                Toast.makeText(this, "恢复成功", Toast.LENGTH_SHORT).show();
            } catch (IOException e) {
                addLog("[错误] 显示QQ失败: " + e.getMessage());
                Toast.makeText(this, "恢复失败", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void requestDirectoryPermission() {
        addLog("[SAF] 请求目录访问权限");
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION |
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION |
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent, REQUEST_CODE_OPEN_DIRECTORY);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_CODE_IMPORT && resultCode == RESULT_OK && data != null) {
            android.net.Uri uri = data.getData();
            if (uri != null) {
                try { getContentResolver().takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Throwable t) {}
                try { getSharedPreferences(PREF_NAME, MODE_PRIVATE).edit().putString(KEY_IMPORT_URI, uri.toString()).apply(); } catch (Throwable t) {}
                TokenStore.ImportResult res = TokenStore.importFromUri(this, uri);
                addLog("[导入] 自动识别 " + res.added + " 条，待归类 " + res.unknownLines.size() + " 条，跳过 " + res.skipped + " 条" + (TokenStore.lastError.isEmpty() ? "" : ("，错误: " + TokenStore.lastError)));
                TokenDialog.showChooseGameForTokens(this, res);
            }
        }

        if (requestCode == REQUEST_CODE_OPEN_DIRECTORY && resultCode == RESULT_OK && data != null) {
            Uri treeUri = data.getData();
            if (treeUri != null) {
                final int takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION |
                                     Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                getContentResolver().takePersistableUriPermission(treeUri, takeFlags);
                saveStorageUri(treeUri);
                createSafDirectory();
                addLog("[SAF] 目录授权成功");
                Toast.makeText(this, "目录授权成功", Toast.LENGTH_SHORT).show();
            }
        }

        if (requestCode == REQUEST_MANAGE_STORAGE) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (Environment.isExternalStorageManager()) {
                    addLog("[权限] 已获得全文件访问权限");
                    createDataDirectory();
                    updateStorageStatus();
                    Toast.makeText(this, "已获得所有文件访问权限", Toast.LENGTH_SHORT).show();
                } else {
                    addLog("[权限] 全文件访问权限被拒绝");
                    Toast.makeText(this, "需要所有文件访问权限才能保存数据", Toast.LENGTH_LONG).show();
                }
            }
        }

        if (requestCode == REQUEST_AGENT_ACTIVITY && resultCode == RESULT_OK && data != null) {
            String response = data.getStringExtra("key_response");
            if (response != null) {
                addLog("[抓取] Token获取成功");
                addLog("[抓取] 响应: " + response.substring(0, Math.min(100, response.length())) + "...");
            }
        }
    }

    private void createSafDirectory() {
        if (storageUri == null) return;

        try {
            DocumentFile rootDir = DocumentFile.fromTreeUri(this, storageUri);
            if (rootDir != null) {
                DocumentFile dataDir = rootDir.findFile("WEI");
                if (dataDir == null) {
                    dataDir = rootDir.createDirectory("WEI");
                    addLog("[SAF] 创建目录: WEI");
                }
                if (dataDir != null) {
                    addLog("[SAF] 目录创建成功");
                }
            }
        } catch (Exception e) {
            addLog("[错误] SAF目录创建失败: " + e.getMessage());
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == REQUEST_STORAGE_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                addLog("[权限] 存储权限已授予");
                createDataDirectory();
                updateStorageStatus();
            } else {
                addLog("[权限] 存储权限被拒绝");
            }
        }
    }

    private void loadSavedMode() {
        String mode = getSharedPreferences(PREF_NAME, MODE_PRIVATE).getString("pd_key", "capture");
        if ("login".equals(mode)) {
            radioLoginMode.setChecked(true);
        } else {
            // 旧版本保存的 hang_up 模式已移除，统一回退到抓号
            if ("hang_up".equals(mode)) {
                saveMode("capture");
            }
            radioCaptureMode.setChecked(true);
        }
    }

    private void loadSelectedGame() {
        SharedPreferences prefs = getSharedPreferences(PREF_NAME, MODE_PRIVATE);
        selectedGameUrl = prefs.getString(SELECTED_GAME_URL_KEY, "");
        selectedGameName = prefs.getString(SELECTED_GAME_NAME_KEY, "");
        updateSelectGameButtonText();
    }

    private void updateSelectGameButtonText() {
        if (!selectedGameName.isEmpty()) {
            selectGameButton.setText("> " + selectedGameName);
        } else {
            selectGameButton.setText("> 选择游戏");
        }
    }

    public void saveMode(String mode) {
        getSharedPreferences(PREF_NAME, MODE_PRIVATE).edit()
                .putString("pd_key", mode)
                .apply();
    }

    public void saveSelectedGame(String name, String url) {
        SharedPreferences.Editor editor = getSharedPreferences(PREF_NAME, MODE_PRIVATE).edit();
        editor.putString(SELECTED_GAME_NAME_KEY, name);
        editor.putString(SELECTED_GAME_URL_KEY, url);
        editor.apply();

        selectedGameName = name;
        selectedGameUrl = url;
        updateSelectGameButtonText();
        addLog("[游戏] 已选择: " + name);
        Toast.makeText(this, "已选择游戏: " + name, Toast.LENGTH_SHORT).show();
    }

    public void showGameSelectionDialog() {
        if (gameList.isEmpty()) {
            addLog("[游戏] 列表为空，正在加载...");
            refreshGameList();
        }
        if (gameList.isEmpty()) {
            Toast.makeText(this, "暂无可用游戏，请检查网络后重试", Toast.LENGTH_SHORT).show();
            return;
        }
        final android.app.Dialog dlg = new android.app.Dialog(this);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        final float density = getResources().getDisplayMetrics().density;
        final int dp2 = (int) (2 * density);
        final int dp6 = (int) (6 * density);
        final int dp10 = (int) (10 * density);
        final int dp16 = (int) (16 * density);
        final int dp22 = (int) (22 * density);
        final int screenH = getResources().getDisplayMetrics().heightPixels;
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dlg.getWindow().setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.92f),
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT);
        }

        android.widget.LinearLayout root = new android.widget.LinearLayout(this);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        root.setBackground(com.tencent.tim.TokenDialog.glass(this, 22, true));
        root.setPadding(dp16, dp16, dp16, dp10);

        // ---- 标题行：选择游戏 · 共 N 个 · 关闭 ----
        android.widget.LinearLayout head = new android.widget.LinearLayout(this);
        head.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.TextView title = new android.widget.TextView(this);
        title.setText("选择游戏");
        title.setTextColor(0xFFF7F8FA);
        title.setTextSize(17);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        head.addView(title, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        final android.widget.TextView countTv = new android.widget.TextView(this);
        countTv.setText("共 " + gameList.size() + " 个");
        countTv.setTextColor(0xFF8A93A3);
        countTv.setTextSize(10);
        countTv.setTypeface(android.graphics.Typeface.MONOSPACE);
        android.widget.LinearLayout.LayoutParams countLp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        countLp.leftMargin = dp10;
        head.addView(countTv, countLp);
        android.widget.TextView close = new android.widget.TextView(this);
        close.setText("关闭");
        close.setTextColor(0xFFB4BCC9);
        close.setTextSize(11);
        close.setPadding(dp10, dp6, dp10, dp6);
        close.setBackground(com.tencent.tim.TokenDialog.glass(this, 12, false));
        close.setOnClickListener(v -> {
            try {
                dlg.dismiss();
            } catch (Throwable ignored) {
            }
        });
        head.addView(close);
        root.addView(head, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));

        // ---- 搜索框 ----
        final android.widget.EditText search = new android.widget.EditText(this);
        search.setSingleLine(true);
        search.setTextSize(12);
        search.setTextColor(0xFFF7F8FA);
        search.setHintTextColor(0xFF8A93A3);
        search.setHint("搜索游戏名 / AppID");
        search.setBackgroundResource(R.drawable.glass_input);
        search.setPadding(dp10, dp6, dp10, dp6);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        android.widget.LinearLayout.LayoutParams searchLp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        searchLp.topMargin = dp10;
        searchLp.bottomMargin = dp10;
        root.addView(search, searchLp);

        // ---- 宫格列表 ----
        final android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        final android.widget.LinearLayout grid = new android.widget.LinearLayout(this);
        grid.setOrientation(android.widget.LinearLayout.VERTICAL);
        int gridMax = (int) (screenH * 0.5f);
        int gridMin = (int) (140 * density);
        scroll.addView(grid, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        int gridH = Math.min(gridMax, Math.max(gridMin, (int) (((gameList.size() + 2) / 3) * 58 * density)));
        root.addView(scroll, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, gridH));

        // ---- 底部提示 ----
        android.widget.TextView hint = new android.widget.TextView(this);
        hint.setText("点选后自动带入该游戏 AppID");
        hint.setTextColor(0xFF8A93A3);
        hint.setTextSize(9);
        hint.setTypeface(android.graphics.Typeface.MONOSPACE);
        hint.setGravity(android.view.Gravity.CENTER);
        hint.setPadding(0, dp10, 0, 0);
        root.addView(hint);

        renderGameGrid(grid, gameList, dlg, countTv);
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {
            }

            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            public void afterTextChanged(android.text.Editable e) {
                String q = e == null ? "" : e.toString().trim().toLowerCase(java.util.Locale.ROOT);
                java.util.List<GameItem> hit = new java.util.ArrayList<GameItem>();
                for (GameItem gi : gameList) {
                    if (gi == null) continue;
                    if (q.isEmpty()) {
                        hit.add(gi);
                        continue;
                    }
                    String nm = gi.name == null ? "" : gi.name.toLowerCase(java.util.Locale.ROOT);
                    String ap = com.tencent.tim.TokenStore.appidOfUrl(gi.url);
                    if (nm.contains(q) || (ap != null && ap.contains(q))) hit.add(gi);
                }
                countTv.setText(q.isEmpty() ? ("共 " + gameList.size() + " 个") : ("命中 " + hit.size() + " 个"));
                renderGameGrid(grid, hit, dlg, countTv);
            }
        });

        dlg.setContentView(root);
        dlg.show();
        Ui.applyDialog(dlg);
    }

    /**
     * 把游戏列表画成三列宫格：每格上排游戏名、下排 AppID（等宽小字），
     * 比原来两列青色文字条更好扫读，长名字也不会撑破一行。
     */
    private void renderGameGrid(final android.widget.LinearLayout grid, final java.util.List<GameItem> items,
                                final android.app.Dialog dlg, final android.widget.TextView countTv) {
        if (grid == null) return;
        final float density = getResources().getDisplayMetrics().density;
        final int cols = 3;
        final int gap = (int) (5 * density);
        grid.removeAllViews();
        if (items == null || items.isEmpty()) {
            android.widget.TextView empty = new android.widget.TextView(this);
            empty.setText("没有匹配的游戏");
            empty.setTextColor(0xFF8A93A3);
            empty.setTextSize(12);
            empty.setGravity(android.view.Gravity.CENTER);
            empty.setPadding(0, (int) (28 * density), 0, (int) (28 * density));
            grid.addView(empty, new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }
        android.widget.LinearLayout row = null;
        for (int i = 0; i < items.size(); i++) {
            if (i % cols == 0) {
                row = new android.widget.LinearLayout(this);
                row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                android.widget.LinearLayout.LayoutParams rlp = new android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = gap;
                grid.addView(row, rlp);
            }
            final GameItem it = items.get(i);
            android.widget.LinearLayout cell = new android.widget.LinearLayout(this);
            cell.setOrientation(android.widget.LinearLayout.VERTICAL);
            cell.setGravity(android.view.Gravity.CENTER);
            cell.setPadding(gap, (int) (9 * density), gap, (int) (9 * density));
            cell.setBackground(com.tencent.tim.TokenDialog.glass(this, 12, false));

            android.widget.TextView nm = new android.widget.TextView(this);
            nm.setText(it.name == null ? "未知" : it.name);
            nm.setTextColor(0xFFF7F8FA);
            nm.setTextSize(13);
            nm.setSingleLine(true);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            nm.setGravity(android.view.Gravity.CENTER);
            cell.addView(nm, new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));

            android.widget.TextView ap = new android.widget.TextView(this);
            String appid = com.tencent.tim.TokenStore.appidOfUrl(it.url);
            ap.setText(appid == null || appid.isEmpty() ? "----" : appid);
            ap.setTextColor(0xFF8A93A3);
            ap.setTextSize(9);
            ap.setTypeface(android.graphics.Typeface.MONOSPACE);
            ap.setSingleLine(true);
            ap.setGravity(android.view.Gravity.CENTER);
            android.widget.LinearLayout.LayoutParams apLp = new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
            apLp.topMargin = (int) (3 * density);
            cell.addView(ap, apLp);

            cell.setOnClickListener(v -> {
                try {
                    if (it != null && it.name != null && it.url != null) {
                        saveSelectedGame(it.name, it.url);
                        dlg.dismiss();
                    } else {
                        addLog("[错误] 游戏数据错误");
                        Toast.makeText(this, "游戏数据错误", Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    addLog("[错误] 选择游戏失败: " + e.getMessage());
                }
            });

            android.widget.LinearLayout.LayoutParams clp = new android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i % cols != 0) clp.leftMargin = gap;
            row.addView(cell, clp);
        }
        int rest = items.size() % cols;
        if (rest != 0 && row != null) {
            for (int k = rest; k < cols; k++) {
                android.view.View sp = new android.view.View(this);
                row.addView(sp, new android.widget.LinearLayout.LayoutParams(
                        0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            }
        }
    }

    private void loadGameList() {
        if (isMirrorAppidEnabled()) {
            // 镜像模式：只使用镜像列表（含上次镜像缓存），绝不混入本地/内置 AppID
            loadMirrorCachedGameList();
        } else {
            // 本地模式：本地 AppID 就是内置 AppID，直接使用内置列表
            loadBuiltinGameList();
        }
    }

    /** 镜像模式下的缓存列表：只接受来源为 mirror 的 synced_data。 */
    private void loadMirrorCachedGameList() {
        gameList.clear();
        SharedPreferences p = getSharedPreferences(PREF_NAME, MODE_PRIVATE);
        String source = p.getString(KEY_GAME_LIST_SOURCE, "");
        if (!"mirror".equals(source)) {
            addLog("[镜像] 暂无镜像缓存，等待拉取");
            // 镜像模式不能沿用本地/内置来源选中的 AppID
            clearSelectedGameForSourceSwitch();
            return;
        }
        String synced = p.getString(KEY_SYNCED_DATA, "");
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (String line : synced.split(";")) {
            int i = line.indexOf("|");
            if (i <= 0) continue;
            String name = line.substring(0, i);
            String appid = line.substring(i + 1);
            if (!com.tencent.tim.TokenStore.isNumericAppid(appid)) continue;
            if (!seen.add(appid)) continue;
            gameList.add(new GameItem("", name, buildLocalUrl(appid)));
        }
        addLog("[镜像] 缓存 games: " + gameList.size());
        ensureValidSelection();
    }

    /** 切换 AppID 来源后清空旧来源的选中游戏，避免镜像模式继续使用本地 AppID。 */
    private void clearSelectedGameForSourceSwitch() {
        getSharedPreferences(PREF_NAME, MODE_PRIVATE).edit()
                .remove(SELECTED_GAME_NAME_KEY)
                .remove(SELECTED_GAME_URL_KEY).apply();
        selectedGameName = "";
        selectedGameUrl = "";
        updateSelectGameButtonText();
    }

    /** 本地模式：直接使用内置 AppID 列表（不读取镜像缓存）。 */
    private void loadBuiltinGameList() {
        SharedPreferences p = getSharedPreferences(PREF_NAME, MODE_PRIVATE);
        gameList.clear();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        StringBuilder sb = new StringBuilder();
        for (String[] g : BUILTIN_GAMES) {
            if (!seen.add(g[1])) continue;
            gameList.add(new GameItem("", g[0], buildLocalUrl(g[1])));
            if (sb.length() > 0) sb.append(";");
            sb.append(g[0]).append("|").append(g[1]);
        }
        p.edit().putString(KEY_SYNCED_DATA, sb.toString())
                .putString(KEY_GAME_LIST_SOURCE, "local").apply();
        try { com.tencent.tim.TokenStore.invalidateGamesCache(); } catch (Throwable ignored) {}
        addLog("[本地] 内置 AppID: " + gameList.size());
        ensureValidSelection();
    }

    /**
     * 保证当前选中的游戏属于当前列表（镜像/本地切换后不能继续沿用旧来源的 AppID），
     * 否则选中列表第一个。
     */
    private void ensureValidSelection() {
        if (gameList.isEmpty()) return;
        SharedPreferences p = getSharedPreferences(PREF_NAME, MODE_PRIVATE);
        String saved = p.getString(SELECTED_GAME_URL_KEY, "");
        String savedName = p.getString(SELECTED_GAME_NAME_KEY, selectedGameName == null ? "" : selectedGameName);
        String savedAid = com.tencent.tim.TokenStore.appidOfUrl(saved);
        for (GameItem g : gameList) {
            if (savedName != null && !savedName.isEmpty() && g.name.equals(savedName)) {
                selectGameSilently(g);
                return;
            }
        }
        if (savedAid != null && !savedAid.isEmpty()) {
            for (GameItem g : gameList) {
                String aid = com.tencent.tim.TokenStore.appidOfUrl(g.url);
                if (savedAid.equals(aid)) {
                    selectGameSilently(g);
                    return;
                }
            }
        }
        GameItem first = gameList.get(0);
        saveSelectedGame(first.name, first.url);
        addLog("[游戏] 已自动选择: " + first.name);
    }

    /** 仅同步选中态，不弹 Toast（列表刷新/来源校验时使用）。 */
    private void selectGameSilently(GameItem g) {
        if (g == null) return;
        if (g.name.equals(selectedGameName) && g.url.equals(selectedGameUrl)) return;
        getSharedPreferences(PREF_NAME, MODE_PRIVATE).edit()
                .putString(SELECTED_GAME_NAME_KEY, g.name)
                .putString(SELECTED_GAME_URL_KEY, g.url).apply();
        selectedGameName = g.name;
        selectedGameUrl = g.url;
        updateSelectGameButtonText();
        addLog("[游戏] 已切换: " + g.name);
    }



    private boolean isFakeQrLoginEnabled() {
        return getSharedPreferences(PREF_NAME, MODE_PRIVATE).getBoolean(KEY_FAKE_QR_LOGIN, false);
    }

    private void updateFakeQrLoginButton() {
        if (fakeQrLoginButton == null) return;
        fakeQrLoginButton.setText(isFakeQrLoginEnabled() ? "抓号自登: 开启" : "抓号自登: 关闭");
    }

    private void toggleFakeQrLogin() {
        boolean next = !isFakeQrLoginEnabled();
        getSharedPreferences(PREF_NAME, MODE_PRIVATE).edit().putBoolean(KEY_FAKE_QR_LOGIN, next).apply();
        updateFakeQrLoginButton();
        addLog("[模式] 抓号自登已" + (next ? "开启" : "关闭"));
    }

    private boolean isFloatingSwitchEnabled() {
        return getSharedPreferences(PREF_NAME, MODE_PRIVATE).getBoolean(KEY_FLOATING_SWITCH, true);
    }

    private void updateFloatingSwitchButton() {
        if (floatingSwitchButton == null) return;
        floatingSwitchButton.setText(isFloatingSwitchEnabled() ? "模式切换: 开启" : "模式切换: 关闭");
    }

    private void toggleFloatingSwitch() {
        boolean next = !isFloatingSwitchEnabled();
        getSharedPreferences(PREF_NAME, MODE_PRIVATE).edit().putBoolean(KEY_FLOATING_SWITCH, next).apply();
        updateFloatingSwitchButton();
        addLog("[模式] 模式切换已" + (next ? "开启" : "关闭"));
    }

    private boolean isMirrorAppidEnabled() {
        return getSharedPreferences(PREF_NAME, MODE_PRIVATE).getBoolean(KEY_MIRROR_APPID, true);
    }

    private void updateAppidSourceButton() {
        if (appidSourceButton != null) {
            appidSourceButton.setText(isMirrorAppidEnabled() ? "appid:镜像" : "appid:本地");
        }
    }

    private void toggleAppidSource() {
        boolean mirror = !isMirrorAppidEnabled();
        getSharedPreferences(PREF_NAME, MODE_PRIVATE).edit().putBoolean(KEY_MIRROR_APPID, mirror).apply();
        updateAppidSourceButton();
        addLog("[镜像] appid 来源已切换为" + (mirror ? "镜像" : "本地"));
        switchGameListSource();
    }

    /** 切换 AppID 来源：清掉上一模式的缓存后按当前选择重新加载。 */
    private void switchGameListSource() {
        gameListGeneration++;
        getSharedPreferences(PREF_NAME, MODE_PRIVATE).edit()
                .remove(KEY_SYNCED_DATA)
                .remove(KEY_GAME_LIST_SOURCE)
                .remove(SELECTED_GAME_NAME_KEY)
                .remove(SELECTED_GAME_URL_KEY).apply();
        selectedGameName = "";
        selectedGameUrl = "";
        updateSelectGameButtonText();
        gameList.clear();
        try { com.tencent.tim.TokenStore.invalidateGamesCache(); } catch (Throwable ignored) {}
        refreshGameList();
    }

    /** 游戏列表镜像（GitHub 仓库内 release/games.txt）。旧 sslqq 云端地址已停用。 */
    private static final String[] GAME_LIST_MIRRORS = {
            "https://cdn.jsdelivr.net/gh/wsw0803/shq@main/release/games.txt",
            "https://gh-proxy.com/https://raw.githubusercontent.com/wsw0803/shq/main/release/games.txt",
            "https://raw.githubusercontent.com/wsw0803/shq/main/release/games.txt"
    };

    private void refreshGameList() {
        if (isMirrorAppidEnabled()) {
            // 镜像模式：只用镜像缓存 + 镜像拉取，不加载本地/内置 AppID
            addLog("[镜像] 加载镜像 AppID 列表");
            loadMirrorCachedGameList();
            loadGameListFromRepo();
        } else {
            // 本地模式：本地 AppID 就是内置 AppID
            addLog("[本地] 使用内置 AppID 列表");
            loadBuiltinGameList();
        }
    }

    private void loadGameListFromRepo() {
        final int generation = gameListGeneration;
        addLog("[镜像] 正在拉取游戏列表...");
        new Thread(() -> {
            String body = null;
            String lastError = "";
            for (String mirror : GAME_LIST_MIRRORS) {
                java.net.HttpURLConnection connection = null;
                try {
                    connection = (java.net.HttpURLConnection) new java.net.URL(mirror).openConnection();
                    connection.setRequestMethod("GET");
                    connection.setConnectTimeout(4000);
                    connection.setReadTimeout(5000);
                    connection.setInstanceFollowRedirects(true);
                    connection.setRequestProperty("User-Agent",
                            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
                    connection.setRequestProperty("Accept", "text/plain, */*");
                    int code = connection.getResponseCode();
                    if (code == 200) {
                        BufferedReader reader = new BufferedReader(
                                new InputStreamReader(connection.getInputStream(), "UTF-8"));
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = reader.readLine()) != null) sb.append(line).append("\n");
                        reader.close();
                        String text = sb.toString().trim();
                        if (!text.isEmpty()) {
                            body = text;
                            addLog("[镜像] 游戏列表拉取成功");
                            break;
                        }
                        lastError = "空内容";
                    } else {
                        lastError = "HTTP " + code;
                    }
                } catch (Exception e) {
                    lastError = e.getClass().getSimpleName() + ": " + e.getMessage();
                } finally {
                    if (connection != null) {
                        try { connection.disconnect(); } catch (Throwable ignored) {}
                    }
                }
            }
            final String finalBody = body;
            final String finalError = lastError;
            runOnUiThread(() -> {
                if (generation != gameListGeneration || !isMirrorAppidEnabled()) {
                    // 期间切换过 appid 来源（或已切到本地），丢弃旧请求结果，避免覆盖本地列表
                    return;
                }
                if (finalBody == null) {
                    addLog("[镜像] 拉取失败，保留当前镜像列表（不回退本地/内置）");
                    return;
                }
                applyGameListText(finalBody);
            });
        }).start();
    }

    /** 解析 release/games.txt：每行「名称|appid」，# 开头为注释。 */
    private void applyGameListText(String text) {
        java.util.List<GameItem> parsed = new java.util.ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        StringBuilder cache = new StringBuilder();
        for (String raw : text.split("\r?\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int sep = line.indexOf('|');
            if (sep <= 0) continue;
            String name = line.substring(0, sep).trim();
            String appid = line.substring(sep + 1).trim();
            if (name.isEmpty() || !com.tencent.tim.TokenStore.isNumericAppid(appid)) continue;
            if (!seen.add(appid)) continue;
            parsed.add(new GameItem("", name, buildLocalUrl(appid)));
            if (cache.length() > 0) cache.append(";");
            cache.append(name).append("|").append(appid);
        }
        if (parsed.isEmpty()) {
            addLog("[镜像] 列表格式无效，继续使用本地/内置列表");
            return;
        }
        getSharedPreferences(PREF_NAME, MODE_PRIVATE).edit()
                .putString(KEY_SYNCED_DATA, cache.toString())
                .putString(KEY_GAME_LIST_SOURCE, "mirror").apply();
        try { com.tencent.tim.TokenStore.invalidateGamesCache(); } catch (Throwable ignored) {}
        gameList.clear();
        gameList.addAll(parsed);
        addLog("[镜像] 已更新 " + gameList.size() + " 个游戏");
        ensureValidSelection();
    }

    private String buildLocalUrl(String appid) {
        return String.format(PTLOGIN_BASE, appid, appid);
    }

    public void hidePackage(String packageName) throws IOException {
        Process process = Runtime.getRuntime().exec("su");
        DataOutputStream out = new DataOutputStream(process.getOutputStream());
        out.writeBytes("pm hide " + packageName + "\n");
        out.writeBytes("exit\n");
        out.flush();
        out.close();
        try {
            process.waitFor();
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
    }

    public void unhidePackage(String packageName) throws IOException {
        Process process = Runtime.getRuntime().exec("su");
        DataOutputStream out = new DataOutputStream(process.getOutputStream());
        out.writeBytes("pm unhide " + packageName + "\n");
        out.writeBytes("exit\n");
        out.flush();
        out.close();
        try {
            process.waitFor();
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
    }

    public void startAgentActivity() {
        try {
            String mode;
            if (radioLoginMode.isChecked()) {
                mode = "login";
            } else {
                mode = "capture";
            }

            saveMode(mode);

            addLog("[启动] 启动上号界面，模式: " + mode);

            Intent intent = new Intent(this, AgentActivity.class);
            intent.putExtra("mode", mode);
            startActivityForResult(intent, REQUEST_AGENT_ACTIVITY);
        } catch (Exception e) {
            addLog("[错误] 启动失败 " + e.getMessage());
            Toast.makeText(this, "启动失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    /** 快速更新镜像：实时 raw 文件（带时间戳绕过缓存）；API/jsDelivr 作为后续兜底。 */
    private static final String[] UPDATE_MIRRORS = {
            "https://gh-proxy.com/https://raw.githubusercontent.com/wsw0803/shq/main/release/updates.json",
            "https://raw.githubusercontent.com/wsw0803/shq/main/release/updates.json"
    };
    private static final String UPDATE_API = "https://api.github.com/repos/wsw0803/shq/releases?per_page=100";
    private static final String UPDATE_JSDELIVR = "https://cdn.jsdelivr.net/gh/wsw0803/shq@main/release/updates.json";

    private static String withCacheBust(String url) {
        if (url == null) return url;
        if (url.contains("api.github.com")) return url;
        return url + (url.contains("?") ? "&" : "?") + "t=" + System.currentTimeMillis();
    }

    /**
     * 下载 APK 时套一层加速前缀。
     *
     * release 里的安装包走 github.com 直连在国内经常几十 KB/s 甚至断流，
     * 这几家反代对 release 资源是支持的，套上去至少能下完。
     */
    private static String speedUp(String url) {
        if (url == null || url.isEmpty()) return url;
        if (url.startsWith("https://github.com/")) return "https://gh-proxy.com/" + url;
        return url;
    }

    /**
     * 去掉加速前缀，得到 GitHub 上的原始地址。
     *
     * 版本清单里的地址本身就是 GitHub 直链，下载时会再套一次加速。
     * 前面拼过前缀的地址再去拼就会变成 https://gh-proxy.com/https://gh-proxy.com/... （必然 404），
     * 所以解析时统一还原成直链保存。
     */
    private static String directUrl(String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.startsWith("https://gh-proxy.com/")) u = u.substring("https://gh-proxy.com/".length());
        return u;
    }

    /**
     * 下载候选地址：加速线路优先，直连兜底。
     *
     * 原来只给一个 gh-proxy.com 的地址，镜像挂了就完全下不了。
     * 现在按「清单来源 → 加速前缀 → 直连」的顺序排，Updater 会逐个探测，
     * 谁先响应快就用谁。
     */
    private static java.util.List<String> downloadCandidates(String directUrl) {
        java.util.List<String> list = new java.util.ArrayList<>();
        String d = directUrl(directUrl);
        if (d.isEmpty()) return list;
        if (d.startsWith("https://github.com/")) {
            // 多个加速线路一起参与分片下载，聚合带宽；jsDelivr 的 latest.apk 镜像
            // 会经过大小校验，缓存未更新（大小不符）时自动跳过。
            list.add("https://gh-proxy.com/" + d);
            list.add("https://ghproxy.net/" + d);
            list.add("https://gh-proxy.org/" + d);
            list.add("https://cdn.jsdelivr.net/gh/wsw0803/shq@main/release/latest.apk");
            list.add("https://fastly.jsdelivr.net/gh/wsw0803/shq@main/release/latest.apk");
            list.add("https://ghfast.top/" + d);
            list.add(d);
        } else {
            list.add(d);
        }
        return list;
    }

    /**
     * 检查更新：多个镜像依次尝试，任意一个成功就弹窗。
     *
     * 原实现只认 api.github.com，国内网络打不开时点按钮完全没反应。
     * 现在先试 jsDelivr 上的静态清单，再试 gh-proxy 反代的 raw 文件，
     * 最后才回落到 GitHub API——三条都不通才提示失败。
     */
    static void checkForUpdates(final android.app.Activity act) {
        new Thread(() -> {
            final long startedAt = System.currentTimeMillis();
            String installedTmp = "0";
            try {
                installedTmp = act.getPackageManager().getPackageInfo(act.getPackageName(), 0).versionName;
            } catch (Throwable ignored) {
            }
            final String installed = installedTmp;

            // 1) 并发的实时 raw 镜像（带时间戳绕过 CDN 缓存），新版本发布后可立刻检测到
            final Object lock = new Object();
            final java.util.List<java.util.List<ReleaseInfo>> newerLists = new java.util.ArrayList<>();
            final boolean[] anySuccess = {false};
            final String[] lastError = {""};
            final int[] pending = {UPDATE_MIRRORS.length};
            for (final String base : UPDATE_MIRRORS) {
                new Thread(new Runnable() {
                    public void run() {
                        try {
                            String body = httpGet(withCacheBust(base), 3500, 5000);
                            if (body == null || body.trim().isEmpty()) throw new java.io.IOException("空响应");
                            java.util.List<ReleaseInfo> list = parseReleases(body, installed, base);
                            synchronized (lock) {
                                anySuccess[0] = true;
                                if (!list.isEmpty()) {
                                    newerLists.add(list);
                                    lock.notifyAll();
                                }
                            }
                        } catch (Throwable t) {
                            synchronized (lock) { lastError[0] = String.valueOf(t); }
                        } finally {
                            synchronized (lock) {
                                pending[0]--;
                                lock.notifyAll();
                            }
                        }
                    }
                }).start();
            }

            java.util.List<ReleaseInfo> newer = null;
            synchronized (lock) {
                long deadline = startedAt + 4500L;
                while (newerLists.isEmpty() && pending[0] > 0) {
                    long left = deadline - System.currentTimeMillis();
                    if (left <= 0) break;
                    try { lock.wait(Math.min(left, 150L)); } catch (InterruptedException e) { break; }
                }
                if (!newerLists.isEmpty()) {
                    int best = 0;
                    for (int i = 1; i < newerLists.size(); i++) {
                        if (compareVersion(highestVersion(newerLists.get(i)), highestVersion(newerLists.get(best))) > 0) {
                            best = i;
                        }
                    }
                    newer = newerLists.get(best);
                }
            }

            // 2) raw 镜像都失败时，回退到 GitHub API（实时）
            if (newer == null && !anySuccess[0]) {
                try {
                    String body = httpGet(UPDATE_API, 4000, 6000);
                    newer = parseReleases(body, installed, UPDATE_API);
                    anySuccess[0] = true;
                } catch (Throwable t) {
                    lastError[0] = String.valueOf(t);
                }
            }

            // 3) API 也失败时再试 jsDelivr（CDN 可能滞后）
            if (newer == null && !anySuccess[0]) {
                try {
                    String body = httpGet(withCacheBust(UPDATE_JSDELIVR), 4000, 6000);
                    newer = parseReleases(body, installed, UPDATE_JSDELIVR);
                    anySuccess[0] = true;
                } catch (Throwable t) {
                    lastError[0] = String.valueOf(t);
                }
            }

            final long elapsed = System.currentTimeMillis() - startedAt;
            if (!anySuccess[0] || newer == null) {
                act.runOnUiThread(() -> Toast.makeText(act, "检查更新失败：网络不通或镜像不可用", Toast.LENGTH_SHORT).show());
                return;
            }

            if (newer.isEmpty()) {
                final String msg = "已是最新版本 " + installed + "（" + elapsed + "ms）";
                act.runOnUiThread(() -> Toast.makeText(act, msg, Toast.LENGTH_SHORT).show());
                return;
            }

            java.util.Collections.sort(newer, (x, y) -> -compareVersion(x.version, y.version));
            final java.util.List<ReleaseInfo> list = newer;
            act.runOnUiThread(() -> showUpdateDialog(act, list));
        }).start();
    }

    private static String highestVersion(java.util.List<ReleaseInfo> list) {
        String best = "";
        for (ReleaseInfo r : list) {
            if (compareVersion(r.version, best) > 0) best = r.version;
        }
        return best;
    }

    private static String httpGet(String endpoint) throws Exception {
        return httpGet(endpoint, 8000, 10000);
    }

    private static String httpGet(String endpoint, int connectMs, int readMs) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(endpoint);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/vnd.github+json, application/json");
            conn.setRequestProperty("User-Agent", "WEI-Shq-Updater");
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            int code = conn.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line).append('\n');
            reader.close();
            return sb.toString();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * 解析版本清单，兼容两种格式：
     * 1) 自己生成的 {"updates":[{"v","t","u","s"}...]}（走 CDN/raw）
     * 2) GitHub API 的 releases 数组（走 api.github.com）
     * 只返回比当前版本高的条目。
     */
    /**
     * 解析版本清单。
     *
     * 空响应/空数组直接返回已是最新（0 条），不再抛异常：
     * jsDelivr 对不存在的文件会返回 200 + 空体，api.github.com 在没有 release 时返回 `[]`。
     * 原来这两种情况都会抛异常，被外层当成「镜像失败」继续试下一个，
     * 四条镜像全试完才提示「网络不通」，误导性很强。
     * 现在只有真正解析不出结构（HTML 错误页等）才算失败。
     */
    private static java.util.List<ReleaseInfo> parseReleases(String body, String installed)
            throws Exception {
        return parseReleases(body, installed, "");
    }

    private static java.util.List<ReleaseInfo> parseReleases(String body, String installed, String mirror)
            throws Exception {
        java.util.List<ReleaseInfo> out = new java.util.ArrayList<>();
        String text = body == null ? "" : body.trim();
        if (text.isEmpty()) return out;
        // 去掉可能的 UTF-8 BOM
        if (text.charAt(0) == '\uFEFF') text = text.substring(1).trim();
        if (text.isEmpty()) return out;

        if (text.startsWith("[")) {
            org.json.JSONArray arr = new org.json.JSONArray(text);
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject rel = arr.getJSONObject(i);
                if (rel.optBoolean("draft", false) || rel.optBoolean("prerelease", false)) continue;
                String tag = rel.optString("tag_name", "");
                String ver = tag.startsWith("v") ? tag.substring(1) : tag;
                if (ver.isEmpty() || compareVersion(ver, installed) <= 0) continue;

                org.json.JSONArray assets = rel.optJSONArray("assets");
                if (assets == null || assets.length() == 0) continue;

                // 优先取 .apk；没有 apk 时退回第一个资源。
                // 原来「退回第一个资源」放在循环里，会把签名/哈希等非 apk 文件也可能选中，
                // 现在先扫一遍 apk，扫不到再退回。
                String apkUrl = "";
                long apkSize = 0;
                for (int a = 0; a < assets.length(); a++) {
                    org.json.JSONObject as = assets.optJSONObject(a);
                    if (as == null) continue;
                    String nm = as.optString("name", "").toLowerCase();
                    String u2 = as.optString("browser_download_url", "");
                    if (u2.isEmpty()) continue;
                    if (nm.endsWith(".apk")) {
                        apkUrl = u2;
                        apkSize = as.optLong("size", 0);
                        break;
                    }
                }
                if (apkUrl.isEmpty()) {
                    for (int a = 0; a < assets.length(); a++) {
                        org.json.JSONObject as = assets.optJSONObject(a);
                        if (as == null) continue;
                        String u2 = as.optString("browser_download_url", "");
                        if (u2.isEmpty()) continue;
                        apkUrl = u2;
                        apkSize = as.optLong("size", 0);
                        break;
                    }
                }
                if (apkUrl.isEmpty()) continue;

                ReleaseInfo info = new ReleaseInfo();
                info.version = ver;
                info.title = rel.optString("name", "");
                if (info.title.isEmpty()) info.title = "shq v" + ver;
                info.body = rel.optString("body", "");
                info.apkUrl = speedUp(apkUrl);
                info.size = apkSize;
                info.source = directUrl(apkUrl);
                out.add(info);
            }
            return out;
        }

        // 只处理 JSON 对象；HTML 错误页等情况在这里判为失败，交给外层试下一个镜像
        if (!text.startsWith("{")) {
            throw new java.io.IOException("不是合法的版本清单: " + text.substring(0, Math.min(80, text.length())));
        }
        org.json.JSONObject root = new org.json.JSONObject(text);
        org.json.JSONArray arr = root.optJSONArray("updates");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            org.json.JSONObject rel = arr.getJSONObject(i);
            String ver = rel.optString("v", "");
            if (ver.startsWith("v")) ver = ver.substring(1);
            if (ver.isEmpty() || compareVersion(ver, installed) <= 0) continue;
            String apkUrl = rel.optString("u", "");
            if (apkUrl.isEmpty()) continue;
            ReleaseInfo info = new ReleaseInfo();
            info.version = ver;
            info.title = rel.optString("t", "");
            if (info.title.isEmpty()) info.title = "shq v" + ver;
            info.apkUrl = speedUp(apkUrl);
            info.size = rel.optLong("s", 0);
            info.source = directUrl(apkUrl);
            out.add(info);
        }
        // 兜底：清单里给的顺序不一定可靠，最后统一按版本号从新到旧排
        java.util.Collections.sort(out, (x, y) -> -compareVersion(x.version, y.version));
        return out;
    }

    private static int parseIntSafe(String v) {
        try {
            return Integer.parseInt(v.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static int compareVersion(String a, String b) {
        if (a == null) a = "";
        if (b == null) b = "";
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int va = i < x.length ? parseIntSafe(x[i]) : 0;
            int vb = i < y.length ? parseIntSafe(y[i]) : 0;
            if (va != vb) return va < vb ? -1 : 1;
        }
        return 0;
    }

    /**
     * 更新弹窗：列出所有可更新的版本（各自的 GitHub 标题），非强制。
     *
     * 用户点某一条即下载该版本；默认高亮最新版。
     */
    private static void showUpdateDialog(final android.app.Activity act, java.util.List<ReleaseInfo> releases) {
        final android.app.Dialog dlg = new android.app.Dialog(act);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dlg.getWindow().setLayout((int)(act.getResources().getDisplayMetrics().widthPixels * 0.86f),
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT);
        }

        float density = act.getResources().getDisplayMetrics().density;
        android.widget.LinearLayout root = new android.widget.LinearLayout(act);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        root.setBackground(com.tencent.tim.TokenDialog.glass(act, 22, true));
        int p = (int)(16 * density);
        root.setPadding(p, p, p, p);

        android.widget.TextView title = new android.widget.TextView(act);
        title.setText("发现 " + releases.size() + " 个新版本");
        title.setTextColor(0xFFF5F7FA);
        title.setTextSize(17);
        title.setGravity(android.view.Gravity.CENTER);
        root.addView(title);

        android.widget.TextView tip = new android.widget.TextView(act);
        tip.setText("可以立即更新，也可以稍后再更新，不影响当前使用");
        tip.setTextColor(0xFF9CA3AF);
        tip.setTextSize(12);
        tip.setGravity(android.view.Gravity.CENTER);
        android.widget.LinearLayout.LayoutParams tipLp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        tipLp.topMargin = (int)(8 * density);
        tipLp.bottomMargin = (int)(12 * density);
        tip.setLayoutParams(tipLp);
        root.addView(tip);

        // 版本列表：每条显示 GitHub Release 的标题 + 版本号
        android.widget.ScrollView scroll = new android.widget.ScrollView(act);
        android.widget.LinearLayout list = new android.widget.LinearLayout(act);
        list.setOrientation(android.widget.LinearLayout.VERTICAL);

        final ReleaseInfo[] chosen = new ReleaseInfo[]{ releases.get(0) };

        for (int i = 0; i < releases.size(); i++) {
            final int index = i;
            final ReleaseInfo info = releases.get(i);

            android.widget.TextView row = new android.widget.TextView(act);
            String label = info.title;
            if (!label.contains(info.version)) {
                label = label + "  (" + info.version + ")";
            }
            if (i == 0) label = "★ " + label;
            row.setText(label);
            row.setTextSize(14);
            row.setTextColor(i == 0 ? 0xFF22D3EE : 0xFFD5DBDB);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding((int)(10 * density), (int)(10 * density),
                    (int)(10 * density), (int)(10 * density));
            row.setBackground(com.tencent.tim.TokenDialog.glass(act, 12, false));

            android.widget.LinearLayout.LayoutParams rowLp = new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = (int)(6 * density);
            row.setLayoutParams(rowLp);

            row.setOnClickListener(v -> {
                chosen[0] = info;
                for (int k = 0; k < list.getChildCount(); k++) {
                    android.view.View c = list.getChildAt(k);
                    if (c instanceof android.widget.TextView) {
                        ((android.widget.TextView) c).setTextColor(k == index ? 0xFF22D3EE : 0xFFD5DBDB);
                    }
                }
            });
            list.addView(row);
        }

        scroll.addView(list);
        android.widget.LinearLayout.LayoutParams scrollLp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.bottomMargin = (int)(12 * density);
        scroll.setLayoutParams(scrollLp);
        root.addView(scroll, scrollLp);

        android.widget.LinearLayout btnRow = new android.widget.LinearLayout(act);
        btnRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);

        android.widget.Button btnLater = new android.widget.Button(act);
        btnLater.setText("以后再说");
        btnLater.setTextColor(0xFF9CA3AF);
        btnLater.setBackground(com.tencent.tim.TokenDialog.glass(act, 12, false));
        btnLater.setOnClickListener(v -> dlg.dismiss());
        android.widget.LinearLayout.LayoutParams lp1 = new android.widget.LinearLayout.LayoutParams(
                0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        lp1.rightMargin = (int)(6 * density);
        btnRow.addView(btnLater, lp1);

        android.widget.Button btnOk = new android.widget.Button(act);
        btnOk.setText("更新所选版本");
        btnOk.setTextColor(0xFF000000);
        btnOk.setBackground(com.tencent.tim.TokenDialog.glass(act, 12, true));
        btnOk.setOnClickListener(v -> {
            final ReleaseInfo target = chosen[0];
            dlg.dismiss();
            java.util.List<String> cands = downloadCandidates(target.apkUrl);
            String first = cands.isEmpty() ? target.apkUrl : cands.get(0);
            Updater.start(act, first, target.size,
                    () -> act.runOnUiThread(() -> {
                        Toast.makeText(act, "更新失败，请稍后重试", Toast.LENGTH_SHORT).show();
                    }), cands);
        });
        android.widget.LinearLayout.LayoutParams lp2 = new android.widget.LinearLayout.LayoutParams(
                0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        lp2.leftMargin = (int)(6 * density);
        btnRow.addView(btnOk, lp2);

        root.addView(btnRow);
        dlg.setContentView(root);
        // 允许返回键 / 点击外部关闭，不强制更新
        dlg.setCancelable(true);
        dlg.setCanceledOnTouchOutside(true);
        dlg.show();
        Ui.applyDialog(dlg);
    }
}
