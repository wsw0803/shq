package com.tencent.tim;

import android.app.Application;

public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        // 启动即触发所有应用 SharedPreferences 的混淆迁移（含上号页的 MyPrefs/raw_text），
        // 避免升级后旧明文文件要等到打开对应页面才被处理。
        SecurePrefs.get(this);
        SecurePrefs.get(this, "MyPrefs");
        TokenStore.init(this);
    }
}
