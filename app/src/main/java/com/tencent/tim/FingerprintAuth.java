package com.tencent.tim;

import android.annotation.TargetApi;
import android.app.Activity;
import android.content.Context;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.hardware.fingerprint.FingerprintManager;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;

/**
 * 系统指纹验证封装（不依赖 androidx.biometric，也不申请运行时权限：
 * USE_BIOMETRIC / USE_FINGERPRINT 都是普通权限）。
 *
 * <ul>
 *   <li>API 29+：{@link BiometricManager#canAuthenticate()} 判断可用性。</li>
 *   <li>API 23-28：{@link FingerprintManager#isHardwareDetected()} 且
 *       {@link FingerprintManager#hasEnrolledFingerprints()} 判断可用性。</li>
 *   <li>API 28+：平台 {@link BiometricPrompt}。</li>
 *   <li>API 23-27：{@link FingerprintManager#authenticate}。</li>
 *   <li>API &lt; 23：不支持，直接回调错误。</li>
 * </ul>
 *
 * <p>各版本专属类型都隔离在对应的嵌套静态类中，仅按 SDK_INT 调用，避免低版本 VerifyError。
 * 所有回调都在主线程触发（BiometricPrompt 使用 activity.getMainExecutor()，
 * FingerprintManager 使用主线程 Handler）。
 */
public final class FingerprintAuth {

    /** 指纹验证结果回调。 */
    public interface Callback {
        void onSuccess();

        void onError(String message);
    }

    private static final String MSG_UNSUPPORTED = "设备不支持指纹验证";
    private static final String MSG_CANCELED = "已取消指纹验证";
    private static final String MSG_LOCKOUT = "指纹尝试次数过多，请稍后再试";
    private static final String MSG_UNAVAILABLE = "设备不支持指纹或未录入指纹";
    private static final String MSG_FAILED = "指纹验证失败";
    /** 当前正在进行的指纹验证取消句柄（主线程使用）。 */
    private static volatile CancellationSignal currentSignal;

    private FingerprintAuth() {
    }

    /** 取消当前正在显示的指纹验证（弹窗关闭/页面结束时调用）。 */
    public static void cancel() {
        CancellationSignal s = currentSignal;
        currentSignal = null;
        if (s != null) {
            try {
                s.cancel();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 当前设备是否支持指纹且已录入指纹。任何异常都视为不可用。 */
    public static boolean isAvailable(Context c) {
        if (c == null) return false;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                return Api29.isAvailable(c);
            }
            if (Build.VERSION.SDK_INT >= 23) {
                return Api23.isAvailable(c);
            }
        } catch (Throwable t) {
            return false;
        }
        return false;
    }

    /**
     * 发起指纹验证。成功调用 {@link Callback#onSuccess()}，失败/取消/不可用调用
     * {@link Callback#onError(String)}（中文提示），回调在主线程。
     */
    public static void authenticate(Activity activity, String title, String subtitle, Callback cb) {
        if (cb == null) return;
        if (activity == null) {
            cb.onError(MSG_FAILED);
            return;
        }
        cancel();
        final CancellationSignal signal = new CancellationSignal();
        currentSignal = signal;
        final Callback wrapped = new Callback() {
            @Override
            public void onSuccess() {
                // 已取消（currentSignal 被清空）或被新请求取代：忽略迟到的回调
                if (currentSignal != signal) return;
                currentSignal = null;
                cb.onSuccess();
            }

            @Override
            public void onError(String message) {
                if (currentSignal != signal) return;
                currentSignal = null;
                cb.onError(message);
            }
        };
        if (Build.VERSION.SDK_INT >= 28) {
            if (!isAvailable(activity)) {
                if (currentSignal == signal) currentSignal = null;
                cb.onError(MSG_UNAVAILABLE);
                return;
            }
            try {
                Api28.authenticate(activity, title, subtitle, signal, wrapped);
            } catch (Throwable t) {
                if (currentSignal == signal) currentSignal = null;
                cb.onError(MSG_FAILED);
            }
            return;
        }
        if (Build.VERSION.SDK_INT >= 23) {
            if (!isAvailable(activity)) {
                if (currentSignal == signal) currentSignal = null;
                cb.onError(MSG_UNAVAILABLE);
                return;
            }
            try {
                Api23.authenticate(activity, signal, wrapped);
            } catch (Throwable t) {
                if (currentSignal == signal) currentSignal = null;
                cb.onError(MSG_FAILED);
            }
            return;
        }
        if (currentSignal == signal) currentSignal = null;
        cb.onError(MSG_UNSUPPORTED);
    }

    /** API 29+：BiometricManager。 */
    @TargetApi(29)
    private static final class Api29 {
        private Api29() {
        }

        static boolean isAvailable(Context c) {
            BiometricManager bm = c.getSystemService(BiometricManager.class);
            return bm != null && bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS;
        }
    }

    /** API 28+：平台 BiometricPrompt。 */
    @TargetApi(28)
    private static final class Api28 {
        private Api28() {
        }

        static void authenticate(final Activity activity, String title, String subtitle,
                                 CancellationSignal signal, final Callback cb) {
            BiometricPrompt prompt = new BiometricPrompt.Builder(activity)
                    .setTitle(title == null ? "" : title)
                    .setSubtitle(subtitle == null ? "" : subtitle)
                    .setNegativeButton("取消", activity.getMainExecutor(),
                            new android.content.DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(android.content.DialogInterface dialog, int which) {
                                    cb.onError(MSG_CANCELED);
                                }
                            })
                    .build();
            prompt.authenticate(signal, activity.getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                            cb.onSuccess();
                        }

                        @Override
                        public void onAuthenticationError(int errorCode, CharSequence errString) {
                            cb.onError(errorMessage(errorCode));
                        }

                        @Override
                        public void onAuthenticationFailed() {
                            // 单次指纹不匹配：系统会继续允许重试，不结束流程
                        }

                        @Override
                        public void onAuthenticationHelp(int helpCode, CharSequence helpString) {
                            // 提示信息，忽略
                        }
                    });
        }

        private static String errorMessage(int errorCode) {
            switch (errorCode) {
                case 5:  // BiometricPrompt.ERROR_CANCELED
                case 10: // BiometricPrompt.ERROR_USER_CANCELED
                case 13: // BiometricPrompt.ERROR_NEGATIVE_BUTTON
                    return MSG_CANCELED;
                case 7:  // BiometricPrompt.ERROR_LOCKOUT
                case 9:  // BiometricPrompt.ERROR_LOCKOUT_PERMANENT
                    return MSG_LOCKOUT;
                case 1:  // BiometricPrompt.ERROR_HW_UNAVAILABLE
                case 11: // BiometricPrompt.ERROR_NO_BIOMETRICS
                case 12: // BiometricPrompt.ERROR_HW_NOT_PRESENT
                    return MSG_UNAVAILABLE;
                default:
                    return MSG_FAILED;
            }
        }
    }

    /** API 23-28：FingerprintManager（验证流程仅用于 API 23-27）。 */
    @TargetApi(23)
    @SuppressWarnings("deprecation")
    private static final class Api23 {
        private Api23() {
        }

        // 以下常量在较新平台才加入 FingerprintManager，这里用数值避免低版本引用问题
        private static final int ERROR_USER_CANCELED = 10;   // API 26+
        private static final int ERROR_NO_FINGERPRINTS = 11; // API 28+
        private static final int ERROR_HW_NOT_PRESENT = 12;  // API 28+

        static boolean isAvailable(Context c) {
            FingerprintManager fm = (FingerprintManager) c.getSystemService(Context.FINGERPRINT_SERVICE);
            return fm != null && fm.isHardwareDetected() && fm.hasEnrolledFingerprints();
        }

        static void authenticate(final Activity activity, CancellationSignal signal, final Callback cb) {
            FingerprintManager fm = (FingerprintManager) activity.getSystemService(Context.FINGERPRINT_SERVICE);
            if (fm == null) {
                cb.onError(MSG_UNAVAILABLE);
                return;
            }
            fm.authenticate(null, signal, 0, new FingerprintManager.AuthenticationCallback() {
                @Override
                public void onAuthenticationSucceeded(FingerprintManager.AuthenticationResult result) {
                    cb.onSuccess();
                }

                @Override
                public void onAuthenticationError(int errorCode, CharSequence errString) {
                    cb.onError(errorMessage(errorCode));
                }

                @Override
                public void onAuthenticationFailed() {
                    // 单次指纹不匹配：系统会继续允许重试，不结束流程
                }

                @Override
                public void onAuthenticationHelp(int helpCode, CharSequence helpString) {
                    // 提示信息，忽略
                }
            }, new Handler(Looper.getMainLooper()));
        }

        private static String errorMessage(int errorCode) {
            switch (errorCode) {
                case FingerprintManager.FINGERPRINT_ERROR_CANCELED:
                case ERROR_USER_CANCELED:
                    return MSG_CANCELED;
                case FingerprintManager.FINGERPRINT_ERROR_LOCKOUT:
                case FingerprintManager.FINGERPRINT_ERROR_LOCKOUT_PERMANENT:
                    return MSG_LOCKOUT;
                case FingerprintManager.FINGERPRINT_ERROR_HW_UNAVAILABLE:
                case ERROR_NO_FINGERPRINTS:
                case ERROR_HW_NOT_PRESENT:
                    return MSG_UNAVAILABLE;
                default:
                    return MSG_FAILED;
            }
        }
    }
}
