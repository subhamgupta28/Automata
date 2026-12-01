package dev.automata.automata.mcp;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Label / unit table shared by getDeviceStatus, getDeviceHistory and getHomeStatus.
 * Pure Java. Add rows here when a new sensor key shows up in the logs.
 */
public final class AttributeLabels {

    /** @param decimals fixed decimals, or -1 for "integer if whole else one decimal" */
    public record Label(String label, String unit, int decimals, List<String> dataKeys, List<String> spoken) {
    }

    public static final List<Label> TABLE = List.of(
            new Label("temperature", "C", 1, List.of("s_temp", "temperature", "temp"), List.of("temperature", "temp", "heat")),
            new Label("humidity", "%", -1, List.of("s_humidity", "humidity", "hum"), List.of("humidity", "humid")),
            new Label("pressure", "hPa", -1, List.of("pressure", "s_pressure"), List.of("pressure")),
            new Label("CO2", "ppm", 0, List.of("co2"), List.of("co2", "carbon dioxide")),
            new Label("PM1", "", 0, List.of("pm1"), List.of("pm1", "pm 1")),
            new Label("PM2.5", "", 0, List.of("pm25", "pm2_5", "pm25count"), List.of("pm2.5", "pm25", "pm 2.5")),
            new Label("PM10", "", 0, List.of("pm10count", "pm10"), List.of("pm10", "pm 10")),
            new Label("TVOC", "", 0, List.of("tvoc"), List.of("tvoc", "voc")),
            new Label("formaldehyde", "", 0, List.of("ch2o"), List.of("formaldehyde", "ch2o")),
            new Label("light", "lux", -1, List.of("lux"), List.of("light level", "lux", "brightness level", "illuminance")),
            new Label("power", "W", -1, List.of("watt", "power_w", "wattage"), List.of("power usage", "watts", "wattage")),
            new Label("voltage", "V", -1, List.of("voltage", "volt"), List.of("voltage", "volts")),
            new Label("current", "A", -1, List.of("current", "amps"), List.of("current", "amps")),
            new Label("energy", "kWh", -1, List.of("energy", "kwh"), List.of("energy"))
    );

    /** Keys never worth speaking. */
    public static final Set<String> HIDDEN = Set.of("last_seen", "button", "device_id", "deviceId", "displayOnOff",
            "id", "_id", "dateTime", "config", "toggle", "rssi", "ip");

    private AttributeLabels() {
    }

    public static Optional<Label> forKey(String dataKey) {
        for (Label l : TABLE) if (l.dataKeys().contains(dataKey)) return Optional.of(l);
        return Optional.empty();
    }

    /** Maps something the user said ("temperature", "co2") to a key that exists in {@code available}. */
    public static Optional<String> resolveKey(String spoken, Set<String> available) {
        String q = NameMatcher.normalize(spoken);
        if (q.isEmpty()) return Optional.empty();
        for (String k : available) if (NameMatcher.normalize(k).equals(q)) return Optional.of(k);
        for (Label l : TABLE) {
            boolean hit = NameMatcher.normalize(l.label()).equals(q)
                    || l.spoken().stream().anyMatch(s -> NameMatcher.normalize(s).equals(q))
                    || l.dataKeys().stream().anyMatch(s -> NameMatcher.normalize(s).equals(q));
            if (hit) {
                for (String k : l.dataKeys()) if (available.contains(k)) return Optional.of(k);
            }
        }
        return Optional.empty();
    }

    /** Parses numbers that arrive as strings ("32.04"). */
    public static Optional<Double> number(Object v) {
        if (v == null) return Optional.empty();
        if (v instanceof Number n) return Optional.of(n.doubleValue());
        try {
            return Optional.of(Double.parseDouble(v.toString().trim()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    public static String formatNumber(double v, int decimals) {
        if (decimals >= 0) return String.format(java.util.Locale.ROOT, "%." + decimals + "f", v);
        if (Math.abs(v - Math.rint(v)) < 0.05) return String.valueOf((long) Math.rint(v));
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    public static String formatValue(Label l, double v) {
        String n = formatNumber(v, l.decimals());
        return l.unit().isEmpty() ? n : n + " " + l.unit();
    }

    public static String plural(long n, String unit) {
        return n + " " + unit + (n == 1 ? "" : "s");
    }

    public static String formatAge(long seconds) {
        if (seconds < 0) seconds = 0;
        if (seconds < 60) return "just now";
        if (seconds < 3600) return plural(seconds / 60, "minute") + " ago";
        if (seconds < 86400) return plural(seconds / 3600, "hour") + " ago";
        return plural(seconds / 86400, "day") + " ago";
    }

    /** {@code last_seen} is epoch milliseconds (sometimes seconds). Returns age in seconds. */
    public static Optional<Long> ageSeconds(Object lastSeen, long nowMillis) {
        return number(lastSeen).map(d -> {
            long ms = d > 1e11 ? d.longValue() : (long) (d * 1000);
            return Math.max(0, (nowMillis - ms) / 1000);
        });
    }

    static Map<String, Object> noData() {
        return Map.of();
    }
}
