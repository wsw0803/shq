package dev.aurora.studio;

import java.util.Map;

/** Device-independent settings. Never infer saved choices from transient system overrides. */
final class Appearance {
    static final int DARK = 0, LIGHT = 1, SYSTEM = 2;
    static final int MIN_RADIUS = 8, MAX_RADIUS = 36;

    enum Palette {
        AURORA("极光玻璃", 0xFF71F8EA, 0xFF6D92FF, 0xFFC58CFF, 0xFFA6BBFF, 0xFF3D50AC),
        LAGOON("海盐薄荷", 0xFFB2FFE1, 0xFF26D5BF, 0xFF408FFF, 0xFF76E3CF, 0xFF006D63),
        IRIS("鸢尾微光", 0xFFFFB2DD, 0xFFDA76E9, 0xFF8E74FF, 0xFFFFAFE1, 0xFF8D327B),
        EMBER("落日余晖", 0xFFFFE697, 0xFFFF9B64, 0xFFFF667E, 0xFFFFC398, 0xFF934315);

        final String title;
        final int start, middle, end, nightInk, dayInk;
        Palette(String title, int start, int middle, int end, int nightInk, int dayInk) {
            this.title = title;
            this.start = start;
            this.middle = middle;
            this.end = end;
            this.nightInk = nightInk;
            this.dayInk = dayInk;
        }
    }

    int mode = DARK, glass = 42, radius = 24;
    Palette palette = Palette.AURORA;
    boolean reduce, paused;

    static Appearance restore(Map<String, ?> values) {
        Appearance a = new Appearance();
        a.mode = number(values.get("mode"), DARK, SYSTEM, a.mode);
        a.glass = number(values.get("glass"), 0, 100, a.glass);
        a.radius = number(values.get("radius"), MIN_RADIUS, MAX_RADIUS, a.radius);
        for (Palette p : Palette.values()) if (p.name().equals(values.get("palette"))) a.palette = p;
        a.reduce = Boolean.TRUE.equals(values.get("reduce"));
        a.paused = Boolean.TRUE.equals(values.get("paused"));
        return a;
    }

    private static int number(Object value, int min, int max, int fallback) {
        if (!(value instanceof Integer)) return fallback;
        int n = (Integer) value;
        return (n >= min && n <= max) ? n : fallback;
    }

    boolean dark(boolean systemDark) { return mode == SYSTEM ? systemDark : mode == DARK; }
    boolean reduceMotion(boolean systemDisabled) { return reduce || systemDisabled; }
    boolean animateSky(boolean systemDisabled) { return !paused && !reduceMotion(systemDisabled); }
}
