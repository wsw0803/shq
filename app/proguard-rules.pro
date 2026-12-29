# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# WebView JS 桥：@JavascriptInterface 方法不能被混淆/裁剪
-keepclassmembers class com.tencent.tim.LoginWebBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.tencent.tim.LoginWebBridge { *; }

# 安全相关类（TokenCrypto / TokenKeyVault / FingerprintAuth / TokenStore 等）故意不 keep，
# 交给 R8 重命名、内联、裁剪；这里只保留 Android 组件与 JS 桥必需的规则。
# 统一重打包到无意义包名，并允许修改访问权限以增强混淆。
-repackageclasses 'o'
-allowaccessmodification

# 不保留行号与源文件名，降低逆向定位精度（崩溃堆栈将不带行号）
-renamesourcefileattribute SourceFile
