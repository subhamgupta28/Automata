package dev.automata.automata.mcp;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/** Spoken color name to {@code #RRGGBB}. Pure Java. */
public final class ColorNames {

    private static final Map<String, String> NAMES = new LinkedHashMap<>();
    private static final Pattern HEX = Pattern.compile("^#?([0-9a-fA-F]{6})$");

    static {
        NAMES.put("red", "#FF0000");
        NAMES.put("green", "#00FF00");
        NAMES.put("blue", "#0000FF");
        NAMES.put("white", "#FFFFFF");
        NAMES.put("warm white", "#FFB46B");
        NAMES.put("cool white", "#C9E2FF");
        NAMES.put("yellow", "#FFFF00");
        NAMES.put("orange", "#FF8000");
        NAMES.put("purple", "#800080");
        NAMES.put("violet", "#8F00FF");
        NAMES.put("pink", "#FF69B4");
        NAMES.put("magenta", "#FF00FF");
        NAMES.put("cyan", "#00FFFF");
        NAMES.put("teal", "#008080");
        NAMES.put("lime", "#BFFF00");
        NAMES.put("gold", "#FFD700");
        NAMES.put("amber", "#FFBF00");
        NAMES.put("turquoise", "#40E0D0");
    }

    private ColorNames() {
    }

    public static Optional<String> toHex(String spoken) {
        if (spoken == null) return Optional.empty();
        String s = spoken.trim();
        var m = HEX.matcher(s);
        if (m.matches()) return Optional.of("#" + m.group(1).toUpperCase());
        String key = NameMatcher.normalize(s);
        String hex = NAMES.get(key);
        if (hex == null) hex = NAMES.get(key.replace("colour", "").trim());
        return Optional.ofNullable(hex);
    }

    /** Name for an exact known hex, otherwise the hex itself (uppercased, with '#'). */
    public static String describe(String hex) {
        if (hex == null) return "";
        var m = HEX.matcher(hex.trim());
        if (!m.matches()) return hex;
        String norm = "#" + m.group(1).toUpperCase();
        for (var e : NAMES.entrySet()) if (e.getValue().equals(norm)) return e.getKey();
        return norm;
    }

    public static String unknownColorError(String spoken) {
        return "ERROR: unknown color '" + spoken
                + "'. Try red, green, blue, white, warm white, yellow, orange, purple, pink, cyan.";
    }
}
