package com.tencent.tim;

/**
 * 安全相关常量字符串混淆（运行时还原，不改变实际存储格式）。
 * 仅增加静态分析/字符串搜索的难度，不替代真正的加密保护。
 */
final class Sec {

    private static final int[] K = {0x5A, 0x3C, 0x91, 0x27, 0xE4, 0x6B, 0x1D, 0xF8, 0x42, 0xAE, 0x73, 0xC5};
    private static final java.nio.charset.Charset UTF8 = java.nio.charset.Charset.forName("UTF-8");

    private Sec() {
    }

    /** 还原十六进制异或编码的字符串。 */
    static String s(String hex) {
        if (hex == null || hex.isEmpty()) return "";
        int n = hex.length() / 2;
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) {
            int v = Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
            out[i] = (byte) (v ^ K[i % K.length]);
        }
        return new String(out, UTF8);
    }
}
