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
}