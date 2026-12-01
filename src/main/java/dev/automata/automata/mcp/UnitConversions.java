package dev.automata.automata.mcp;

/** Percent/native-range conversions. Pure Java. */
public final class UnitConversions {
    private UnitConversions() {
    }

    public static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    /** 0..100 percent to WLED 0..255. */
    public static int percentToWled(int percent) {
        return (clamp(percent, 0, 100) * 255 + 50) / 100;
    }

    /** WLED 0..255 to 0..100 percent. */
    public static int wledToPercent(int bright) {
        return (clamp(bright, 0, 255) * 100 + 127) / 255;
    }
}
