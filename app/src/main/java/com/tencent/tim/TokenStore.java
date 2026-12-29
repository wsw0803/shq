package com.tencent.tim;

import android.os.Environment;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TokenStore {

    public static final String ROOT_NAME = "WEI";
    public static final String DATA_NAME = "";
    public static final String FILE_NAME = "数据.txt";
    /** 保存当前加密密钥的 SharedPreferences 名称。 */
    public static final String PREFS_NAME = "myPrefs";
    /** 旧版明文密钥字段：仅用于升级迁移，迁移后会从 SharedPreferences 删除。 */
    private static final String KEY_TOKEN_ENC_LEGACY = Sec.s("2e53fa428a34789621f118a023");
    private static final String KEY_TOKEN_ENC_NEXT_LEGACY = Sec.s("2e53fa428a34789621f118a02363ff429c1f");
    /** 密钥校验哈希（盐 + PBKDF2，不含密钥明文）。 */
    public static final String KEY_TOKEN_ENC_VERIFIER = Sec.s("2e53fa428a34789621f105a02855f74e8119");
    /** 被设备密钥包装后的加密密钥（不是明文）。 */
    public static final String KEY_TOKEN_ENC_WRAPPED = Sec.s("2e53fa428a34789621f104b73b4ce14280");
    /** 密钥轮换进行中的新密钥（中继）：校验哈希 + 包装密文。 */
    public static final String KEY_TOKEN_ENC_NEXT_VERIFIER = Sec.s("2e53fa428a34789621f11da02248ce518119749e2bcb01");
    public static final String KEY_TOKEN_ENC_NEXT_WRAPPED = Sec.s("2e53fa428a34789621f11da02248ce50960a6d8827ca");
    /** 旧版默认密钥：只用于把老数据还原为明文，不再作为默认密钥使用。 */
    private static final String LEGACY_DEFAULT_KEY = Sec.s("6b0ea213d15d");
    public static String lastError = "";
    public static android.content.Context appContext = null;
    private static final Object CRYPTO_LOCK = new Object();
    private static final java.nio.charset.Charset UTF8 = java.nio.charset.Charset.forName("UTF-8");
    /** 当前密钥的内存缓存；null 表示未设置密钥（Token 明文保存）。 */
    private static String cachedKey = null;
    private static boolean keyCacheLoaded = false;

    /**
     * 初始化：记录上下文，清理临时文件，迁移旧版明文密钥/默认密钥，收尾未完成的密钥轮换，
     * 并把遗留的明文 token 文件迁移成密文（仅在已设置密钥时）。
     * 迁移失败不会丢数据（原文件保留，错误记入 lastError）。
     */
    public static void init(android.content.Context c) {
        if (c != null) appContext = c.getApplicationContext();
        synchronized (CRYPTO_LOCK) {
            cleanupTempFiles();
            migrateKeyStorage();
            finishRotation();
            migrateLegacyFiles();
        }
    }

    private static String safeGet(android.content.SharedPreferences sp, String key, String def) {
        if (sp == null) return def;
        try {
            String v = sp.getString(key, def);
            return v == null ? def : v;
        } catch (Throwable t) {
            return def;
        }
    }

    private static boolean removePrefs(android.content.SharedPreferences sp, String... keys) {
        if (sp == null || keys == null) return false;
        try {
            android.content.SharedPreferences.Editor ed = sp.edit();
            for (int i = 0; i < keys.length; i++) if (keys[i] != null) ed.remove(keys[i]);
            return ed.commit();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String nextKey() {
        android.content.SharedPreferences sp = prefs();
        if (sp == null) return "";
        // 旧版轮换中断留下的明文中继密钥：先尝试包装迁移，迁移失败也仍可用它读取
        String legacyNext = safeGet(sp, KEY_TOKEN_ENC_NEXT_LEGACY, "").trim();
        if (!legacyNext.isEmpty()) {
            String migrated = safeGet(sp, KEY_TOKEN_ENC_NEXT_WRAPPED, "");
            if (migrated.isEmpty()) {
                try {
                    String w = TokenKeyVault.wrap(appContext, legacyNext);
                    String v = TokenCrypto.makeVerifier(legacyNext);
                    boolean saved = sp.edit().putString(KEY_TOKEN_ENC_NEXT_VERIFIER, v)
                            .putString(KEY_TOKEN_ENC_NEXT_WRAPPED, w).commit();
                    if (saved) removePrefs(sp, KEY_TOKEN_ENC_NEXT_LEGACY);
                } catch (Throwable ignored) {}
            }
            // 无论迁移是否成功，本次先用它解密，避免旧版中断轮换的文件不可读
            return legacyNext;
        }
        String verifier = safeGet(sp, KEY_TOKEN_ENC_NEXT_VERIFIER, "");
        String wrapped = safeGet(sp, KEY_TOKEN_ENC_NEXT_WRAPPED, "");
        if (verifier.isEmpty() || wrapped.isEmpty()) return "";
        String key = TokenKeyVault.unwrap(appContext, wrapped);
        if (key == null || !TokenCrypto.verifyKey(key, verifier)) return "";
        return key;
    }

    private static boolean hasNextKeyPrefs() {
        android.content.SharedPreferences sp = prefs();
        if (sp == null) return false;
        return !safeGet(sp, KEY_TOKEN_ENC_NEXT_VERIFIER, "").isEmpty()
                || !safeGet(sp, KEY_TOKEN_ENC_NEXT_WRAPPED, "").isEmpty()
                || !safeGet(sp, KEY_TOKEN_ENC_NEXT_LEGACY, "").isEmpty();
    }

    /** 尽量用当前密钥解密，失败再试轮换中的中继密钥；都不行返回 null。 */
    private static String decryptAny(String raw) {
        String cur = getEncryptionKey();
        if (cur != null) {
            String plain = TokenCrypto.decrypt(raw, cur);
            if (plain != null) return plain;
        }
        String next = nextKey();
        if (!next.isEmpty() && !next.equals(cur)) return TokenCrypto.decrypt(raw, next);
        return null;
    }

    /**
     * 升级迁移：
     * 1) 旧版把密钥明文写在 SharedPreferences（token_enc_key），改成「校验哈希 + 设备包装密文」并删除明文；
     * 2) 旧版未设置密钥时默认用 123456 加密文件，把这类文件还原为明文（取消默认密钥）；
     * 3) 旧版轮换中的中继密钥同样迁移。
     */
    private static void migrateKeyStorage() {
        android.content.SharedPreferences sp = prefs();
        if (sp == null) return;
        keyCacheLoaded = false;
        String legacy = safeGet(sp, KEY_TOKEN_ENC_LEGACY, "");
        String legacyNext = safeGet(sp, KEY_TOKEN_ENC_NEXT_LEGACY, "");
        String verifier = safeGet(sp, KEY_TOKEN_ENC_VERIFIER, "");
        String wrapped = safeGet(sp, KEY_TOKEN_ENC_WRAPPED, "");
        boolean hasKey = !verifier.isEmpty() && !wrapped.isEmpty();
        if (!hasKey) {
            String key = legacy.trim();
            if (!key.isEmpty()) {
                if (LEGACY_DEFAULT_KEY.equals(key)) {
                    decryptDefaultKeyFiles(key);
                    // 只清理当前密钥记录；中继密钥交给下面单独迁移，避免中断轮换的数据丢失
                    removePrefs(sp, KEY_TOKEN_ENC_LEGACY);
                } else {
                    if (storeKeyPair(sp, key, false)) {
                        removePrefs(sp, KEY_TOKEN_ENC_LEGACY);
                    } else {
                        lastError = "旧密钥迁移失败，已保留原记录";
                    }
                }
            } else {
                if (!legacy.isEmpty()) removePrefs(sp, KEY_TOKEN_ENC_LEGACY);
                decryptDefaultKeyFiles(LEGACY_DEFAULT_KEY);
            }
        } else if (!legacy.isEmpty()) {
            // 当前密钥已完成迁移，清掉遗留的明文当前密钥（中继密钥由下面单独迁移）
            removePrefs(sp, KEY_TOKEN_ENC_LEGACY);
        }

        String nextVerifier = safeGet(sp, KEY_TOKEN_ENC_NEXT_VERIFIER, "");
        String nextWrapped = safeGet(sp, KEY_TOKEN_ENC_NEXT_WRAPPED, "");
        String nk = legacyNext.trim();
        if (!nk.isEmpty() && (nextVerifier.isEmpty() || nextWrapped.isEmpty())) {
            if (!nk.isEmpty()) {
                try {
                    String w = TokenKeyVault.wrap(appContext, nk);
                    String v = TokenCrypto.makeVerifier(nk);
                    boolean saved = sp.edit().putString(KEY_TOKEN_ENC_NEXT_VERIFIER, v)
                            .putString(KEY_TOKEN_ENC_NEXT_WRAPPED, w)
                            .commit();
                    // 只有包装与哈希都成功写入后才删除旧明文字段
                    if (saved) removePrefs(sp, KEY_TOKEN_ENC_NEXT_LEGACY);
                } catch (Throwable t) {
                    lastError = "旧中继密钥迁移失败";
                }
            } else {
                removePrefs(sp, KEY_TOKEN_ENC_NEXT_LEGACY);
            }
        }
        keyCacheLoaded = false;
    }

    /** 把仍用旧版默认密钥（123456）加密的 token 文件还原为明文；解不开的文件保持原样并记录错误。 */
    private static void decryptDefaultKeyFiles(String key) {
        if (key == null || key.isEmpty()) return;
        java.util.List<File> files = new java.util.ArrayList<File>();
        collectTokenFiles(files);
        for (int i = 0; i < files.size(); i++) {
            File f = files.get(i);
            try {
                String raw = readRaw(f);
                if (raw == null || raw.isEmpty() || !TokenCrypto.isEncrypted(raw)) continue;
                String plain = TokenCrypto.decrypt(raw, key);
                if (plain == null) {
                    lastError = "发现无法用默认密钥还原的加密文件，已保留: " + f.getName();
                    continue;
                }
                if (!rewriteAtomic(f, plain)) {
                    lastError = "默认密钥文件还原失败，已保留原文件: " + f.getName();
                }
            } catch (Throwable t) {
                lastError = "默认密钥文件还原失败，已保留原文件: " + f.getName();
            }
        }
    }

    /** 把密钥以「校验哈希 + 设备包装密文」保存；next=true 时写入轮换中继字段。 */
    private static boolean storeKeyPair(android.content.SharedPreferences sp, String key, boolean next) {
        if (sp == null || appContext == null || key == null || key.isEmpty()) return false;
        try {
            String wrapped = TokenKeyVault.wrap(appContext, key);
            String verifier = TokenCrypto.makeVerifier(key);
            android.content.SharedPreferences.Editor ed = sp.edit();
            if (next) {
                ed.putString(KEY_TOKEN_ENC_NEXT_VERIFIER, verifier);
                ed.putString(KEY_TOKEN_ENC_NEXT_WRAPPED, wrapped);
            } else {
                ed.putString(KEY_TOKEN_ENC_VERIFIER, verifier);
                ed.putString(KEY_TOKEN_ENC_WRAPPED, wrapped);
            }
            return ed.commit();
        } catch (Throwable t) {
            lastError = "保存密钥失败: " + t;
            return false;
        }
    }

    /** 从 SharedPreferences 解出当前密钥，并用保存的哈希校验；未设置/校验失败返回 null。 */
    private static String loadKey() {
        android.content.SharedPreferences sp = prefs();
        if (sp == null || appContext == null) return null;
        String verifier = safeGet(sp, KEY_TOKEN_ENC_VERIFIER, "");
        String wrapped = safeGet(sp, KEY_TOKEN_ENC_WRAPPED, "");
        if (verifier.isEmpty() || wrapped.isEmpty()) return null;
        String key = TokenKeyVault.unwrap(appContext, wrapped);
        if (key == null || !TokenCrypto.verifyKey(key, verifier)) {
            lastError = "密钥校验失败，无法解开已保存的密钥";
            return null;
        }
        return key;
    }

    /**
     * 收尾上一次被中断的密钥轮换：把所有能解开的文件统一重新加密成中继密钥，
     * 全部成功才把中继密钥提升为当前密钥并清掉中继记录；否则保留中继密钥供读取回退。
     */
    private static void finishRotation() {
        String cur = getEncryptionKey();
        String next = nextKey();
        if (next.isEmpty()) {
            // 没有中继密钥，或中继密钥解不开：只有确实不存在中继记录时才清理
            if (hasNextKeyPrefs()) {
                lastError = "上次密钥轮换的中继密钥无法解开，已保留记录";
            } else {
                clearNextKey();
            }
            return;
        }
        if (next.equals(cur)) {
            clearNextKey();
            return;
        }
        java.util.List<File> files = new java.util.ArrayList<File>();
        collectTokenFiles(files);
        boolean allOk = true;
        for (int i = 0; i < files.size(); i++) {
            File f = files.get(i);
            try {
                String raw = readRaw(f);
                if (raw == null) { allOk = false; continue; }
                if (raw.isEmpty() || !TokenCrypto.isEncrypted(raw)) continue;
                if (TokenCrypto.decrypt(raw, next) != null) continue;
                if (cur != null && TokenCrypto.decrypt(raw, cur) != null) continue;
                allOk = false;
            } catch (Throwable t) {
                allOk = false;
            }
        }
        if (allOk) {
            for (int i = 0; i < files.size(); i++) {
                File f = files.get(i);
                try {
                    String raw = readRaw(f);
                    if (raw == null || raw.isEmpty() || !TokenCrypto.isEncrypted(raw)) continue;
                    if (TokenCrypto.decrypt(raw, next) != null) continue;
                    String plain = cur == null ? null : TokenCrypto.decrypt(raw, cur);
                    if (plain == null) { allOk = false; continue; }
                    if (!rewriteAtomic(f, TokenCrypto.encrypt(plain, next))) allOk = false;
                } catch (Throwable t) {
                    allOk = false;
                }
            }
        }
        if (allOk) {
            android.content.SharedPreferences sp = prefs();
            if (sp != null) {
                try {
                    String v = safeGet(sp, KEY_TOKEN_ENC_NEXT_VERIFIER, "");
                    String w = safeGet(sp, KEY_TOKEN_ENC_NEXT_WRAPPED, "");
                    boolean saved = sp.edit()
                            .putString(KEY_TOKEN_ENC_VERIFIER, v)
                            .putString(KEY_TOKEN_ENC_WRAPPED, w)
                            .remove(KEY_TOKEN_ENC_NEXT_VERIFIER)
                            .remove(KEY_TOKEN_ENC_NEXT_WRAPPED)
                            .remove(KEY_TOKEN_ENC_LEGACY)
                            .remove(KEY_TOKEN_ENC_NEXT_LEGACY)
                            .commit();
                    if (!saved) {
                        lastError = "上次密钥轮换已重加密文件，但保存新密钥失败";
                    }
                } catch (Throwable ignored) {}
                keyCacheLoaded = false;
            }
        } else {
            lastError = "上次密钥轮换未完成，已保留中继密钥以便继续读取: " + lastError;
        }
    }

    /** 清理上次写入/轮换中断留下的临时文件；若 .tmp 对应的正式文件已不存在，则用 .tmp 恢复它。 */
    private static void cleanupTempFiles() {
        try {
            File[] fs = rootDir().listFiles();
            if (fs == null) return;
            for (int i = 0; i < fs.length; i++) {
                File f = fs[i];
                if (!f.isFile()) continue;
                String fn = f.getName();
                if (fn == null) continue;
                if (fn.endsWith(".reenc") || fn.endsWith(".mig")) {
                    try { f.delete(); } catch (Throwable ignored) {}
                    continue;
                }
                if (fn.endsWith(".tmp")) {
                    File target = new File(f.getParentFile(), fn.substring(0, fn.length() - 4));
                    if (!target.exists()) {
                        try { f.renameTo(target); } catch (Throwable ignored) {}
                    } else {
                        try { f.delete(); } catch (Throwable ignored) {}
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    // ===== Token 加密密钥（应用内自定义，密钥不以明文保存）=====

    private static android.content.SharedPreferences prefs() {
        if (appContext == null) return null;
        try {
            return SecurePrefs.get(appContext);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 当前生效的加密密钥；未设置时返回 null（Token 以明文保存）。 */
    public static String getEncryptionKey() {
        synchronized (CRYPTO_LOCK) {
            if (keyCacheLoaded) return cachedKey;
            String k = loadKey();
            if (k != null || !hasEncryptionKey()) {
                // 未设置密钥，或成功解开：缓存结果
                cachedKey = k;
                keyCacheLoaded = true;
            } else {
                // 已配置但本次解包/校验失败：不缓存失败，下次重试
                cachedKey = null;
                keyCacheLoaded = false;
            }
            return k;
        }
    }

    /** 当前是否已设置 Token 加密密钥。 */
    public static boolean hasEncryptionKey() {
        android.content.SharedPreferences sp = prefs();
        if (sp == null) return false;
        return !safeGet(sp, KEY_TOKEN_ENC_VERIFIER, "").isEmpty()
                && !safeGet(sp, KEY_TOKEN_ENC_WRAPPED, "").isEmpty();
    }

    /** 磁盘上是否存在已加密的 Token 文件（用于新手机只拷贝了 .txt 时的密钥恢复）。 */
    public static boolean hasEncryptedTokenFiles() {
        try {
            java.util.List<File> files = new java.util.ArrayList<File>();
            collectTokenFiles(files);
            for (int i = 0; i < files.size(); i++) {
                String raw = readRaw(files.get(i));
                if (raw != null && raw.length() > 0 && TokenCrypto.isEncrypted(raw)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /**
     * 校验用户输入的密钥是否与保存的校验哈希匹配，并与设备包装的密钥做一致性检查。
     *
     * 只改 SharedPreferences 里的哈希是没用的：包装密钥能解开但和输入不一致时直接判失败；
     * 即使包装密钥也一起被伪造，后续设置/清除仍需用该密钥解开旧 Token 文件，解不开会中止，
     * 因此无法靠改 prefs 改掉密钥或读出旧 Token。
     */
    public static boolean verifyEncryptionKey(String candidate) {
        if (candidate == null) return false;
        String c = candidate.trim();
        if (c.isEmpty()) return false;
        android.content.SharedPreferences sp = prefs();
        if (sp == null) return false;
        String verifier = safeGet(sp, KEY_TOKEN_ENC_VERIFIER, "");
        if (verifier.isEmpty()) return false;
        if (!TokenCrypto.verifyKey(c, verifier)) return false;
        // 设备包装密钥能解开时，必须与输入的密钥一致；不一致说明哈希或包装密钥被改过
        String wrapped = safeGet(sp, KEY_TOKEN_ENC_WRAPPED, "");
        if (!wrapped.isEmpty()) {
            String stored = TokenKeyVault.unwrap(appContext, wrapped);
            if (stored != null && !stored.equals(c)) return false;
        }
        return true;
    }

    /**
     * 设置新的加密密钥：把 rootDir 下所有 .txt / .txt.bak 全部重新加密成新密钥的密文，全部成功后才保存新密钥（保存的是校验哈希与设备包装密文，不是明文）。
     *
     * 先完整读一遍并解密全部文件；任何一个无法解密（密钥不匹配）直接中止，
     * 不修改任何文件、不保存新密钥。写入阶段先全部写成临时文件，再逐个原子替换，
     * 中途失败会把已替换的文件回滚为原内容。
     *
     * @return 是否成功（失败原因见 {@link #lastError}）
     */
    public static boolean setEncryptionKey(String newKey) {
        return setEncryptionKey(newKey, null);
    }

    /**
     * 设置新密钥；currentKey 是用户已通过哈希校验的当前密钥，仅当设备包装密钥解不开时
     * （如 Keystore 失效/换机恢复）作为解密旧文件的回退，不会绕过校验。
     */
    public static boolean setEncryptionKey(String newKey, String currentKey) {
        if (newKey == null || newKey.trim().isEmpty()) {
            lastError = "新密钥不能为空";
            return false;
        }
        final String key = newKey.trim();
        synchronized (CRYPTO_LOCK) {
            lastError = "";
            String oldKey = getEncryptionKey();
            if (oldKey == null && currentKey != null) {
                String c = currentKey.trim();
                if (!c.isEmpty()) {
                    if (hasEncryptionKey()) {
                        // 已保存校验哈希：必须校验通过才允许用输入密钥解密
                        if (verifyEncryptionKey(c)) oldKey = c;
                    } else if (hasEncryptedTokenFiles()) {
                        // 只拷了 .txt 到新手机、没有密钥记录：直接用输入的密钥尝试解密
                        oldKey = c;
                    }
                }
            }
            if (oldKey != null && key.equals(oldKey)) {
                // 没有变化；确保密钥存储格式已迁移
                android.content.SharedPreferences sp0 = prefs();
                if (sp0 != null && !hasEncryptionKey()) storeKeyPair(sp0, key, false);
                return true;
            }
            java.util.List<File> files = new java.util.ArrayList<File>();
            collectTokenFiles(files);

            // 第一阶段：全部读取并解码（失败即中止，不写任何文件）
            java.util.List<byte[]> oldBytes = new java.util.ArrayList<byte[]>();
            java.util.List<String> newContents = new java.util.ArrayList<String>();
            for (int i = 0; i < files.size(); i++) {
                File f = files.get(i);
                String raw;
                try {
                    raw = readRaw(f);
                } catch (Exception e) {
                    lastError = "读取失败，已中止: " + f.getName() + " (" + e.getMessage() + ")";
                    return false;
                }
                if (raw == null) {
                    if (lastError.isEmpty()) lastError = "读取失败，已中止: " + f.getName();
                    return false;
                }
                String plain;
                if (raw.isEmpty()) {
                    plain = "";
                } else if (TokenCrypto.isEncrypted(raw)) {
                    plain = oldKey == null ? null : TokenCrypto.decrypt(raw, oldKey);
                    if (plain == null) {
                        // 若上一次轮换被中断，文件可能已是中继密钥的密文，回退试一次
                        String next = nextKey();
                        if (!next.isEmpty() && !next.equals(oldKey)) plain = TokenCrypto.decrypt(raw, next);
                    }
                    if (plain == null) {
                        lastError = "无法用当前密钥解密，已中止（未修改任何文件）: " + f.getName();
                        return false;
                    }
                } else {
                    // 遗留明文文件：直接按明文内容用新密钥加密（不会丢数据）
                    plain = raw;
                }
                String enc;
                try {
                    enc = TokenCrypto.encrypt(plain, key);
                } catch (Exception e) {
                    lastError = "加密失败，已中止: " + f.getName() + " (" + e.getMessage() + ")";
                    return false;
                }
                oldBytes.add(raw.getBytes(UTF8));
                newContents.add(enc);
            }

            // 第二阶段：全部写成临时文件
            java.util.List<File> tmps = new java.util.ArrayList<File>();
            for (int i = 0; i < files.size(); i++) {
                File tmp = new File(files.get(i).getAbsolutePath() + ".reenc");
                boolean ok = false;
                try {
                    writeText(tmp, newContents.get(i));
                    ok = true;
                } catch (Exception e) {
                    lastError = "写入临时文件失败，已中止: " + files.get(i).getName() + " (" + e.getMessage() + ")";
                }
                if (!ok) {
                    deleteQuietly(tmps);
                    return false;
                }
                tmps.add(tmp);
            }

            // 轮换前先登记中继密钥（新密钥的哈希 + 包装密文）：万一进程在替换途中被杀，读取时可回退到它
            android.content.SharedPreferences sp = prefs();
            if (sp == null) {
                deleteQuietly(tmps);
                lastError = "无法保存密钥状态（上下文未初始化）";
                return false;
            }
            if (!storeKeyPair(sp, key, true)) {
                deleteQuietly(tmps);
                lastError = "无法登记中继密钥，已中止";
                return false;
            }

            // 第三阶段：逐个原子替换；失败则回滚已替换的文件
            int replaced = 0;
            for (int i = 0; i < files.size(); i++) {
                File f = files.get(i);
                File tmp = tmps.get(i);
                boolean ok = false;
                try {
                    if (tmp.renameTo(f)) ok = true;
                } catch (Throwable ignored) {}
                if (!ok) {
                    lastError = "替换失败: " + f.getName();
                    for (int k = i; k < tmps.size(); k++) {
                        try { tmps.get(k).delete(); } catch (Throwable ignored) {}
                    }
                    boolean rolledBack = rollback(files, oldBytes, replaced);
                    if (rolledBack) clearNextKey();
                    return false;
                }
                replaced++;
            }

            // 全部替换成功后才保存新密钥（哈希 + 包装密文）
            if (!storeKeyPair(sp, key, false)) {
                lastError = "保存新密钥失败，已回滚文件";
                boolean rolledBack = rollback(files, oldBytes, files.size());
                if (rolledBack) clearNextKey();
                return false;
            }
            // 文件、备份都是新密钥的密文，收尾清掉中继记录与旧明文
            removePrefs(sp, KEY_TOKEN_ENC_NEXT_VERIFIER, KEY_TOKEN_ENC_NEXT_WRAPPED,
                    KEY_TOKEN_ENC_LEGACY, KEY_TOKEN_ENC_NEXT_LEGACY);
            keyCacheLoaded = true;
            cachedKey = key;
            return true;
        }
    }

    /**
     * 清除 Token 密钥：把所有已加密的 Token 与 .bak 解密为明文后，删除密钥记录。
     * 任何文件解密失败都会中止，不修改任何文件、不删除密钥。
     */
    public static boolean clearEncryptionKey() {
        return clearEncryptionKey(null);
    }

    /**
     * 清除密钥；currentKey 是用户已通过哈希校验的当前密钥，仅当设备包装密钥解不开时
     * 作为解密旧文件的回退。
     */
    public static boolean clearEncryptionKey(String currentKey) {
        synchronized (CRYPTO_LOCK) {
            lastError = "";
            String oldKey = getEncryptionKey();
            if (oldKey == null && currentKey != null && verifyEncryptionKey(currentKey)) {
                oldKey = currentKey.trim();
            }
            if (oldKey == null && !hasEncryptionKey() && !hasNextKeyPrefs()) {
                // 没有可用密钥时，必须先确认磁盘上没有遗留密文文件，再删除密钥记录
                java.util.List<File> check = new java.util.ArrayList<File>();
                collectTokenFiles(check);
                for (int i = 0; i < check.size(); i++) {
                    try {
                        String raw = readRaw(check.get(i));
                        if (raw != null && raw.length() > 0 && TokenCrypto.isEncrypted(raw)) {
                            lastError = "发现无法解密的密文文件，已保留密钥记录: " + check.get(i).getName();
                            return false;
                        }
                    } catch (Throwable t) {
                        lastError = "检查文件失败，已保留密钥记录: " + check.get(i).getName();
                        return false;
                    }
                }
                removePrefs(prefs(), KEY_TOKEN_ENC_VERIFIER, KEY_TOKEN_ENC_WRAPPED,
                        KEY_TOKEN_ENC_NEXT_VERIFIER, KEY_TOKEN_ENC_NEXT_WRAPPED,
                        KEY_TOKEN_ENC_LEGACY, KEY_TOKEN_ENC_NEXT_LEGACY);
                keyCacheLoaded = true;
                cachedKey = null;
                return true;
            }
            java.util.List<File> files = new java.util.ArrayList<File>();
            collectTokenFiles(files);
            java.util.List<byte[]> oldBytes = new java.util.ArrayList<byte[]>();
            java.util.List<String> newContents = new java.util.ArrayList<String>();
            for (int i = 0; i < files.size(); i++) {
                File f = files.get(i);
                String raw;
                try {
                    raw = readRaw(f);
                } catch (Exception e) {
                    lastError = "读取失败，已中止: " + f.getName();
                    return false;
                }
                if (raw == null) {
                    lastError = "读取失败，已中止: " + f.getName();
                    return false;
                }
                String plain;
                if (raw.isEmpty()) {
                    plain = "";
                } else if (TokenCrypto.isEncrypted(raw)) {
                    plain = oldKey == null ? null : TokenCrypto.decrypt(raw, oldKey);
                    if (plain == null) {
                        String next = nextKey();
                        if (!next.isEmpty() && !next.equals(oldKey)) plain = TokenCrypto.decrypt(raw, next);
                    }
                    if (plain == null && !hasEncryptionKey()) {
                        // 兼容旧版默认密钥 123456 加密的遗留文件
                        plain = TokenCrypto.decrypt(raw, LEGACY_DEFAULT_KEY);
                    }
                    if (plain == null) {
                        lastError = "无法解密，已中止（未修改任何文件）: " + f.getName();
                        return false;
                    }
                } else {
                    plain = raw;
                }
                oldBytes.add(raw.getBytes(UTF8));
                newContents.add(plain);
            }
            java.util.List<File> tmps = new java.util.ArrayList<File>();
            for (int i = 0; i < files.size(); i++) {
                File tmp = new File(files.get(i).getAbsolutePath() + ".reenc");
                boolean ok = false;
                try {
                    writeText(tmp, newContents.get(i));
                    ok = true;
                } catch (Exception e) {
                    lastError = "写入临时文件失败，已中止: " + files.get(i).getName() + " (" + e.getMessage() + ")";
                }
                if (!ok) {
                    deleteQuietly(tmps);
                    return false;
                }
                tmps.add(tmp);
            }
            int replaced = 0;
            for (int i = 0; i < files.size(); i++) {
                File f = files.get(i);
                File tmp = tmps.get(i);
                boolean ok = false;
                try { if (tmp.renameTo(f)) ok = true; } catch (Throwable ignored) {}
                if (!ok) {
                    lastError = "替换失败: " + f.getName();
                    for (int k = i; k < tmps.size(); k++) {
                        try { tmps.get(k).delete(); } catch (Throwable ignored) {}
                    }
                    boolean rolledBack = rollback(files, oldBytes, replaced);
                    if (!rolledBack) lastError = lastError + "（回滚未完全成功，请勿继续操作）";
                    return false;
                }
                replaced++;
            }
            boolean removed = removePrefs(prefs(), KEY_TOKEN_ENC_VERIFIER, KEY_TOKEN_ENC_WRAPPED,
                    KEY_TOKEN_ENC_NEXT_VERIFIER, KEY_TOKEN_ENC_NEXT_WRAPPED,
                    KEY_TOKEN_ENC_LEGACY, KEY_TOKEN_ENC_NEXT_LEGACY);
            if (!removed) {
                // 文件已解密，但密钥记录未删掉：下次启动会被重新加密，明确报错让用户重试
                lastError = "文件已解密，但删除密钥记录失败，请重试";
                keyCacheLoaded = false;
                return false;
            }
            keyCacheLoaded = true;
            cachedKey = null;
            return true;
        }
    }

    /** 把前 count 个文件恢复为旧字节；全部成功返回 true。 */
    private static boolean rollback(java.util.List<File> files, java.util.List<byte[]> oldBytes, int count) {
        boolean ok = true;
        for (int i = 0; i < count && i < files.size(); i++) {
            try {
                // 回滚同样走「写临时文件 + rename」，避免回滚途中进程被杀留下半写文件
                if (!rewriteAtomic(files.get(i), new String(oldBytes.get(i), UTF8))) ok = false;
            } catch (Throwable t) {
                ok = false;
            }
        }
        return ok;
    }

    private static void deleteQuietly(java.util.List<File> files) {
        for (int i = 0; i < files.size(); i++) {
            try { files.get(i).delete(); } catch (Throwable ignored) {}
        }
    }

    private static void clearNextKey() {
        android.content.SharedPreferences sp = prefs();
        if (sp == null) return;
        removePrefs(sp, KEY_TOKEN_ENC_NEXT_VERIFIER, KEY_TOKEN_ENC_NEXT_WRAPPED, KEY_TOKEN_ENC_NEXT_LEGACY);
    }

    /**
     * 收集应用内需要随密钥加密的 token 文件：rootDir 下 .txt 与 .txt.bak。
     * 注意：Download/WEI/数据.txt 是用户导出/分享用的明文汇总文件，不参与密钥轮换加密。
     */
    private static void collectTokenFiles(java.util.List<File> out) {
        try {
            File[] fs = rootDir().listFiles();
            if (fs != null) {
                java.util.Arrays.sort(fs, new java.util.Comparator<File>() {
                    public int compare(File a, File b) {
                        return a.getName().compareTo(b.getName());
                    }
                });
                for (int i = 0; i < fs.length; i++) {
                    File f = fs[i];
                    if (!f.isFile()) continue;
                    String fn = f.getName();
                    if (fn == null) continue;
                    String low = fn.toLowerCase();
                    if (low.endsWith(".txt") || low.endsWith(".txt.bak")) out.add(f);
                }
            }
        } catch (Throwable ignored) {}
    }

    /** 把仍为明文的旧 token 文件迁移为当前密钥的密文（只处理能成功读写的文件，失败保留原文件）。 */
    private static void migrateLegacyFiles() {
        synchronized (CRYPTO_LOCK) {
            // 未设置密钥时 Token 按明文保存，不做迁移
            if (!hasEncryptionKey() || getEncryptionKey() == null) return;
            java.util.List<File> files = new java.util.ArrayList<File>();
            collectTokenFiles(files);
            for (int i = 0; i < files.size(); i++) {
                File f = files.get(i);
                try {
                    String raw = readRaw(f);
                    if (raw == null || raw.isEmpty() || TokenCrypto.isEncrypted(raw)) continue;
                    encryptLegacyInPlace(f, raw);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 调用方保证只读不覆盖：迁移只在本文件内容仍与读取时相同时才替换。 */
    private static void encryptLegacyInPlace(File f, String raw) {
        try {
            String key = getEncryptionKey();
            if (key == null) return;
            String enc = TokenCrypto.encrypt(raw, key);
            synchronized (CRYPTO_LOCK) {
                // 再次确认文件未被其他线程改写，避免用旧内容覆盖新内容
                String now = readRaw(f);
                if (now == null || !now.equals(raw)) return;
                if (!rewriteAtomic(f, enc)) {
                    lastError = "明文迁移失败，已保留原文件: " + f.getName();
                }
            }
        } catch (Throwable t) {
            lastError = "明文迁移失败，已保留原文件: " + f.getName() + " (" + t.getMessage() + ")";
        }
    }

    public static File rootDir() {
        File dir = new File(appContext.getFilesDir(), ROOT_NAME);
        try { if (!dir.exists()) dir.mkdirs(); } catch (Throwable ignored) {}
        return dir;
    }

    public static File downloadDir() {
        File d = new File(Environment.getExternalStorageDirectory(), "Download");
        try { if (!d.exists()) d.mkdirs(); } catch (Throwable ignored) {}
        return d;
    }

    public static File gameDir(String game) {
        return rootDir();
    }

    public static File gameFile(String game) {
        return new File(rootDir(), game + ".txt");
    }

    public static String appidOfGame(String game) {
        for (String[] g : cloudGames()) { if (g[0].equals(game)) return g[1]; }
        return "";
    }

    public static String gameOfAppid(String appid) {
        if (appid == null) return null;
        for (String[] g : cloudGames()) { if (g[1].equals(appid)) return g[0]; }
        return null;
    }

    public static String appidOfUrl(String url) {
        if (url == null) return null;
        Matcher m = Pattern.compile("(?<![A-Za-z0-9])client_id[^\\p{L}\\p{N}]*([0-9]+)(?![\\p{L}\\p{N}])").matcher(url);
        if (m.find()) return m.group(1);
        m = Pattern.compile("pt_3rd_aid=([0-9]+)").matcher(url);
        if (m.find()) return m.group(1);
        return null;
    }

    public static String gameOfUrl(String url) {
        String g = gameOfAppid(appidOfUrl(url)); if (g == null && url != null) { for (String[] cg : cloudGames()) { if (url.indexOf(cg[1]) >= 0) return cg[0]; } }
        return g == null ? "" : g;
    }

    // ===== 登录 URL / AppID 校验（修复「无法获取appid、一直加载」）=====

    /** 标准 QQ 手游登录地址模板，两个 %s 都是游戏 AppID（pt_3rd_aid / client_id）。 */
    public static final String PTLOGIN_TEMPLATE = "https://xui.ptlogin2.qq.com/cgi-bin/xlogin?pt_enable_pwd=1&appid=716027609&pt_3rd_aid=%s&daid=381&pt_skey_valid=0&style=35&force_qr=1&autorefresh=1&s_url=http://connect.qq.com&refer_cgi=m_authorize&ucheck=1&fall_to_wv=1&status_os=0&redirect_uri=auth://tauth.qq.com/&client_id=%s&pf=openmobile_web&response_type=token&scope=all&sdkp=a&sdkv=3.5.14&sign=0&status_machine=0&switch=1&time=0&loginfrom=add&h5sig=0&loginty=6";

    /** AppID 必须是 1~12 位纯数字。空值/占位符都会让 QQ 登录页报「无法获取appid」。 */
    public static boolean isNumericAppid(String a) {
        if (a == null) return false;
        String s = a.trim();
        if (s.isEmpty() || s.length() > 12) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    /** 用合法 AppID 拼一条标准登录地址；AppID 非法时返回空串，绝不返回半成品 URL。 */
    public static String loginUrlFor(String appid) {
        if (!isNumericAppid(appid)) return "";
        String a = appid.trim();
        try {
            return String.format(PTLOGIN_TEMPLATE, a, a);
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 修正登录地址：只认 AppID，其余参数一律按标准模板重建。
     *
     * 这样无论历史保存下来的是哪一版地址（缺 pt_3rd_aid、缺 force_qr、参数顺序不同），
     * 交给 QQ 登录页的永远是「扫码版」地址。实测：URL 里少了 force_qr=1 或 pt_3rd_aid，
     * QQ 会把登录页渲染成「账号/密码」面板，二维码根本不出现。
     * 修不出合法 AppID 时返回空串，绝不返回半成品。
     */
    public static String sanitizeLoginUrl(String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.isEmpty() || !u.startsWith("http")) return "";
        String appid = appidOfUrl(u);
        if (!isNumericAppid(appid)) return "";
        return loginUrlFor(appid);
    }

    /**
     * 解析当前可用的登录地址。
     *
     * 顺序是「游戏名 → 保存的 URL → 缓存第一个」，之所以把游戏名放到最前面：
     * 以前优先用保存的 URL，用户换成 B 游戏后如果这份 URL 还是 A 的（老版本残留、
     * 或者云端下发的条目挂了别人的 client_id），登录页加载的其实是 A，
     * 抓回来的 token 却按 B 的名字存进 B 的文件——就是「切换游戏后抓号混乱」。
     * 现在只要知道游戏名对应的 AppID，就以它为准，保存的 URL 仅在 AppID 一致时才复用
     * （复用是为了保留历史参数），对不上就按模板重建。
     */
    public static String resolveLoginUrl(String savedUrl, String gameName) {
        String a = appidOfGame(gameName == null ? "" : gameName);
        String u = sanitizeLoginUrl(savedUrl);
        if (isNumericAppid(a)) {
            if (!u.isEmpty() && a.equals(appidOfUrl(u))) return u;
            return loginUrlFor(a);
        }
        if (!u.isEmpty()) return u;
        for (String[] g : cloudGames()) {
            if (g != null && g.length > 1 && isNumericAppid(g[1])) return loginUrlFor(g[1]);
        }
        return "";
    }

    public static class Entry {
        public String time = "";
        public String game = "";
        public String raw = "";
        public String mode = "";
        public String accessToken = "";
        public String openid = "";
        public String payToken = "";
        public String expiresIn = "";
        public String appid = ""; public String note = ""; public String line = "";

        public String shortToken() {
            if (accessToken.length() <= 12) return accessToken;
            return accessToken.substring(0, 5) + "..." + accessToken.substring(accessToken.length() - 5);
        }
    }

    private static String grab(String s, String regex) {
        if (s == null) return "";
        Matcher m = Pattern.compile(regex).matcher(s);
        return m.find() ? m.group(1) : "";
    }

    private static boolean strong(String t) { if (t == null) return false; String s = t.trim(); if (s.length() < 12) return false; if (s.indexOf("access_token=") >= 0) return true; if (s.indexOf("auth://") >= 0) return true; if (s.indexOf("http") >= 0) return true; if (s.indexOf("token=") >= 0) return true; if (s.indexOf("=") >= 0 && s.length() >= 24) return true; return false; } private static boolean meta(String t) { if (t == null) return false; String s = t.trim(); if (s.length() == 0 || s.length() > 200) return false; for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); if (c == (char)61 || c == (char)38 || c == (char)47 || c == (char)63 || c == (char)58 || c == (char)37 || c == (char)43 || c == (char)35 || c == (char)124) return false; } return true; } private static boolean tok(String t) { if (t == null) return false; String s = t.trim(); if (s.length() >= 16) return true; for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); if (c == (char)61 || c == (char)38 || c == (char)47 || c == (char)63 || c == (char)58 || c == (char)37) return true; } return false; } private static String[] splitLineInner(String line) { String e0 = new String(); String[] r = new String[]{ e0, e0, e0, e0, e0 }; if (line == null) return r; String s = line.trim(); if (s.length() == 0) return r; s = s.replace("%7C", "\u0001"); int p1 = s.indexOf((char)124); if (p1 < 0) { r[0] = s; r[2] = s; return r; } int p2 = s.indexOf((char)124, p1 + 1); if (p2 < 0) { r[0] = s.substring(0, p1).trim(); r[2] = s.substring(p1 + 1).trim(); return r; } r[0] = s.substring(0, p1).trim(); r[1] = s.substring(p1 + 1, p2).trim(); String body = s.substring(p2 + 1); int lastSep = body.lastIndexOf((char)124); if (lastSep > 0) { String maybeNote = body.substring(lastSep + 1).trim(); String maybeToken = body.substring(0, lastSep).trim(); if (tok(maybeToken) && maybeNote.length() > 0 && maybeNote.length() <= 200 && maybeNote.indexOf("access_token=") < 0 && !maybeNote.equals("capture") && !maybeNote.equals("login") && !maybeNote.equals("hang_up") && !maybeNote.startsWith("cap") && !maybeNote.startsWith("hang")) { r[2] = maybeToken; r[4] = maybeNote; return r; } } r[2] = body.trim().replace("\u0001", "|"); return r; }
    private static String[] splitLine(String line) {
        String[] r = splitLineInner(line);
        for (int i = 0; i < r.length; i++) if (r[i] != null) r[i] = r[i].replace(String.valueOf((char) 1), "|");
        if (r[3] != null && r[3].length() == 0 && r[2] != null) {
            boolean _sp4 = false;
            String[] _mk = new String[]{"capture", "login", "hang_up"}; 
            for (String _m : _mk) {
                if (r[2].endsWith("|" + _m)) { r[2] = r[2].substring(0, r[2].length() - _m.length() - 1).trim(); r[3] = _m; _sp4 = true; break; }
            }
        }
        return r;
    }

    /**
     * 把备注压成一行。
     *
     * 备注可能来自 WebView 抓到的任意文本（含换行、竖线）。
     * 存档格式是「备注|时间|appid|token|模式」，备注里一旦混进换行或竖线，
     * 整行会被拆成两条、甚至后面几条 token 一起错位。
     * 导出、导入、新增三处原来各自处理得不一致，这里统一收口。
     */
    static String cleanNote(String note) {
        if (note == null) return "";
        String s = note.replace("\r", " ").replace("\n", " ").replace("\t", " ").replace("|", "/").replace("%7C", "/");
        s = s.trim();
        while (s.contains("  ")) s = s.replace("  ", " ");
        return s;
    }

    public static String joinLine(String note, String time, String game, String rawSafe, String mode) { StringBuilder sb = new StringBuilder();
 String _rs = rawSafe;
 for (int _g = 0; _g < 6; _g++) {
  if (_rs.endsWith("%7Ccapture")) _rs = _rs.substring(0, _rs.length() - 10);
  else if (_rs.endsWith("|capture")) _rs = _rs.substring(0, _rs.length() - 8);
  else if (_rs.endsWith("%7Clogin")) _rs = _rs.substring(0, _rs.length() - 8);
  else if (_rs.endsWith("|login")) _rs = _rs.substring(0, _rs.length() - 6);
  else if (_rs.endsWith("%7Chang_up")) _rs = _rs.substring(0, _rs.length() - 10);
  else if (_rs.endsWith("|hang_up")) _rs = _rs.substring(0, _rs.length() - 8);
  else break;
 }
 rawSafe = _rs; { String _n = cleanNote(note); if (_n.length() > 0) sb.append(_n).append(" "); } sb.append(time).append((char) 124).append(game).append((char) 124).append(rawSafe).append((char) 124).append(mode); return sb.toString(); }

    /**
     * 生成可复制、可再次导入的存档行（与写入文件的格式一致，备注不会丢失）。
     * 复制账号时使用它，粘贴回导入/手动添加即可还原备注。
     */
    public static String copyableLine(Entry e) {
        if (e == null) return "";
        String note = cleanNote(e.note);
        String time = e.time == null ? "" : e.time;
        String appid = appidCol(e.appid, e.game, e.raw);
        String raw = e.raw == null ? "" : e.raw.replace("|", "%7C");
        String mode = e.mode == null ? "" : e.mode;
        return joinLine(note, time, appid, raw, mode);
    }

                                private static java.util.Set<String> knownGameCache = null;
    private static long knownGameCacheAt = 0;

    private static java.util.Set<String> knownGames() {
        long now = System.currentTimeMillis();
        if (knownGameCache != null && now - knownGameCacheAt < 60000L) return knownGameCache;
        java.util.Set<String> set = new java.util.HashSet<String>();
        try { java.util.List<String> a = importGames(); for (int i = 0; i < a.size(); i++) { String g = a.get(i); if (g != null && g.length() > 0) set.add(g.trim()); } } catch (Throwable t) {}
        try { java.util.List<String> b = allGames(); for (int i = 0; i < b.size(); i++) { String g = b.get(i); if (g != null && g.length() > 0) set.add(g.trim()); } } catch (Throwable t) {}
        knownGameCache = set;
        knownGameCacheAt = now;
        return set;
    }

    private static boolean isKnownGame(String p) {
        if (p == null) return false;
        String t = p.trim();
        if (t.length() == 0 || t.length() > 40) return false;
        return knownGames().contains(t);
    }

    private static boolean hasCJK(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= (char) 0x4E00 && c <= (char) 0x9FA5) return true;
        }
        return false;
    }

    private static boolean isDigitOrHex(char c) {
        return (c >= (char) 48 && c <= (char) 57) || (c >= (char) 97 && c <= (char) 102) || (c >= (char) 65 && c <= (char) 70);
    }

    private static int tokenCandidate(String p) {
        if (p == null) return -1;
        String t = p.trim();
        if (t.length() < 6) return -1;
        if (isModeWord(t)) return -1;
        if (isDateSeg(t)) return -1;
        if (hasCJK(t)) return -1;
        if (isExplicitToken(t)) return 100;
        boolean allNum = true;
        boolean clean = true;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c < (char) 48 || c > (char) 57) allNum = false;
            boolean ok = (c >= (char) 48 && c <= (char) 57) || (c >= (char) 97 && c <= (char) 122) || (c >= (char) 65 && c <= (char) 90) || c == (char) 95 || c == (char) 45 || c == (char) 46 || c == (char) 61 || c == (char) 38 || c == (char) 58 || c == (char) 47 || c == (char) 63 || c == (char) 37;
            if (!ok) clean = false;
        }
        if (allNum) return -1;
        if (t.indexOf((char) 32) >= 0) return -1;
        int sc = 0;
        if (t.indexOf((char) 61) >= 0) sc += 3;
        if (t.indexOf((char) 38) >= 0) sc += 3;
        if (t.length() >= 16) sc += 2;
        if (t.length() >= 28) sc += 2;
        if (clean) sc += 1;
        return sc;
    }

    /** 将分享接口的 JSON msg / 游戏说明转换成可直接登录的参数串。 */
    private static String normalizeTokenInput(String text) {
        String s = text.trim();
        int date = firstDateIndex(s);
        int pipe = s.indexOf('|');
        boolean savedLine = date >= 0 && pipe > date;
        boolean wrapped = s.startsWith("{") && !savedLine;
        if (wrapped) {
            try {
                Object msg = new org.json.JSONObject(s).opt("msg");
                if (!(msg instanceof String)) return "";
                s = ((String) msg).trim();
            } catch (org.json.JSONException ex) {
                return "";
            }
        }
        if (s.startsWith("auth://") || s.startsWith("http://") || s.startsWith("https://")) return s;
        Matcher token = Pattern.compile("(?<![A-Za-z0-9_])(?:[A-Za-z_][A-Za-z0-9_]*=[^&\\s,，]+&)*access_token=").matcher(s);
        if (!token.find()) return wrapped ? "" : s;
        int start = token.start();
        String prefix = s.substring(0, start);
        // 原有链接和带时间/备注的存档行保持原样；只去掉分享接口的说明前缀。
        if (start > 0 && (wrapped || (firstDateIndex(prefix) < 0
                && prefix.indexOf("://") < 0 && appidOfUrl(prefix) != null))) {
            String appid = appidOfUrl(s);
            s = s.substring(start).trim();
            if (appid != null && appidOfUrl(s) == null) {
                s += (s.endsWith("&") ? "" : "&") + "client_id=" + appid;
            }
        }
        return s;
    }

    public static Entry parseAnyInput(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.length() == 0) return null;
        return parseLine(s, "");
    }

    private static boolean isDateSeg(String p) {
        if (p == null) return false;
        String t = p.trim();
        if (t.length() < 10) return false;
        if (!isDigitAt(t, 0) || !isDigitAt(t, 1) || !isDigitAt(t, 2) || !isDigitAt(t, 3)) return false;
        if (t.charAt(4) != (char) 45) return false;
        if (!isDigitAt(t, 5) || !isDigitAt(t, 6)) return false;
        if (t.charAt(7) != (char) 45) return false;
        if (!isDigitAt(t, 8) || !isDigitAt(t, 9)) return false;
        return true;
    }

    public static Entry parseLine(String line, String game) {
        if (line == null) return null;
        // 先切成单行再解析：备注里混进换行时，整行会被拆散导致后面几条 token 错位。
        // 正常存档行不含换行，这里对正常数据没有任何影响。
        String s = line;
        if (s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            s = s.replace("\r", " ").replace("\n", " ");
        }
        s = normalizeTokenInput(s);
        if (s.length() == 0) return null;
        Entry e = new Entry();
        java.util.List<String> parts = splitByPipe(s);
        String date = "";
        String appid = "";
        String gameName = "";
        String mode = "";
        int tokIdx = -1;
        int tokScore = -1;
        java.util.List<String> notes = new java.util.ArrayList<String>();
        java.util.Set<String> noteSeen = new java.util.HashSet<String>();
        for (int i = 0; i < parts.size(); i++) {
            String p0 = parts.get(i).trim();
            if (p0.length() == 0) { parts.set(i, ""); continue; }
            int di0 = firstDateIndex(p0);
            if (di0 < 0) continue;
            if (di0 > 0) {
                String nt0 = p0.substring(0, di0).trim();
                if (nt0.length() > 0 && noteSeen.add(nt0)) notes.add(nt0);
            }
            int de0 = di0 + dateTokenEnd(p0.substring(di0));
            if (de0 > p0.length()) de0 = p0.length();
            if (date.length() == 0) date = p0.substring(di0, de0).trim();
            if (date.length() > 10 && date.charAt(10) != (char) 32) date = date.substring(0, 10) + (char) 32 + date.substring(10);
            String rest0 = stripLead(p0.substring(de0));
            int tpe = timePrefixEnd(rest0);
            if (tpe > 0 && date.indexOf((char) 32) < 0) {
                date = date + (char) 32 + rest0.substring(0, tpe);
                rest0 = rest0.substring(tpe);
            }
            parts.set(i, rest0);
        }
        for (int i = 0; i < parts.size(); i++) {
            String raw = parts.get(i);
            String p = raw.trim();
            if (p.length() == 0) continue;
            if (isDateSeg(p)) { if (date.length() == 0) date = p; continue; }
            int sc = tokenCandidate(p);
            if (sc > tokScore) { tokScore = sc; tokIdx = i; }
        }
        for (int i = 0; i < parts.size(); i++) {
            String raw = parts.get(i);
            String p = raw.trim();
            if (p.length() == 0) continue;
            if (isDateSeg(p)) continue;
            if (i == tokIdx) continue;
            if (isModeWord(p)) { if (mode.length() == 0) mode = p; continue; }
            if (p.length() >= 5 && p.length() <= 12) {
                boolean digits = true;
                for (int k = 0; k < p.length(); k++) if (!isDigitAt(p, k)) { digits = false; break; }
                if (digits) { if (appid.length() == 0) appid = p; continue; }
            }
            if (gameName.length() == 0 && isKnownGame(p)) { gameName = p; continue; }
            if (!p.matches("[0-9][0-9]?:[0-9][0-9](:[0-9][0-9])?") && noteSeen.add(p)) notes.add(p);
        }
        if (gameName.length() == 0 && game != null && game.length() > 0) gameName = game;
        String tokRaw = "";
        if (tokIdx >= 0 && tokIdx < parts.size()) {
            tokRaw = parts.get(tokIdx).trim().replace("%7C", "|");
        }
        if (tokRaw.length() == 0) {
            // 整行兜底：换行已经压平过了，这里再兜一层，保证存下去的 raw 一定是单行
            tokRaw = s.replace("%7C", "|").replace('\r', ' ').replace('\n', ' ').trim();
        }
        e.raw = tokRaw;
        e.accessToken = extractToken(tokRaw);
        if (e.accessToken.length() == 0 && tokRaw.length() > 0 && tokRaw.indexOf((char) 61) < 0 && tokenCandidate(tokRaw) >= 0) e.accessToken = tokRaw;
        if (appid.length() == 0) {
            String a = appidOfUrl(tokRaw);
            if (a != null) appid = a;
            else if (tokRaw.length() >= 5 && tokRaw.length() <= 12) {
                boolean digits = true;
                for (int k = 0; k < tokRaw.length(); k++) if (!isDigitAt(tokRaw, k)) { digits = false; break; }
                if (digits) appid = tokRaw;
            }
        }
        if (appid.length() == 0 && gameName.length() > 0) appid = appidOfGame(gameName);
        if (appid.length() == 0) {
            String a = appidOfUrl(s);
            if (a != null) appid = a;
        }
        if (gameName.length() == 0 && appid.length() > 0) {
            String nm = gameOfAppid(appid);
            if (nm != null && nm.length() > 0) gameName = nm;
        }
        if (gameName.length() == 0 && game != null && game.length() > 0) gameName = game;
        e.time = date;
        e.appid = appid;
        e.game = gameName;
        e.mode = mode;
        StringBuilder nb = new StringBuilder();
        for (int i = 0; i < notes.size(); i++) {
            if (nb.length() > 0) nb.append((char) 32);
            nb.append(notes.get(i));
        }
        e.note = stripDateFromNote(nb.toString().replace((char) 10, (char) 32).replace((char) 13, (char) 32).replace((char) 124, (char) 47));
        if (e.mode.length() == 0) {
            int mk = e.raw.lastIndexOf((char) 124);
            if (mk > 0) {
                String mt = e.raw.substring(mk + 1).trim();
                if (isModeWord(mt)) { e.mode = mt; e.raw = e.raw.substring(0, mk); }
            }
        }
        e.openid = grab(e.raw, "openid=([^&\\s]+)");
        e.payToken = grab(e.raw, "pay_token=([^&\\s]+)");
        e.expiresIn = grab(e.raw, "expires_in=([^&\\s]+)");
        return e;
    }

private static boolean isExplicitToken(String p) {
        if (p == null) return false;
        String lp = p.toLowerCase();
        return p.indexOf("access_token=") >= 0 || lp.startsWith("auth://") || lp.startsWith("http://") || lp.startsWith("https://");
    }

    private static boolean isModeWord(String p) {
        return p != null && (p.equals("capture") || p.equals("login") || p.equals("hang_up"));
    }

    private static int tokenScore(String p) {
        if (p == null) return -1;
        String t = p.trim();
        if (t.length() < 6) return -1;
        if (t.matches("\\d+")) return -1;
        if (t.matches("\\d{4}-\\d{2}-\\d{2}.*")) return -1;
        if (isModeWord(t)) return -1;
        int score = 0;
        if (t.indexOf("access_token=") >= 0 || t.startsWith("auth://") || t.startsWith("http://") || t.startsWith("https://")) score += 10;
        if (t.indexOf((char) 61) >= 0) score += 3;
        if (t.indexOf((char) 38) >= 0) score += 3;
        if (t.length() >= 16) score += 2;
        if (t.length() >= 32) score += 2;
        return score;
    }

    private static String extractToken(String raw) {
        if (raw == null) return "";
        String t = grab(raw, "access_token=([^&\\s]+)");
        if (t.length() > 0) return t;
        t = grab(raw, "token=([^&\\s]+)");
        if (t.length() > 0) return t;
        return "";
    }

    private static boolean looksLikeToken(String p) {
        if (p == null) return false;
        String t = p.trim();
        if (t.length() < 6) return false;
        if (t.matches("\\d+")) return false;
        if (t.matches("\\d{4}-\\d{2}-\\d{2}.*")) return false;
        if (t.equals("capture") || t.equals("login") || t.equals("hang_up")) return false;
        return true;
    }

    private static boolean isDigitAt(String s, int i) {
        return i >= 0 && i < s.length() && s.charAt(i) >= (char) 48 && s.charAt(i) <= (char) 57;
    }

    private static int timePrefixEnd(String s) {
        if (s == null || s.length() < 4) return 0;
        int i = 0;
        while (i < s.length() && i < 2 && isDigitAt(s, i)) i++;
        if (i < 1 || i >= s.length() || s.charAt(i) != (char) 58) return 0;
        int j = i + 1;
        int d = 0;
        while (j < s.length() && d < 2 && isDigitAt(s, j)) { j++; d++; }
        if (d < 1) return 0;
        if (j + 2 < s.length() && s.charAt(j) == (char) 58 && isDigitAt(s, j + 1) && isDigitAt(s, j + 2)) j = j + 3;
        return j;
    }
    private static int firstDateIndex(String s) {
        for (int i = 0; i + 9 < s.length(); i++) {
            if (isDigitAt(s, i) && isDigitAt(s, i + 1) && isDigitAt(s, i + 2) && isDigitAt(s, i + 3)
                    && s.charAt(i + 4) == (char) 45
                    && isDigitAt(s, i + 5) && isDigitAt(s, i + 6)
                    && s.charAt(i + 7) == (char) 45
                    && isDigitAt(s, i + 8) && isDigitAt(s, i + 9)) return i;
        }
        return -1;
    }

    private static int dateTokenEnd(String s) {
        if (s.length() < 10) return s.length();
        int n = 10;
        if (n + 2 < s.length() && (s.charAt(n) == (char) 32 || s.charAt(n) == (char) 84)
                && isDigitAt(s, n + 1) && isDigitAt(s, n + 2)) n = n + 3;
        else if (isDigitAt(s, n) && isDigitAt(s, n + 1)) n = n + 2;
        else return n;
        for (int k = 0; k < 2; k++) {
            if (n + 2 < s.length() && s.charAt(n) == (char) 58
                    && isDigitAt(s, n + 1) && isDigitAt(s, n + 2)) n = n + 3;
            else break;
        }
        return n;
    }

    private static String stripLead(String s) {
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == (char) 32 || c == (char) 124) i++; else break;
        }
        return s.substring(i);
    }

    private static java.util.List<String> splitByPipe(String s) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == (char) 124) { out.add(s.substring(start, i)); start = i + 1; }
        }
        out.add(s.substring(start));
        return out;
    }

        public static List<Entry> loadGame(String game) {
        List<Entry> list = new ArrayList<>();
        File f = gameFile(game);
        if (!f.exists()) return list;
        java.util.List<String> lines = readLines(f);
        if (lines == null) return list; // 密钥不匹配/读取失败：文件保持原样，lastError 已设置
        for (int i = 0; i < lines.size(); i++) {
            String _rawLine = lines.get(i);
            Entry e = parseLine(_rawLine, game);
            if (e != null) e.line = _rawLine;
            if (e != null && !e.accessToken.isEmpty()) list.add(e);
        }
        return list;
    }

    public static java.util.List<String[]> cloudGames() {
        java.util.List<String[]> out = new java.util.ArrayList<String[]>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        try {
            android.content.SharedPreferences sp = SecurePrefs.get(appContext);
            String synced = sp.getString("synced_data", "");
            for (String line : synced.split(";")) {
                int k = line.indexOf("|");
                if (k <= 0) continue;
                String name = line.substring(0, k).trim();
                String appid = line.substring(k + 1).trim();
                if (name.isEmpty() || appid.isEmpty()) continue;
                { boolean _n = true; for (int _i = 0; _i < appid.length(); _i++) if (!Character.isDigit(appid.charAt(_i))) { _n = false; break; } if (!_n) continue; } if (seen.add(appid)) out.add(new String[]{name, appid});
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static java.util.List<String> cloudOnlyGames() {
        java.util.List<String> names = new java.util.ArrayList<String>();
        try {
            android.content.SharedPreferences sp = SecurePrefs.get(appContext);
            String synced = sp.getString("synced_data", "");
            for (String line : synced.split(";")) {
                int k = line.indexOf("|");
                if (k <= 0) continue;
                String name = line.substring(0, k).trim();
                String appid = line.substring(k + 1).trim();
                if (name.isEmpty() || appid.isEmpty()) continue;
                if (!names.contains(name)) names.add(name);
            }
        } catch (Throwable ignored) {}
        
        return names;
    }
    public static String gameOfAppidLocal(String appid) {
        if (appid == null || appid.isEmpty()) return "";
        String g = gameOfAppid(appid);
        if (g != null && !g.isEmpty()) return g;
        try {
            File[] fs = rootDir().listFiles();
            if (fs == null) return "";
            for (File f : fs) {
                String fn = f.getName();
                if (fn == null || !fn.toLowerCase().endsWith(".txt")) continue;
                java.util.List<String> lines = readLines(f);
                if (lines == null) continue;
                boolean hit = false;
                for (int i = 0; i < lines.size(); i++) {
                    if (lines.get(i).indexOf(appid) >= 0) { hit = true; break; }
                }
                if (hit) return fn.substring(0, fn.length() - 4);
            }
        } catch (Throwable ignored) {}
        return "";
    }

    public static String resolveGame(String game, String url) {
        String aid = appidOfUrl(url);
        if (game != null && !game.isEmpty() && !"未知游戏".equals(game) && !"其他".equals(game)) return game;
        String byAid = gameOfAppidLocal(aid);
        if (!byAid.isEmpty()) return byAid;
        String byUrl = gameOfUrl(url);
        if (byUrl != null && !byUrl.isEmpty()) return byUrl;
        if (aid != null && !aid.isEmpty()) { String _nm = gameOfAppid(aid); if (_nm != null && !_nm.isEmpty()) return _nm; }
        return game == null || game.isEmpty() ? "其他" : game;
    }

    public static java.util.List<String> importGames() { java.util.List<String> names = new java.util.ArrayList<String>(); try { android.content.SharedPreferences sp = SecurePrefs.get(appContext); String synced = sp.getString("synced_data", ""); for (String line : synced.split(";")) { int k = line.indexOf("|"); if (k <= 0) continue; String name = line.substring(0, k).trim(); if (name.isEmpty()) continue; if (!names.contains(name)) names.add(name); } } catch (Throwable ignored) {} if (names.isEmpty()) { names = allGames(); if (names.isEmpty()) names.add("其他"); } return names; }
    private static volatile long _cAt=0;
    private static volatile java.util.List<String> _c=null;
    public static synchronized void invalidateGamesCache(){_cAt=0;_c=null;}
    public static java.util.List<String> allGames() {
        long n=System.currentTimeMillis();
        java.util.List<String> c=_c; if(c!=null&&n-_cAt<30000) return c;
        java.util.List<String> r=new java.util.ArrayList<String>();
        try{android.content.SharedPreferences sp=SecurePrefs.get(appContext);
        for(String ln:sp.getString("synced_data","").split(";")){int k=ln.indexOf((char)124);if(k<=0)continue;
        String nm=ln.substring(0,k).trim();if(nm.length()>0&&!r.contains(nm))r.add(nm);}}catch(Throwable t){}
        for(String g:scanLocal()) if(!r.contains(g)) r.add(g);
        _c=r;_cAt=n;return r;
    }

    public static java.util.List<String> scanLocal() {
        java.util.List<String> o=new java.util.ArrayList<String>();
        try{File[] fs=rootDir().listFiles();if(fs!=null)for(File f:fs){String fn=f.getName();
        if(fn==null||!fn.toLowerCase().endsWith(".txt"))continue;
        String nm=fn.substring(0,fn.length()-4).trim();
        if(nm.length()>0&&!o.contains(nm))o.add(nm);}}catch(Throwable t){}
        return o;
    }

    public static java.util.List<String> listGameFolders() { return scanLocal(); }

    public static String nextGameWithAccounts(String current) {
        if (current != null && !current.isEmpty() && !loadGame(current).isEmpty()) return current;
        java.util.List<String> all = listGameFolders();
        int idx = all.indexOf(current);
        if (idx < 0) idx = 0;
        for (int i = 1; i <= all.size(); i++) {
            String g = all.get((idx + i) % all.size());
            if (!loadGame(g).isEmpty()) return g;
        }
        return "";
    }

    public static String gameOfPackage(String t) {
        if (t == null) return "";
        String s = t.toLowerCase();
        if (s.contains("pubg")) return "和平";
        if (s.contains("sgame")) return "王者";
        if (s.contains("dfm") || s.contains("deltaforce")) return "三角洲";
        if (s.contains("codev") || s.contains("valorant")) return "无畏契约";
        return "";
    }

    public static String detectGameByRoot() {
        try {
            Process p = Runtime.getRuntime().exec("su");
            java.io.DataOutputStream os = new java.io.DataOutputStream(p.getOutputStream());
            os.writeBytes("dumpsys activity recents\n");
            os.writeBytes("exit\n");
            os.flush();
            os.close();
            java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()));
            String ln;
            while ((ln = br.readLine()) != null) { String g = gameOfPackage(ln); if (!g.isEmpty()) { br.close(); p.waitFor(); return g; } }
            br.close();
            p.waitFor();
            return "";
        } catch (Exception e) {
            return "";
        }
    }

    // root 提权追加写入口已移除：token 文件必须整体加密后走 writeLinesAtomic 写入，
    // 不能再以明文追加的方式写入（见 docs 说明 / 需求）。

    public static List<Entry> loadAll() {
        List<Entry> all = new ArrayList<>();
        for (String g : listGameFolders()) all.addAll(loadGame(g));
        return all;
    }

    public static String sanitizeGame(String g) { if (g == null) return "其他"; String s = g.trim(); if (s.isEmpty() || "未知游戏".equals(s)) return "其他"; StringBuilder sb = new StringBuilder(); for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); if (c == (char)47 || c == (char)92 || c == (char)58 || c == (char)42 || c == (char)63 || c == (char)34 || c == (char)60 || c == (char)62 || c == (char)124 || c < 32) sb.append((char)95); else sb.append(c); } String r = sb.toString().trim(); if (r.isEmpty() || r.equals(".") || r.equals("..")) return "其他"; return r; }

    public static int addEntry(String game, String line) {
        game = sanitizeGame(game);
        if (line == null) return -1;
        File f = gameFile(game);
        String token = grab(line, "access_token=([^&\\s]+)");
        if (token.isEmpty()) { Entry _pe = parseLine(line, ""); if (_pe != null) token = _pe.accessToken; }
        java.util.List<String> out = new java.util.ArrayList<String>();
        if (f.exists()) {
            java.util.List<String> old = readLines(f);
            if (old == null) {
                lastError = "读取旧记录失败，已中止写入以免覆盖: " + lastError;
                return -1;
            }
            out.addAll(old);
        }
        for (int i = 0; i < out.size(); i++) {
            String ln = out.get(i);
            boolean dup = token.isEmpty() ? ln.trim().equals(line.trim()) : lineHasToken(ln, token);
            if (dup) return 0;
        }
        out.add(line);
        if (!writeLinesAtomic(f, out)) return -1;
        invalidateGamesCache();
        return 1;
    }


    private static String stripDateFromNote(String note) {
        if (note == null) return "";
        String s = note;
        for (int g = 0; g < 6; g++) {
            int di = firstDateIndex(s);
            if (di < 0) break;
            int de = di + dateTokenEnd(s.substring(di));
            if (de > s.length()) de = s.length();
            String a = s.substring(0, di).trim();
            String b = s.substring(de).trim();
            s = (a + " " + b).trim();
        }
        return s;
    }

    public static boolean isValidTokenStr(String tk) {
        if (tk == null) return false;
        String t = tk.trim();
        if (t.length() < 8) return false;
        if (isDateSeg(t)) return false;
        if (hasCJK(t)) return false;
        return true;
    }

    public static int cleanEmptyFiles() {
        int n = 0;
        try {
            File dir = rootDir();
            File[] fs = dir.listFiles();
            if (fs != null) {
                for (int i = 0; i < fs.length; i++) {
                    File f = fs[i];
                    String fn = f.getName();
                    if (fn == null || !fn.toLowerCase().endsWith(".txt")) continue;
                    boolean hasTok = false;
                    java.util.List<String> lines = readLines(f);
                    if (lines == null) continue; // 密钥不匹配：不能判定为空，更不能删除
                    for (int k = 0; k < lines.size(); k++) {
                        String ln = lines.get(k);
                        if (ln == null || ln.trim().length() == 0) continue;
                        Entry pe = parseLine(ln, "");
                        String tk = (pe == null) ? "" : pe.accessToken;
                        if (isValidTokenStr(tk)) { hasTok = true; break; }
                    }
                    if (!hasTok) {
                        try { if (f.delete()) n++; } catch (Throwable t3) {}
                        try { new File(f.getAbsolutePath() + ".bak").delete(); } catch (Throwable t4) {}
                    }
                }
            }
            File[] bs = dir.listFiles();
            if (bs != null) {
                for (int i = 0; i < bs.length; i++) {
                    File b = bs[i];
                    String bn = b.getName();
                    if (bn == null || !bn.toLowerCase().endsWith(".txt.bak")) continue;
                    String base = bn.substring(0, bn.length() - 4);
                    File origin = new File(dir, base);
                    if (!origin.exists()) {
                        // 主文件丢失但 .bak 还在：优先恢复，绝不直接删除唯一副本
                        try {
                            if (b.renameTo(origin)) n++;
                        } catch (Throwable t5) {}
                    }
                }
            }
        } catch (Throwable t) {}
        return n;
    }

    public static int[] saveBatch(java.util.List<String[]> pairs) {
        int[] r = new int[]{0, 0, 0};
        if (pairs == null) return r;
        for (String[] pr : pairs) {
            if (pr == null || pr.length < 2) continue;
            int x = addEntry(pr[0], pr[1]);
            if (x == 1) r[0]++; else if (x == 0) r[1]++; else r[2]++;
        }
        cleanEmptyFiles();
        return r;
    }

    public static boolean saveGameEntry(String game, String line) {
        return addEntry(game, line) >= 0;
    }

    static String appidCol(String appid, String game, String raw) { if (appid != null && appid.length() > 0) { boolean _d = true; for (int _i = 0; _i < appid.length(); _i++) if (!Character.isDigit(appid.charAt(_i))) { _d = false; break; } if (_d) return appid; } String a = appidOfUrl(raw); if (a != null && a.length() > 0) return a; a = appidOfGame(game); return a == null ? "" : a; }
    static String withAppid(String u, String g) { if (u == null) return u; if (u.contains("appid=") || u.contains("client_id=")) return u; String a = appidOfGame(g);
        if (a == null || a.isEmpty()) { try { String su = SecurePrefs.get(appContext).getString("selected_game_url", ""); java.util.regex.Matcher m = java.util.regex.Pattern.compile("client_id=([0-9]+)").matcher(su == null ? "" : su); if (m.find()) a = m.group(1); } catch (Exception ex) {} } if (a == null || a.isEmpty()) return u; return u + (u.contains("?") ? "&" : "?") + "appid=" + a; }

    public static String rebuildUrl(Entry e) {
        if (e.raw != null && e.raw.contains("access_token=")) return withAppid(e.raw, e.game);
        StringBuilder sb = new StringBuilder("auth://tauth.qq.com/?#");
        sb.append("access_token=").append(e.accessToken);
        if (!e.expiresIn.isEmpty()) sb.append("&expires_in=").append(e.expiresIn);
        sb.append("&openid=").append(e.openid);
        sb.append("&pay_token=").append(e.payToken);
        return withAppid(sb.toString(), e.game);
    }

    public static boolean deleteEntry(String game, String token) {
        File f = gameFile(game);
        if (!f.exists()) return false;
        java.util.List<String> keep = new java.util.ArrayList<String>();
        java.util.List<String> old = readLines(f);
        if (old == null) {
            lastError = "read fail: " + lastError;
            return false;
        }
        for (int i = 0; i < old.size(); i++) {
            String ln = old.get(i);
            if (lineHasToken(ln, token)) continue;
            keep.add(ln);
        }
        if (!writeLinesAtomic(f, keep)) { lastError = "delete fail"; return false; }
        return true;
    }

    public static boolean deleteEntryByLine(String game, String line) {
        if (line == null) return false;
        File f = gameFile(game);
        if (!f.exists()) return false;
        java.util.List<String> keep = new java.util.ArrayList<String>();
        boolean removed = false;
        java.util.List<String> old = readLines(f);
        if (old == null) {
            lastError = "read fail: " + lastError;
            return false;
        }
        for (int i = 0; i < old.size(); i++) {
            String ln = old.get(i);
            if (!removed && ln.equals(line)) { removed = true; continue; }
            keep.add(ln);
        }
        if (!removed) return false;
        if (!writeLinesAtomic(f, keep)) { lastError = "delete fail"; return false; }
        invalidateGamesCache();
        return true;
    }

    public static java.util.List<String> sortedGames() {
        java.util.List<String> list = new java.util.ArrayList<String>(listGameFolders());
        java.util.Collections.sort(list, new java.util.Comparator<String>() {
            public int compare(String a, String b) {
                int la = a == null ? 0 : a.length();
                int lb = b == null ? 0 : b.length();
                if (la != lb) return la - lb;
                return (a == null ? "" : a).compareTo(b == null ? "" : b);
            }
        });
        return list;
    }

    public static boolean updateNote(String game, String token, String note) {
        File f = gameFile(game);
        if (!f.exists()) return false;
        java.util.List<String> lines = new java.util.ArrayList<String>();
        boolean found = false;
        java.util.List<String> old = readLines(f);
        if (old == null) { lastError = "read fail: " + lastError; return false; }
        for (int i = 0; i < old.size(); i++) {
            String line = old.get(i);
            if (!found && lineHasToken(line, token)) {
                String nt = note == null ? "" : note.trim();
                Entry _pe = parseLine(line, "");
                if (_pe == null) { lines.add(line); continue; }
                lines.add(joinLine(nt, _pe.time, appidCol(_pe.appid, _pe.game, _pe.raw), _pe.raw.replace("|", "%7C"), _pe.mode));
                found = true;
            } else {
                lines.add(line);
            }
        }
        if (!found) return false;
        if (!writeLinesAtomic(f, lines)) return false;
        return true;
    }

    public static void copy(String label, String text, android.content.Context c) {
        if (c == null) return;
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) c.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm == null) return;
            final android.content.ClipData clip = android.content.ClipData.newPlainText(label, text);
            try {
                // Android 13+ 标记为敏感内容：系统剪贴板预览不显示明文
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    android.os.PersistableBundle extras = new android.os.PersistableBundle();
                    extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                    clip.getDescription().setExtras(extras);
                }
            } catch (Throwable ignored) {}
            cm.setPrimaryClip(clip);
            android.widget.Toast.makeText(c, "已复制" + label, android.widget.Toast.LENGTH_SHORT).show();
            // 60 秒后自动清掉本次复制到剪贴板的内容，降低被其他 App 读取的窗口
            final String copied = text;
            final android.content.ClipboardManager cmRef = cm;
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (cmRef.hasPrimaryClip() && cmRef.getPrimaryClip() != null
                                && cmRef.getPrimaryClip().getItemCount() > 0) {
                            CharSequence cur = cmRef.getPrimaryClip().getItemAt(0).coerceToText(c);
                            if (cur != null && copied.contentEquals(cur)) {
                                if (android.os.Build.VERSION.SDK_INT >= 28) {
                                    cmRef.clearPrimaryClip();
                                } else {
                                    cmRef.setPrimaryClip(android.content.ClipData.newPlainText("", ""));
                                }
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            }, 60000L);
        } catch (Exception ignored) {}
    }
    public static int exportAll() {
        int n = 0;
        File dstDir = new File(downloadDir(), ROOT_NAME);
        try { if (!dstDir.exists()) dstDir.mkdirs(); } catch (Throwable ignored) {}
        File outFile = new File(dstDir, FILE_NAME);
        java.util.Set<String> seen = new java.util.HashSet<String>();
        StringBuilder sb = new StringBuilder();
        try {
            for (String g : allGames()) {
                File f = gameFile(g);
                if (!f.exists()) continue;
                java.util.List<String> lines = readLines(f);
                if (lines == null) {
                    lastError = "密钥不匹配，无法导出: " + f.getName();
                    return 0;
                }
                for (int i = 0; i < lines.size(); i++) {
                    String ln = lines.get(i).trim();
                    if (ln.isEmpty()) continue;
                    Entry e = parseLine(ln, g);
                    if (e == null || e.accessToken.isEmpty()) continue;
                    if (!seen.add(e.accessToken)) continue;
                    String rawSafe = e.raw.replace("|", "%7C");
                    sb.append(joinLine(cleanNote(e.note), e.time, appidCol(e.appid, e.game, e.raw), rawSafe, e.mode));
                    sb.append((char) 10);
                    n++;
                }
            }
            // 导出文件固定为明文，便于用户查看、分享和导入；
            // 应用内 WEI/*.txt 与 .bak 仍按当前密钥加密保存，不受影响。
            String data = sb.toString();
            File tmp = new File(outFile.getAbsolutePath() + ".tmp");
            writeText(tmp, data);
            if (!tmp.renameTo(outFile)) {
                tmp.delete();
                lastError = "导出写入失败: rename";
                return 0;
            }
        } catch (Exception ex) { lastError = String.valueOf(ex); return 0; }
        return n;
    }
    public static class ImportResult {
        public int added = 0;
        public int skipped = 0;
        public int existing = 0;
        /** 文件已加密且当前密钥无法解开：需要调用方弹出密钥输入框后重试。 */
        public boolean needKey = false;
        public java.util.List<String[]> resolved = new java.util.ArrayList<String[]>();
        public java.util.List<String> unknownLines = new java.util.ArrayList<>();
    }

    public static ImportResult importFromUri(android.content.Context ctx, android.net.Uri uri) {
        return importFromUri(ctx, uri, null);
    }

    /**
     * 导入文件；providedKey 非空时用于解密“已加密但当前密钥解不开”的文件（例如换机后导入）。
     * 解密失败会把 needKey 置为 true，由界面提示用户输入密钥后重试。
     */
    public static ImportResult importFromUri(android.content.Context ctx, android.net.Uri uri, String providedKey) {
        ImportResult res = new ImportResult();
        java.io.InputStream is = null;
        try {
            is = ctx.getContentResolver().openInputStream(uri);
            if (is == null) { lastError = "无法读取文件"; return res; }
            String content = readStream(is);
            // 兼容加密文件与旧的明文文件
            if (TokenCrypto.isEncrypted(content)) {
                String plain = decryptAny(content);
                String pk = providedKey == null ? "" : providedKey.trim();
                if (plain == null && !pk.isEmpty()) {
                    plain = TokenCrypto.decrypt(content, pk);
                }
                if (plain == null && !hasEncryptionKey()) {
                    // 兼容旧版默认密钥 123456 导出的文件（仅用于读取导入，不恢复为默认写入密钥）
                    plain = TokenCrypto.decrypt(content, LEGACY_DEFAULT_KEY);
                }
                if (plain == null) {
                    res.needKey = true;
                    lastError = "文件已加密，需要输入正确的密钥";
                    return res;
                }
                content = plain;
            }
            java.io.BufferedReader br = new java.io.BufferedReader(new java.io.StringReader(content));
            String line;
            java.util.Set<String> seen = new java.util.HashSet<String>();
            java.util.List<String> unknown = new java.util.ArrayList<String>();
            String now = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA).format(new java.util.Date());
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                Entry pe = parseAnyInput(line);
                if (pe == null || pe.accessToken.isEmpty()) { res.skipped++; continue; }
                if (!seen.add(pe.accessToken)) { res.skipped++; continue; }
                String game = "";
                if (pe.game != null && !pe.game.isEmpty() && !pe.game.matches("[0-9]+")) game = pe.game.trim();
                if (game.isEmpty()) { String byUrl = gameOfUrl(line); if (byUrl != null && !byUrl.isEmpty() && !byUrl.matches("[0-9]+")) game = byUrl; }
                if (game.isEmpty() && pe.appid != null && !pe.appid.isEmpty()) { String byAid = gameOfAppid(pe.appid); if (byAid != null && !byAid.isEmpty()) game = byAid; }
                if (game.isEmpty()) { unknown.add(line); continue; }
                String appid = appidCol(pe.appid, game, pe.raw);
                String t = (pe.time == null || pe.time.isEmpty()) ? now : pe.time;
                String keep = joinLine(cleanNote(pe.note), t, appid, pe.raw.replace("|", "%7C"), pe.mode);
                res.resolved.add(new String[]{game, keep});
            }
            br.close();
            res.unknownLines.addAll(unknown);
            res.added = res.resolved.size();
        } catch (Exception e) {
            lastError = "导入失败: " + e;
        } finally {
            try { if (is != null) is.close(); } catch (Throwable ignored) {}
        }
        return res;
    }


    private static String tokenOf(String line) {
        if (line == null) return "";
        Entry e = parseLine(line, "");
        return e == null || e.accessToken == null ? "" : e.accessToken;
    }
    private static int mergeFile(File src, File dst) {
        int added = 0;
        try {
            java.util.Set<String> existing = new java.util.HashSet<String>();
            java.util.List<String> out = new java.util.ArrayList<String>();
            if (dst.exists()) {
                java.util.List<String> dl = readLines(dst);
                if (dl == null) { lastError = "导入失败: 当前密钥无法解密 " + dst.getName(); return 0; }
                for (int i = 0; i < dl.size(); i++) {
                    String ln = dl.get(i);
                    out.add(ln);
                    String t = tokenOf(ln);
                    if (!t.isEmpty()) existing.add(t);
                }
            }
            // src 可以是加密文件也可以是遗留明文文件，readLines 两种都能读
            java.util.List<String> sl = readLines(src);
            if (sl == null) { lastError = "导入失败: 无法读取 " + src.getName(); return 0; }
            for (int i = 0; i < sl.size(); i++) {
                String ln = sl.get(i);
                if (ln.trim().isEmpty()) continue;
                String t = tokenOf(ln);
                if (!t.isEmpty() && existing.contains(t)) continue;
                out.add(ln);
                if (!t.isEmpty()) existing.add(t);
                added++;
            }
            // 整体加密写入（writeLinesAtomic 会先保证旧 .bak 也是密文）
            if (!writeLinesAtomic(dst, out)) {
                lastError = "导入失败: " + (lastError.isEmpty() ? "写入失败" : lastError);
                added = 0;
            }
        } catch (Exception e) {
            lastError = "导入失败: " + e.getMessage();
            added = 0;
        }
        return added;
    }

    /**
     * 文件复制（加密语义）：把 src（明文或密文）读取解密后再整体加密写入 dst。
     * 原实现是明文追加，已移除，不再提供明文写入口。
     */
    private static void copyFile(File src, File dst) throws Exception {
        java.util.List<String> srcLines = readLines(src);
        if (srcLines == null) throw new java.io.IOException("无法读取源文件: " + src.getName());
        java.util.List<String> out = new java.util.ArrayList<String>();
        if (dst.exists()) {
            java.util.List<String> dstLines = readLines(dst);
            if (dstLines == null) throw new java.io.IOException("无法读取目标文件: " + dst.getName());
            out.addAll(dstLines);
        }
        out.addAll(srcLines);
        if (!writeLinesAtomic(dst, out)) {
            throw new java.io.IOException(lastError.isEmpty() ? "写入失败" : lastError);
        }
    }

    // ===== 加解密读写助手（所有 token 文件读写都必须经过这里）=====

    /** 读文件原始文本；文件不存在或为空返回 ""，发生 IO 异常返回 null。 */
    private static String readRaw(File f) {
        if (f == null || !f.exists()) return "";
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream(f);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), UTF8);
        } catch (Exception e) {
            lastError = "读取失败: " + e;
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
        }
    }

    /** 读取整个输入流为文本。 */
    private static String readStream(java.io.InputStream is) throws java.io.IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
        return new String(bo.toByteArray(), UTF8);
    }

    /** 把文本写入指定文件并尽量刷盘；失败抛 IOException。 */
    private static void writeText(File f, String text) throws java.io.IOException {
        java.io.FileOutputStream out = new java.io.FileOutputStream(f, false);
        try {
            out.write(text.getBytes(UTF8));
            out.flush();
            try { out.getFD().sync(); } catch (java.io.IOException ignored) {}
        } finally {
            try { out.close(); } catch (Throwable ignored) {}
        }
    }

    /** 原子地整体替换文件内容（写临时文件后 rename）。失败时保留原文件。 */
    private static boolean rewriteAtomic(File f, String text) {
        java.io.File tmp = new java.io.File(f.getAbsolutePath() + ".mig");
        try {
            writeText(tmp, text);
            if (text.length() > 0 && tmp.length() == 0) { tmp.delete(); return false; }
            if (!tmp.renameTo(f)) { tmp.delete(); return false; }
            return true;
        } catch (Throwable t) {
            lastError = "写入失败: " + t;
            tmp.delete();
            return false;
        }
    }

    /**
     * 读取解密后的明文；null 表示读取/解密失败（调用方不得覆盖原文件）。
     * 遇到旧的明文文件会顺手迁移成当前密钥的密文（失败只记 lastError，保留原文件、不丢数据）。
     */
    private static String readPlain(File f) {
        String raw = readRaw(f);
        if (raw == null) return null;
        if (raw.length() == 0) return "";
        if (TokenCrypto.isEncrypted(raw)) {
            String plain = decryptAny(raw);
            if (plain == null) {
                lastError = hasEncryptionKey()
                        ? ("密钥不匹配，无法解密: " + f.getName())
                        : ("Token 文件已加密，但未设置密钥: " + f.getName());
                return null;
            }
            return plain;
        }
        // 只有已设置密钥时才把明文迁移成密文；未设置密钥时保持明文
        if (hasEncryptionKey()) encryptLegacyInPlace(f, raw);
        return raw;
    }

    /** 读取解密后的行列表；null 表示读取/解密失败（调用方必须放弃写回）。 */
    private static java.util.List<String> readLines(File f) {
        String plain = readPlain(f);
        if (plain == null) return null;
        java.util.List<String> out = new java.util.ArrayList<String>();
        int start = 0;
        for (int i = 0; i < plain.length(); i++) {
            if (plain.charAt(i) == '\n') {
                String ln = plain.substring(start, i);
                if (ln.endsWith("\r")) ln = ln.substring(0, ln.length() - 1);
                out.add(ln);
                start = i + 1;
            }
        }
        if (start < plain.length()) {
            String ln = plain.substring(start);
            if (ln.endsWith("\r")) ln = ln.substring(0, ln.length() - 1);
            out.add(ln);
        }
        return out;
    }

    /**
     * 原子写入 token 文件：已设置密钥时整个文件先用当前密钥加密再落盘（.tmp 也是密文）；
     * 未设置密钥时按明文保存。
     *
     * 旧文件在 rename 为 .bak 前保证与当前保存方式一致：原本就是密文则直接挪作 .bak；
     * 若是遗留明文且已设置密钥，则先把旧内容加密后写入 .bak，再替换。任何一步失败都保留/恢复原文件。
     */
    private static boolean writeLinesAtomic(File f, java.util.List<String> lines) {
        // 与密钥轮换/清除互斥，避免用旧密钥密文覆盖新密钥写入的文件
        synchronized (CRYPTO_LOCK) {
            File tmp = new File(f.getAbsolutePath() + ".tmp");
            File bak = new File(f.getAbsolutePath() + ".bak");
            try {
                StringBuilder sb = new StringBuilder();
                if (lines != null) {
                    for (int i = 0; i < lines.size(); i++) {
                        String ln = lines.get(i);
                        if (ln == null) ln = "";
                        sb.append(ln).append((char) 10);
                    }
                }
                String plain = sb.toString();
                String key = getEncryptionKey();
                if (key == null && hasEncryptionKey()) {
                    // 已设置密钥但密钥解不开：绝不能回退成明文写入
                    lastError = "write fail: 密钥校验失败，无法写入: " + f.getName();
                    return false;
                }
                // 先读取并校验旧文件，再决定写入方式；拒绝写入时不触碰旧 .bak
                String oldRaw = "";
                if (f.exists()) {
                    oldRaw = readRaw(f);
                    if (oldRaw == null) { lastError = "write fail: 读取旧文件失败: " + f.getName(); return false; }
                    if (oldRaw.length() > 0 && TokenCrypto.isEncrypted(oldRaw) && key == null) {
                        lastError = "write fail: 文件已加密但未设置密钥，拒绝写入: " + f.getName();
                        return false;
                    }
                }
                boolean encrypted = key != null;
                String data = encrypted ? TokenCrypto.encrypt(plain, key) : plain;
                writeText(tmp, data);
                if (!plain.isEmpty() && tmp.length() == 0) { tmp.delete(); return false; }

                // 旧文件存在且非空：先写新的 .bak 临时文件，成功后再替换旧备份
                if (f.exists() && oldRaw.length() > 0) {
                    String bakData = TokenCrypto.isEncrypted(oldRaw)
                            ? oldRaw
                            : (encrypted ? TokenCrypto.encrypt(oldRaw, key) : oldRaw);
                    File bakTmp = new File(bak.getAbsolutePath() + ".tmp");
                    writeText(bakTmp, bakData);
                    if (bak.exists() && !bak.delete()) { /* 继续尝试 rename */ }
                    if (!bakTmp.renameTo(bak)) {
                        bakTmp.delete();
                        tmp.delete();
                        lastError = "write fail: 备份写入失败: " + f.getName();
                        return false;
                    }
                }
                if (f.exists() && !f.delete()) {
                    tmp.delete();
                    lastError = "write fail: 无法替换旧文件";
                    return false;
                }
                if (!tmp.renameTo(f)) {
                    if (bak.exists()) bak.renameTo(f);
                    tmp.delete();
                    lastError = "write fail: rename";
                    return false;
                }
                return true;
            } catch (Exception e) {
                lastError = "write fail: " + e.getMessage();
                try { tmp.delete(); } catch (Throwable ignored) {}
                return false;
            }
        }
    }

    private static boolean lineHasToken(String line, String token) {
        if (line == null || token == null || token.isEmpty()) return false;
        Entry e = parseLine(line, "");
        return e != null && token.equals(e.accessToken);
    }
}
