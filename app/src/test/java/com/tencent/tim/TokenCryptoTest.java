package com.tencent.tim;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * TokenCrypto 的单元测试（纯 JVM，不依赖 Android）。
 *
 * 重点覆盖：默认密钥可逆、错误密钥无法解密、密文不泄露明文、同一明文每次密文不同。
 */
public class TokenCryptoTest {

    private static final String DEFAULT_KEY = "123456";
    private static final String TOKEN = "access_token=TEST_ACCESS_0123456789ABCDEF&expires_in=5184000&openid=TEST_OPENID"
            + "&pay_token=TEST_PAY_0123456789ABCDEF&";
    private static final String SAVED_LINE = "备注 2026-11-13 12:34:56|1104466820|" + TOKEN + "|capture";

    @Test public void defaultKeyRoundTrip() {
        for (String plain : new String[]{TOKEN, SAVED_LINE, "", "只有一行", "多行\n第二行\n", "中文与 emoji 😀 | & = % 字符"}) {
            String stored = TokenCrypto.encrypt(plain, DEFAULT_KEY);
            assertNotNull(stored);
            assertTrue("必须带 magic 前缀", stored.startsWith(TokenCrypto.MAGIC));
            assertTrue(TokenCrypto.isEncrypted(stored));
            assertEquals("默认密钥必须可逆", plain, TokenCrypto.decrypt(stored, DEFAULT_KEY));
        }
    }

    @Test public void wrongKeyCannotDecrypt() {
        String stored = TokenCrypto.encrypt(TOKEN, DEFAULT_KEY);
        assertNull("错误密钥必须解不出来", TokenCrypto.decrypt(stored, "654321"));
        assertNull(TokenCrypto.decrypt(stored, "1234567"));
        assertNull(TokenCrypto.decrypt(stored, ""));
        // 正确的密钥仍然可用，说明失败不会破坏数据
        assertEquals(TOKEN, TokenCrypto.decrypt(stored, DEFAULT_KEY));
    }

    @Test public void cipherTextDoesNotContainPlainText() {
        String stored = TokenCrypto.encrypt(SAVED_LINE, DEFAULT_KEY);
        assertFalse("密文里不能出现 token", stored.contains("TEST_ACCESS_0123456789ABCDEF"));
        assertFalse("密文里不能出现明文备注", stored.contains("备注"));
        assertFalse(stored.contains(TOKEN));
        assertFalse(TokenCrypto.isEncrypted(SAVED_LINE));
        assertNull("明文不能当密文解析", TokenCrypto.decrypt(SAVED_LINE, DEFAULT_KEY));
    }

    @Test public void samePlainTextProducesDifferentCipherText() {
        String first = TokenCrypto.encrypt(TOKEN, DEFAULT_KEY);
        String second = TokenCrypto.encrypt(TOKEN, DEFAULT_KEY);
        assertNotEquals("随机 salt/IV：同一明文每次密文必须不同", first, second);
        assertEquals(TOKEN, TokenCrypto.decrypt(first, DEFAULT_KEY));
        assertEquals(TOKEN, TokenCrypto.decrypt(second, DEFAULT_KEY));
    }

    @Test public void corruptedCipherTextIsRejected() {
        String stored = TokenCrypto.encrypt(TOKEN, DEFAULT_KEY);
        // 篡改最后一个字节
        char last = stored.charAt(stored.length() - 1);
        char swapped = last == 'a' ? 'b' : 'a';
        String broken = stored.substring(0, stored.length() - 1) + swapped;
        assertNull("被篡改的密文必须解不出来", TokenCrypto.decrypt(broken, DEFAULT_KEY));
        assertNull(TokenCrypto.decrypt(TokenCrypto.MAGIC + "zz", DEFAULT_KEY));
        assertNull(TokenCrypto.decrypt(TokenCrypto.MAGIC + "00112233", DEFAULT_KEY));
        assertNull(TokenCrypto.decrypt(null, DEFAULT_KEY));
        assertNull(TokenCrypto.decrypt(stored, null));
    }

    @Test public void customKeyRoundTrip() {
        String key = "  my-secret-key 中文  ";
        String stored = TokenCrypto.encrypt(TOKEN, key);
        assertEquals(TOKEN, TokenCrypto.decrypt(stored, key));
        assertNull(TokenCrypto.decrypt(stored, DEFAULT_KEY));
    }

    // ---- 密钥校验哈希（makeVerifier / verifyKey / constantTimeEquals）----

    @Test public void verifierMatchesOnlyCorrectKey() {
        String key = "my-secret";
        String verifier = TokenCrypto.makeVerifier(key);
        assertNotNull(verifier);
        assertTrue("校验串必须带 SHQV1 前缀", verifier.startsWith(TokenCrypto.VERIFIER_PREFIX));
        assertTrue("正确密钥必须校验通过", TokenCrypto.verifyKey(key, verifier));
        assertFalse("校验串不能包含密钥明文", verifier.contains(key));
        assertFalse("错误密钥必须校验失败", TokenCrypto.verifyKey("wrong-secret", verifier));
        assertFalse(TokenCrypto.verifyKey(key + "x", verifier));
        assertFalse(TokenCrypto.verifyKey("", verifier));
        assertFalse(TokenCrypto.verifyKey(null, verifier));
        assertFalse(TokenCrypto.verifyKey(key, null));
        assertFalse(TokenCrypto.verifyKey(key, ""));
        assertFalse(TokenCrypto.verifyKey(key, "garbage"));
        assertFalse(TokenCrypto.verifyKey(key, TokenCrypto.VERIFIER_PREFIX));
        assertFalse(TokenCrypto.verifyKey(key, TokenCrypto.VERIFIER_PREFIX + "zz"));
        assertFalse(TokenCrypto.verifyKey(key, verifier + ":extra"));
        // 正确的密钥仍然可用
        assertTrue(TokenCrypto.verifyKey(key, verifier));
    }

    @Test public void sameKeyProducesDifferentVerifiersButBothVerify() {
        String key = "my-secret";
        String first = TokenCrypto.makeVerifier(key);
        String second = TokenCrypto.makeVerifier(key);
        assertNotEquals("随机盐：同一密钥两次生成的校验串必须不同", first, second);
        assertTrue(TokenCrypto.verifyKey(key, first));
        assertTrue(TokenCrypto.verifyKey(key, second));
    }

    @Test public void tamperedVerifierHashIsRejected() {
        String key = "my-secret";
        String verifier = TokenCrypto.makeVerifier(key);
        int lastColon = verifier.lastIndexOf(':');
        assertTrue("校验串应包含哈希段", lastColon > 0 && lastColon < verifier.length() - 1);
        char last = verifier.charAt(verifier.length() - 1);
        char swapped = last == '0' ? '1' : '0';
        String tamperedLast = verifier.substring(0, verifier.length() - 1) + swapped;
        assertFalse("篡改哈希最后一位后必须校验失败", TokenCrypto.verifyKey(key, tamperedLast));
        char mid = verifier.charAt(lastColon + 1);
        char midSwapped = mid == 'a' ? 'b' : 'a';
        String tamperedMid = verifier.substring(0, lastColon + 1) + midSwapped + verifier.substring(lastColon + 2);
        assertFalse("篡改哈希中间一位后必须校验失败", TokenCrypto.verifyKey(key, tamperedMid));
        // 原串仍然有效，说明失败不是格式问题
        assertTrue(TokenCrypto.verifyKey(key, verifier));
    }

    @Test public void constantTimeEqualsHandlesAllCases() {
        byte[] a = new byte[]{1, 2, 3, 4};
        assertTrue(TokenCrypto.constantTimeEquals(a, new byte[]{1, 2, 3, 4}));
        assertTrue(TokenCrypto.constantTimeEquals(new byte[0], new byte[0]));
        assertFalse("不同长度必须为 false", TokenCrypto.constantTimeEquals(a, new byte[]{1, 2, 3}));
        assertFalse("不同内容必须为 false", TokenCrypto.constantTimeEquals(a, new byte[]{1, 2, 3, 5}));
        assertFalse(TokenCrypto.constantTimeEquals(a, null));
        assertFalse(TokenCrypto.constantTimeEquals(null, a));
        assertFalse(TokenCrypto.constantTimeEquals(null, null));
    }
}
