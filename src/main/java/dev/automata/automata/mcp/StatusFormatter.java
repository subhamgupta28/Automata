package dev.automata.automata.mcp;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Builds the one-sentence spoken status. Pure Java. */
public final class StatusFormatter {

    public static final int MAX_CHARS = 600;

    private StatusFormatter() {
    }

    /**
     * @param statusWord online / offline / inactive / unclaimed
     * @param ageSeconds null when freshness is unknown
     */
    public static String format(String name, String type, String statusWord, Long ageSeconds,
                                Map<String, Object> data) {
        StringBuilder head = new StringBuilder(name).append(", ").append(statusWord);
        if (ageSeconds != null) head.append(", updated ").append(AttributeLabels.formatAge(ageSeconds));
        if (data == null || data.isEmpty()) return head + ": no readings yet.";

        List<String> parts = isLight(type) ? lightParts(data) : new ArrayList<>();
        List<String> sensors = sensorParts(data, isLight(type));
        parts.addAll(sensors);
        if (parts.isEmpty()) return head + ": no readings yet.";

        StringBuilder out = new StringBuilder(head).append(": ");
        boolean first = true;
        for (String p : parts) {
            String add = (first ? "" : ", ") + p;
            if (out.length() + add.length() + 1 > MAX_CHARS) break;
            out.append(add);
            first = false;
        }
        return out.append('.').toString();
    }

    static boolean isLight(String type) {
        return type != null && (type.equalsIgnoreCase("WLED") || type.equalsIgnoreCase("LIGHT"));
    }

    private static List<String> lightParts(Map<String, Object> d) {
        List<String> p = new ArrayList<>();
        Object on = d.get("onOff");
        if (on != null) p.add(isTrue(on) ? "on" : "off");
        AttributeLabels.number(d.get("bright")).ifPresent(b ->
                p.add("brightness " + UnitConversions.wledToPercent(b.intValue()) + " percent"));
        Object c = d.get("color1");
        if (c != null) p.add("color " + ColorNames.describe(c.toString()));
        Object fx = d.get("effect") != null ? d.get("effect") : d.get("fx");
        if (fx != null) p.add("effect " + fx);
        return p;
    }

    private static List<String> sensorParts(Map<String, Object> data, boolean light) {
        List<String> p = new ArrayList<>();
        Map<String, Object> sorted = new TreeMap<>(data);
        java.util.Set<String> consumed = new java.util.HashSet<>(AttributeLabels.HIDDEN);
        if (light) consumed.addAll(List.of("onOff", "bright", "color1", "color2", "presets", "effect", "fx"));

        // known labels first, in table order
        for (AttributeLabels.Label l : AttributeLabels.TABLE) {
            boolean emitted = false;
            for (String k : l.dataKeys()) {
                if (!data.containsKey(k) || consumed.contains(k)) continue;
                var num = AttributeLabels.number(data.get(k));
                if (num.isEmpty()) continue;
                String s = l.label() + " " + AttributeLabels.formatValue(l, num.get());
                Object st = data.get(k + "Status");
                if (st != null) {
                    s += " (" + st + ")";
                    consumed.add(k + "Status");
                }
                p.add(s);
                consumed.add(k);
                emitted = true;
                break;
            }
            if (!emitted) {
                // status word without a number, e.g. tvocStatus with no tvoc value
                for (String k : l.dataKeys()) {
                    Object st = data.get(k + "Status");
                    if (st == null || consumed.contains(k + "Status")) continue;
                    p.add(l.label() + " " + st);
                    consumed.add(k + "Status");
                    break;
                }
            }
        }
        // orphan "xStatus" words, e.g. tvocStatus without tvoc
        for (var e : sorted.entrySet()) {
            String k = e.getKey();
            if (consumed.contains(k) || !k.endsWith("Status") || e.getValue() == null) continue;
            String base = k.substring(0, k.length() - 6);
            String label = AttributeLabels.forKey(base).map(AttributeLabels.Label::label).orElse(base);
            p.add(label + " " + e.getValue());
            consumed.add(k);
        }
        // anything else, raw (cap enforced by caller)
        for (var e : sorted.entrySet()) {
            String k = e.getKey();
            if (consumed.contains(k) || e.getValue() == null) continue;
            var num = AttributeLabels.number(e.getValue());
            p.add(k + " " + (num.isPresent() ? AttributeLabels.formatNumber(num.get(), -1) : e.getValue()));
        }
        return p;
    }

    static boolean isTrue(Object v) {
        return v instanceof Boolean b ? b : v != null && ("true".equalsIgnoreCase(v.toString()) || "1".equals(v.toString()));
    }
}
