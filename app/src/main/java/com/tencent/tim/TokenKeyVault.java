package com.tencent.tim;

import android.annotation.TargetApi;
import android.content.Context;
import android.os.Build;
import android.provider.Settings;
import android.util.Base64;

import java.nio.charset.Charset;
import java.security.Key;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

/**
 * Token 密钥的"设备绑定"包装层。
 *
 * <p>目的：让落盘的 Token 密钥不以明文出现，并且与当前设备/应用绑定：
 * <ul>
 *   <li>API 23+：使用 AndroidKeyStore 中别名为 {@value #KEY_ALIAS} 的 AES-256/GCM 密钥加密，
 *       结果格式 {@code KS1:<Base64(NO_WRAP)>}，内容为 1 字节版本(1) + 12 字节 IV + 密文(含 128 位 tag)。
 *       该 Keystore 密钥不要求用户认证，因此开机后可自动读取。</li>
 *   <li>API &lt; 23，或 Keystore 不可用/抛异常：回退为
 *       {@code OB1:} + {@link TokenCrypto#encrypt(String, String)}，密钥由 ANDROID_ID 与包名派生。
 *       这只是混淆级别的保护，安全性弱于 Keystore，但不会让明文落盘。</li>
 * </ul>
 *
 * <p>所有 AndroidKeyStore（API 23）相关代码都隔离在 {@link Api23} 中，仅在
 * {@code Build.VERSION.SDK_INT >= 23} 时调用，避免 Android 5.x 上的类校验失败。
 */
final class TokenKeyVault {

    private static final String PREFIX_KEYSTORE = Sec.s("116fa01d");
    private static final String PREFIX_OBFUSCATED = Sec.s("157ea01d");
    private static final String KEYSTORE_PROVIDER = Sec.s("1b52f5558b0279b327d720b1354ef4");
    private static final String KEY_ALIAS = Sec.s("2954e0789004769d2cf118a02363e655851b428e73");
    private static final String TRANSFORMATION = Sec.s("1b79c208a32850d70cc123a43e58f84983");
    private static final int VERSION = 1;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int TAG_BYTES = TAG_BITS / 8;
    private static final int KEY_BITS = 256;
    private static final String DEVICE_SECRET_PREFIX = Sec.s("2954e00a800e6b9121cb5eb33b49fd53c91d2c84");
    private static final Charset UTF8 = Charset.forName("UTF-8");
    /** 串行化 Keystore 密钥的创建与加解密，避免并发首次生成密钥时互相干扰。 */
    private static final Object LOCK = new Object();

    private TokenKeyVault() {
    }

    /**
     * 包装 Token 密钥，返回可落盘的字符串（{@code KS1:} 或 {@code OB1:} 前缀）。
     *
     * @throws IllegalArgumentException key 为空
     * @throws IllegalStateException    连回退加密都失败时
     */
    static String wrap(Context ctx, String key) throws Exception {
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("key is empty");
        }
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                return PREFIX_KEYSTORE + Api23.encrypt(key);
            } catch (Exception e) {
                // Keystore 不可用（模拟器、部分 ROM、密钥损坏等）→ 回退到设备绑定加密
            }
        }
        String secret = deviceSecret(ctx);
        if (secret == null) {
            throw new IllegalStateException("context is null");
        }
        return PREFIX_OBFUSCATED + TokenCrypto.encrypt(key, secret);
    }

    /**
     * 解包 {@link #wrap} 生成的字符串。
     *
     * @return 原始 Token 密钥；前缀未知、格式错误、密钥不匹配或任何异常时返回 null
     */
    static String unwrap(Context ctx, String blob) {
        if (blob == null) return null;
        String s = blob.trim();
        try {
            if (s.startsWith(PREFIX_KEYSTORE)) {
                if (Build.VERSION.SDK_INT < 23) return null;
                byte[] payload = Base64.decode(s.substring(PREFIX_KEYSTORE.length()), Base64.DEFAULT);
                if (payload == null) return null;
                return Api23.decrypt(payload);
            }
            if (s.startsWith(PREFIX_OBFUSCATED)) {
                String secret = deviceSecret(ctx);
                if (secret == null) return null;
                return TokenCrypto.decrypt(s.substring(PREFIX_OBFUSCATED.length()), secret);
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 回退方案使用的设备密钥：{@code "shq-device-vault-v1|" + ANDROID_ID + "|" + 包名}。
     * 读取失败时以空串代替，保证同一设备上的结果稳定。
     */
    private static String deviceSecret(Context ctx) {
        if (ctx == null) return null;
        String androidId = null;
        String pkg = null;
        try {
            androidId = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
        } catch (Exception e) {
            androidId = null;
        }
        try {
            pkg = ctx.getPackageName();
        } catch (Exception e) {
            pkg = null;
        }
        return DEVICE_SECRET_PREFIX + (androidId == null ? "" : androidId) + "|" + (pkg == null ? "" : pkg);
    }

    /**
     * AndroidKeyStore（API 23+）实现。所有 android.security.keystore.* 引用都集中在这里，
     * 外部只会在 SDK_INT &gt;= 23 时调用。
     */
    @TargetApi(23)
    private static final class Api23 {

        private Api23() {
        }

        /** 加密并返回 Base64(NO_WRAP) 的 1 + 12 + 密文(含 tag) 字节。 */
        static String encrypt(String plaintext) throws Exception {
            synchronized (LOCK) {
                SecretKey key = getOrCreateKey();
                Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                // 不传 IV：由 Keystore 生成随机 12 字节 IV（randomized encryption 默认开启）
                cipher.init(Cipher.ENCRYPT_MODE, key);
                byte[] iv = cipher.getIV();
                if (iv == null || iv.length != IV_BYTES) {
                    throw new IllegalStateException("unexpected IV length: " + (iv == null ? -1 : iv.length));
                }
                byte[] cipherText = cipher.doFinal(plaintext.getBytes(UTF8));
                byte[] out = new byte[1 + IV_BYTES + cipherText.length];
                out[0] = (byte) VERSION;
                System.arraycopy(iv, 0, out, 1, IV_BYTES);
                System.arraycopy(cipherText, 0, out, 1 + IV_BYTES, cipherText.length);
                return Base64.encodeToString(out, Base64.NO_WRAP);
            }
        }

        /** 解密 {@link #encrypt} 生成的字节；只读取已有密钥，不新建。 */
        static String decrypt(byte[] payload) throws Exception {
            if (payload == null || payload.length < 1 + IV_BYTES + TAG_BYTES) {
                throw new IllegalArgumentException("payload too short");
            }
            if ((payload[0] & 0xFF) != VERSION) {
                throw new IllegalArgumentException("unsupported version");
            }
            byte[] iv = new byte[IV_BYTES];
            System.arraycopy(payload, 1, iv, 0, IV_BYTES);
            int ctLen = payload.length - 1 - IV_BYTES;
            byte[] cipherText = new byte[ctLen];
            System.arraycopy(payload, 1 + IV_BYTES, cipherText, 0, ctLen);
            synchronized (LOCK) {
                SecretKey key = getKey();
                Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
                byte[] plain = cipher.doFinal(cipherText);
                return new String(plain, UTF8);
            }
        }

        private static SecretKey getKey() throws Exception {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            Key k = ks.getKey(KEY_ALIAS, null);
            if (k == null) {
                throw new IllegalStateException("keystore key missing: " + KEY_ALIAS);
            }
            if (!(k instanceof SecretKey)) {
                throw new IllegalStateException("unexpected key type for: " + KEY_ALIAS);
            }
            return (SecretKey) k;
        }

        private static SecretKey getOrCreateKey() throws Exception {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            Key existing = ks.getKey(KEY_ALIAS, null);
            if (existing instanceof SecretKey) {
                return (SecretKey) existing;
            }
            if (existing != null) {
                throw new IllegalStateException("unexpected key type for: " + KEY_ALIAS);
            }
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
            KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(KEY_BITS)
                    // 不要求用户认证，否则锁屏/开机后无法自动读取 Token
                    .setUserAuthenticationRequired(false)
                    .build();
            kg.init(spec);
            return kg.generateKey();
        }
    }
}
