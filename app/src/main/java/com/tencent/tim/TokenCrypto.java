package com.tencent.tim;

import java.nio.charset.Charset;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Token 文件的纯 Java 加解密工具（不依赖 android.*，JVM 单测可直接运行）。
 *
 * 算法：PBKDF2WithHmacSHA1（10000 次迭代，256 位密钥）+ AES/GCM/NoPadding。
 * 每次加密随机生成 16 字节 salt 与 12 字节 IV，同一明文每次得到的密文都不同。
 * 存储格式：{@code SHQENC1:<salt 十六进制>:<iv 十六进制>:<密文+认证标签 十六进制>}。
 * 认证标签由 GCM 提供：密钥错误、密文被改动或格式损坏时 {@link #decrypt} 一律返回 null，
 * 绝不返回乱码。
 */
public final class TokenCrypto {

    /** 密文前缀，用于识别文件是否已加密。 */
    public static final String MAGIC = "SHQENC1:";

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String KDF = "PBKDF2WithHmacSHA1";
    private static final int ITERATIONS = 10000;
    private static final int KEY_BITS = 256;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int MIN_SALT_BYTES = 8;
    private static final int MIN_IV_BYTES = 12;
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final SecureRandom RNG = new SecureRandom();

    private TokenCrypto() {
    }

    /** 是否为本工具生成的密文格式（忽略开头空白）。 */
    public static boolean isEncrypted(String stored) {
        if (stored == null) return false;
        int i = 0;
        int n = stored.length();
        while (i < n && Character.isWhitespace(stored.charAt(i))) i++;
        return i + MAGIC.length() <= n && stored.regionMatches(i, MAGIC, 0, MAGIC.length());
    }

    /**
     * 加密明文，返回带 magic 前缀的存储串。
     *
     * @throws IllegalArgumentException 明文或密钥为空
     * @throws IllegalStateException    运行环境缺少所需加密算法
     */
    public static String encrypt(String plaintext, String key) {
        if (plaintext == null) throw new IllegalArgumentException("plaintext is null");
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("key is empty");
        byte[] salt = new byte[SALT_BYTES];
        byte[] iv = new byte[IV_BYTES];
        RNG.nextBytes(salt);
        RNG.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, deriveKey(key, salt), new GCMParameterSpec(TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plaintext.getBytes(UTF8));
            StringBuilder sb = new StringBuilder(MAGIC.length() + (SALT_BYTES + IV_BYTES + cipherText.length) * 2 + 2);
            sb.append(MAGIC);
            sb.append(toHex(salt));
            sb.append(':');
            sb.append(toHex(iv));
            sb.append(':');
            sb.append(toHex(cipherText));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("encrypt failed: " + e, e);
        }
    }

    /**
     * 解密 {@link #encrypt} 生成的存储串。
     *
     * @return 明文；若不是本格式、密钥不匹配、密文被改动或格式损坏时返回 null
     */
    public static String decrypt(String stored, String key) {
        if (stored == null || key == null || key.isEmpty()) return null;
        int start = 0;
        int n = stored.length();
        while (start < n && Character.isWhitespace(stored.charAt(start))) start++;
        if (start + MAGIC.length() > n || !stored.regionMatches(start, MAGIC, 0, MAGIC.length())) return null;
        String body = stored.substring(start + MAGIC.length()).trim();
        int p1 = body.indexOf(':');
        if (p1 <= 0) return null;
        int p2 = body.indexOf(':', p1 + 1);
        if (p2 <= p1 + 1) return null;
        if (body.indexOf(':', p2 + 1) >= 0) return null;
        byte[] salt = fromHex(body.substring(0, p1));
        byte[] iv = fromHex(body.substring(p1 + 1, p2));
        byte[] cipherText = fromHex(body.substring(p2 + 1));
        if (salt == null || iv == null || cipherText == null) return null;
        if (salt.length < MIN_SALT_BYTES || iv.length < MIN_IV_BYTES) return null;
        if (cipherText.length < TAG_BITS / 8) return null;
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(key, salt), new GCMParameterSpec(TAG_BITS, iv));
            byte[] plain = cipher.doFinal(cipherText);
            return new String(plain, UTF8);
        } catch (Exception e) {
            // AEADBadTagException：密钥不对或密文被篡改/损坏，按约定返回 null
            return null;
        }
    }

    private static SecretKeySpec deriveKey(String key, byte[] salt) throws Exception {
        char[] chars = key.toCharArray();
        PBEKeySpec spec = new PBEKeySpec(chars, salt, ITERATIONS, KEY_BITS);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance(KDF);
            byte[] raw = factory.generateSecret(spec).getEncoded();
            try {
                return new SecretKeySpec(raw, "AES");
            } finally {
                Arrays.fill(raw, (byte) 0);
            }
        } finally {
            Arrays.fill(chars, '\0');
            spec.clearPassword();
        }
    }

    // ===== 自己实现的十六进制编解码（不依赖 android.util.Base64 / java.util.Base64）=====

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    static String toHex(byte[] data) {
        if (data == null) return "";
        char[] out = new char[data.length * 2];
        for (int i = 0; i < data.length; i++) {
            int v = data[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    /** 严格十六进制解码：长度为奇数、出现非法字符一律返回 null。 */
    static byte[] fromHex(String hex) {
        if (hex == null) return null;
        int len = hex.length();
        if ((len & 1) != 0) return null;
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            int hi = hexVal(hex.charAt(i));
            int lo = hexVal(hex.charAt(i + 1));
            if (hi < 0 || lo < 0) return null;
            out[i / 2] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static int hexVal(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }
}