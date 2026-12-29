package com.tencent.tim;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.nio.charset.Charset;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 对应用 SharedPreferences 的 key 与 value 做混淆/加密后落盘。
 *
 * <p>落盘形态：key 为 {@code k1<hex>}，value 统一为 {@code v1:<Base64(AES-GCM)>} 字符串。
 * 首次访问时会把旧的明文 key/value 就地迁移为混淆格式，运行期间调用方读写仍使用原始 key。
 * 文件本身仍由 Android SharedPreferences 管理（myPrefs / MyPrefs）。
 */
public final class SecurePrefs implements SharedPreferences {

    private static final String KEY_PREFIX = "k1";
    private static final String VALUE_PREFIX = "v1:";
    private static final String XOR_PREFIX = "x1:";
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final byte[] XOR_KEY = {0x5A, 0x3C, (byte) 0x91, 0x27, (byte) 0xE4, 0x6B, 0x1D, (byte) 0xF8, 0x42, (byte) 0xAE, 0x73, (byte) 0xC5};
    private static final byte[] AES_KEY = {0x3A, 0x7F, 0x11, (byte) 0xC4, (byte) 0x9D, 0x52, (byte) 0xE8, 0x6B, 0x24, (byte) 0xB7, 0x0E, (byte) 0x95, 0x4C, (byte) 0xD2, (byte) 0x83, 0x5E};
    private static final SecureRandom RNG = new SecureRandom();
    private static final Set<String> MIGRATED = new HashSet<String>();
    private static final Object LOCK = new Object();

    private final SharedPreferences real;

    private SecurePrefs(SharedPreferences real) {
        this.real = real;
    }

    /** 默认包装 myPrefs。 */
    public static SharedPreferences get(Context c) {
        return get(c, "myPrefs");
    }

    /** 包装指定名称的 SharedPreferences（如 MyPrefs）。 */
    public static SharedPreferences get(Context c, String name) {
        if (c == null) return null;
        Context app = c.getApplicationContext();
        if (app == null) app = c;
        String n = (name == null || name.isEmpty()) ? "myPrefs" : name;
        SharedPreferences real = app.getSharedPreferences(n, Context.MODE_PRIVATE);
        synchronized (LOCK) {
            if (!MIGRATED.contains(n)) {
                migrate(real);
                MIGRATED.add(n);
            }
        }
        return new SecurePrefs(real);
    }

    /** 把已存在的明文 key/value 就地迁移成混淆格式。 */
    private static void migrate(SharedPreferences real) {
        Map<String, ?> all = real.getAll();
        if (all == null || all.isEmpty()) return;
        SharedPreferences.Editor ed = real.edit();
        boolean changed = false;
        for (Map.Entry<String, ?> e : all.entrySet()) {
            String k = e.getKey();
            if (k == null) continue;
            boolean keyEncoded = decodeKey(k) != null;
            Object v = e.getValue();
            boolean valueEncoded = (v instanceof String) && isEncodedValue((String) v);
            if (keyEncoded && valueEncoded) continue;
            ed.remove(k);
            String nk = keyEncoded ? k : encodeKey(k);
            ed.putString(nk, encodeValue(v));
            changed = true;
        }
        if (changed) ed.commit();
    }

    private static boolean isEncodedValue(String s) {
        return s != null && (s.startsWith(VALUE_PREFIX) || s.startsWith(XOR_PREFIX));
    }

    // ===== key 混淆（可逆，便于 getAll 还原）=====

    private static String encodeKey(String key) {
        if (key == null) return null;
        return KEY_PREFIX + hexXor(key);
    }

    private static String decodeKey(String stored) {
        if (stored == null || !stored.startsWith(KEY_PREFIX)) return null;
        try {
            return unhexXor(stored.substring(KEY_PREFIX.length()));
        } catch (Throwable t) {
            return null;
        }
    }

    // ===== value 加密（AES-GCM，失败时退回异或混淆）=====

    private static String encodeValue(Object v) {
        String tagged;
        if (v instanceof String) {
            tagged = "s:" + v;
        } else if (v instanceof Boolean) {
            tagged = "b:" + (((Boolean) v) ? "1" : "0");
        } else if (v instanceof Integer) {
            tagged = "i:" + v;
        } else if (v instanceof Long) {
            tagged = "l:" + v;
        } else if (v instanceof Float) {
            tagged = "f:" + v;
        } else if (v instanceof Set) {
            StringBuilder sb = new StringBuilder("t:");
            for (Object o : (Set<?>) v) {
                if (sb.length() > 2) sb.append('\u0000');
                sb.append(String.valueOf(o));
            }
            tagged = sb.toString();
        } else {
            tagged = "s:" + String.valueOf(v);
        }
        try {
            byte[] iv = new byte[12];
            RNG.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(Sec.s("1b79c208a32850d70cc123a43e58f84983"));
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(AES_KEY, Sec.s("1b79c2")), new GCMParameterSpec(128, iv));
            byte[] ct = cipher.doFinal(tagged.getBytes(UTF8));
            byte[] out = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(ct, 0, out, iv.length, ct.length);
            return VALUE_PREFIX + Base64.encodeToString(out, Base64.NO_WRAP);
        } catch (Throwable t) {
            return XOR_PREFIX + hexXor(tagged);
        }
    }

    /** 还原为带类型前缀的字符串；无法还原返回 null。 */
    private static String decodeStored(String stored) {
        if (stored == null) return null;
        if (stored.startsWith(VALUE_PREFIX)) {
            try {
                byte[] all = Base64.decode(stored.substring(VALUE_PREFIX.length()), Base64.NO_WRAP);
                if (all.length < 12 + 16) return null;
                byte[] iv = new byte[12];
                System.arraycopy(all, 0, iv, 0, 12);
                byte[] ct = new byte[all.length - 12];
                System.arraycopy(all, 12, ct, 0, ct.length);
                Cipher cipher = Cipher.getInstance(Sec.s("1b79c208a32850d70cc123a43e58f84983"));
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(AES_KEY, Sec.s("1b79c2")), new GCMParameterSpec(128, iv));
                return new String(cipher.doFinal(ct), UTF8);
            } catch (Throwable t) {
                return null;
            }
        }
        if (stored.startsWith(XOR_PREFIX)) {
            try {
                return unhexXor(stored.substring(XOR_PREFIX.length()));
            } catch (Throwable t) {
                return null;
            }
        }
        // 兼容尚未迁移的明文值
        return stored;
    }

    private static String hexXor(String s) {
        byte[] b = s.getBytes(UTF8);
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (int i = 0; i < b.length; i++) {
            int v = (b[i] ^ XOR_KEY[i % XOR_KEY.length]) & 0xFF;
            sb.append(Character.forDigit(v >>> 4, 16)).append(Character.forDigit(v & 0x0F, 16));
        }
        return sb.toString();
    }

    private static String unhexXor(String hex) {
        if (hex == null || (hex.length() & 1) != 0) throw new IllegalArgumentException("bad hex");
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("bad hex");
            out[i] = (byte) (((hi << 4) | lo) ^ XOR_KEY[i % XOR_KEY.length]);
        }
        return new String(out, UTF8);
    }

    // ===== SharedPreferences 读取 =====

    private String tagged(String key) {
        if (key == null) return null;
        String stored = real.getString(encodeKey(key), null);
        if (stored == null) return null;
        return decodeStored(stored);
    }

    @Override
    public Map<String, ?> getAll() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        Map<String, ?> all = real.getAll();
        if (all == null) return out;
        for (Map.Entry<String, ?> e : all.entrySet()) {
            String k = e.getKey();
            String decodedKey = decodeKey(k);
            if (decodedKey == null) decodedKey = k;
            Object v = e.getValue();
            if (v instanceof String) {
                String tagged = decodeStored((String) v);
                out.put(decodedKey, tagged == null ? v : fromTagged(tagged));
            } else {
                out.put(decodedKey, v);
            }
        }
        return out;
    }

    private static Object fromTagged(String t) {
        if (t == null) return null;
        try {
            if (t.startsWith("s:")) return t.substring(2);
            if (t.startsWith("b:")) return "1".equals(t.substring(2));
            if (t.startsWith("i:")) return Integer.valueOf(t.substring(2));
            if (t.startsWith("l:")) return Long.valueOf(t.substring(2));
            if (t.startsWith("f:")) return Float.valueOf(t.substring(2));
            if (t.startsWith("t:")) {
                String rest = t.substring(2);
                Set<String> set = new LinkedHashSet<String>();
                if (!rest.isEmpty()) set.addAll(Arrays.asList(rest.split("\u0000", -1)));
                return set;
            }
        } catch (Throwable ignored) {
        }
        return t;
    }

    @Override
    public String getString(String key, String defValue) {
        String t = tagged(key);
        if (t == null) return defValue;
        if (t.startsWith("s:")) return t.substring(2);
        return t;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Set<String> getStringSet(String key, Set<String> defValues) {
        String t = tagged(key);
        if (t == null) return defValues;
        if (t.startsWith("t:")) {
            Set<String> set = new LinkedHashSet<String>();
            String rest = t.substring(2);
            if (!rest.isEmpty()) set.addAll(Arrays.asList(rest.split("\u0000", -1)));
            return set;
        }
        return defValues;
    }

    @Override
    public int getInt(String key, int defValue) {
        String t = tagged(key);
        if (t == null) return defValue;
        try {
            return Integer.parseInt(t.startsWith("i:") ? t.substring(2) : t);
        } catch (Throwable e) {
            return defValue;
        }
    }

    @Override
    public long getLong(String key, long defValue) {
        String t = tagged(key);
        if (t == null) return defValue;
        try {
            return Long.parseLong(t.startsWith("l:") ? t.substring(2) : t);
        } catch (Throwable e) {
            return defValue;
        }
    }

    @Override
    public float getFloat(String key, float defValue) {
        String t = tagged(key);
        if (t == null) return defValue;
        try {
            return Float.parseFloat(t.startsWith("f:") ? t.substring(2) : t);
        } catch (Throwable e) {
            return defValue;
        }
    }

    @Override
    public boolean getBoolean(String key, boolean defValue) {
        String t = tagged(key);
        if (t == null) return defValue;
        if (t.startsWith("b:")) return "1".equals(t.substring(2));
        if ("true".equalsIgnoreCase(t)) return true;
        if ("false".equalsIgnoreCase(t)) return false;
        return defValue;
    }

    @Override
    public boolean contains(String key) {
        return key != null && real.contains(encodeKey(key));
    }

    @Override
    public Editor edit() {
        return new EditorImpl(real);
    }

    @Override
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        if (listener != null) real.registerOnSharedPreferenceChangeListener(listener);
    }

    @Override
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        if (listener != null) real.unregisterOnSharedPreferenceChangeListener(listener);
    }

    // ===== 写入 =====

    private static final class EditorImpl implements Editor {
        private final SharedPreferences real;
        private final Map<String, Object> puts = new LinkedHashMap<String, Object>();
        private final Set<String> removes = new LinkedHashSet<String>();
        private boolean clear = false;

        EditorImpl(SharedPreferences real) {
            this.real = real;
        }

        private Editor put(String key, Object value) {
            if (key == null) return this;
            if (value == null) {
                puts.remove(key);
                removes.add(key);
            } else {
                removes.remove(key);
                puts.put(key, value);
            }
            return this;
        }

        @Override public Editor putString(String key, String value) { return put(key, value); }
        @Override public Editor putStringSet(String key, Set<String> values) { return put(key, values); }
        @Override public Editor putInt(String key, int value) { return put(key, value); }
        @Override public Editor putLong(String key, long value) { return put(key, value); }
        @Override public Editor putFloat(String key, float value) { return put(key, value); }
        @Override public Editor putBoolean(String key, boolean value) { return put(key, value); }

        @Override
        public Editor remove(String key) {
            if (key == null) return this;
            puts.remove(key);
            removes.add(key);
            return this;
        }

        @Override
        public Editor clear() {
            clear = true;
            puts.clear();
            removes.clear();
            return this;
        }

        private Editor build() {
            Editor ed = real.edit();
            if (clear) ed.clear();
            for (String k : removes) {
                ed.remove(encodeKey(k));
                ed.remove(k);
            }
            for (Map.Entry<String, Object> e : puts.entrySet()) {
                ed.remove(e.getKey());
                ed.putString(encodeKey(e.getKey()), encodeValue(e.getValue()));
            }
            return ed;
        }

        @Override
        public boolean commit() {
            return build().commit();
        }

        @Override
        public void apply() {
            build().apply();
        }
    }
}
