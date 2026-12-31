package com.tencent.tim;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;

/**
 * 极光玻璃外观：配色、明暗、玻璃透明度、圆角、流光与减弱动效。
 *
 * 所有外观参数都保存在 {@link Ui#PREF} 里，默认值与极光玻璃预览保持一致：
 * 深色、极光玻璃配色、42% 透明度、24dp 圆角、流光开启、减弱动效关闭。
 */
public final class Aurora {

    /** 明暗模式：深色 / 浅色 / 跟随系统。 */
    public static final int MODE_DARK = 0;
    public static final int MODE_LIGHT = 1;
    public static final int MODE_SYSTEM = 2;

    public static final int GLASS_DEFAULT = 42;
    public static final int RADIUS_MIN = 8;
    public static final int RADIUS_MAX = 36;
    public static final int RADIUS_DEFAULT = 24;

    public static final String KEY_PALETTE = "ui_palette";
    public static final String KEY_PAUSED = "ui_paused";
    public static final String KEY_REDUCE = "ui_reduce";

    private Aurora() {
    }

    /** 四套氛围色，颜色与极光预览一致。 */
    public enum Palette {
        AURORA("极光玻璃", 0xFF71F8EA, 0xFF6D92FF, 0xFFC58CFF, 0xFFA6BBFF, 0xFF3D50AC),
        LAGOON("海盐薄荷", 0xFFB2FFE1, 0xFF26D5BF, 0xFF408FFF, 0xFF76E3CF, 0xFF006D63),
        IRIS("鸢尾微光", 0xFFFFB2DD, 0xFFDA76E9, 0xFF8E74FF, 0xFFFFAFE1, 0xFF8D327B),
        EMBER("落日余晖", 0xFFFFE697, 0xFFFF9B64, 0xFFFF667E, 0xFFFFC398, 0xFF934315);

        public final String title;
        public final int start, middle, end;
        /** 深色主题下的强调色（浅而亮）。 */
        public final int nightInk;
        /** 浅色主题下的强调色（深而稳）。 */
        public final int dayInk;

        Palette(String title, int start, int middle, int end, int nightInk, int dayInk) {
            this.title = title;
            this.start = start;
            this.middle = middle;
            this.end = end;
            this.nightInk = nightInk;
            this.dayInk = dayInk;
        }
    }

    public static Palette palette(Context c) {
        SharedPreferences p = Ui.prefs(c);
        String name = p.getString(KEY_PALETTE, Palette.AURORA.name());
        try {
            return Palette.valueOf(name);
        } catch (Exception e) {
            return Palette.AURORA;
        }
    }

    public static int mode(Context c) {
        int m = Ui.prefs(c).getInt(Ui.KEY_THEME, MODE_DARK);
        return (m >= MODE_DARK && m <= MODE_SYSTEM) ? m : MODE_DARK;
    }

    public static boolean isDark(Context c) {
        int m = mode(c);
        if (m == MODE_LIGHT) return false;
        if (m == MODE_DARK) return true;
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    /** 当前主题的强调色（文字、图标、滑块等）。 */
    public static int ink(Context c) {
        Palette p = palette(c);
        return isDark(c) ? p.nightInk : p.dayInk;
    }

    /** 玻璃透明度 0..100 → 玻璃底色 alpha（数值越大越透明）。 */
    public static int glassAlpha(int glass) {
        int a = 250 - Math.max(0, Math.min(100, glass)) * 2;
        return Math.max(0, Math.min(255, a));
    }

    public static int fillColor(boolean dark) {
        return dark ? 0xFF10192F : 0xFFFFFFFF;
    }

    public static int borderColor(boolean dark) {
        return dark ? 0x38D1DFFF : 0x32324772;
    }

    public static int baseColor(boolean dark) {
        return dark ? 0xFF090E20 : 0xFFEFF4FF;
    }

    public static int secondaryText(boolean dark) {
        return dark ? 0xFFBEC9E4 : 0xFF455171;
    }

    /** 减弱动效：用户开关，或系统已关闭动画。 */
    public static boolean reduceMotion(Context c) {
        if (Ui.prefs(c).getBoolean(KEY_REDUCE, false)) return true;
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                return !ValueAnimator.areAnimatorsEnabled();
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    /** 流光是否应播放：未手动暂停、未减弱动效。 */
    public static boolean animateSky(Context c) {
        return !Ui.prefs(c).getBoolean(KEY_PAUSED, false) && !reduceMotion(c);
    }

    /** 页面底色 + 三团氛围色光斑（极光预览同款）。 */
    public static Drawable pageBackground(Context c, boolean dark) {
        Palette p = palette(c);
        GradientDrawable base = new GradientDrawable();
        base.setColor(baseColor(dark));
        int radius = dp(c, 310);
        Drawable[] layers = {
                base,
                bloom(p.middle, .12f, .42f, 95, radius),
                bloom(p.end, .94f, .08f, 82, radius),
                bloom(p.start, 1f, .86f, 59, radius)
        };
        return new LayerDrawable(layers);
    }

    private static GradientDrawable bloom(int color, float x, float y, int opacity, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setColors(new int[]{withAlpha(color, opacity), withAlpha(color, 0)});
        g.setGradientCenter(x, y);
        g.setGradientRadius(radius);
        return g;
    }

    public static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    public static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
}
