package dev.automata.automata.mcp;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds a payload that satisfies an automation's own conditions, so a manual run does not
 * fail with "key 'x' missing from payload". Mirrors the operators in
 * {@code condition_operator_strategy} and {@code AutomationEvaluator.evalSingleCondition}.
 * Pure Java.
 *
 * <p>What a payload cannot fake: {@code scheduled} conditions (clock), {@code stale} conditions
 * and conditions on a secondary device (the engine reads that device's stored data). Those are
 * counted in {@link Result#unsatisfiable()} so the caller can say so honestly.
 */
public final class TriggerPayloadBuilder {

    /**
     * Flattened view of {@code Automation.Condition}.
     */
    public record Spec(String type, String triggerKey, String value, String above, String below,
                       boolean exact, String deviceId) {
    }

    public record Result(Map<String, Object> payload, int unsatisfiable, int conflicts) {
    }

    private TriggerPayloadBuilder() {
    }

    public static Result build(List<Spec> specs) {
        Map<String, Object> payload = new LinkedHashMap<>();
        int unsat = 0, conflicts = 0;
        if (specs == null) return new Result(payload, 0, 0);
        for (Spec s : specs) {
            String type = s.type() == null ? "" : s.type().toLowerCase();
            boolean secondary = s.deviceId() != null && !s.deviceId().isBlank();
            if (type.equals("scheduled") || type.equals("stale") || secondary
                    || s.triggerKey() == null || s.triggerKey().isBlank()) {
                unsat++;
                continue;
            }
            Object v = satisfying(type, s);
            if (v == null) {
                unsat++;
                continue;
            }
            Object prev = payload.putIfAbsent(s.triggerKey(), v);
            if (prev != null && !prev.equals(v)) conflicts++;
        }
        return new Result(payload, unsat, conflicts);
    }

    private static Object satisfying(String type, Spec s) {
        if (s.exact()) return s.value();
        switch (type) {
            case "above", "below" -> {
                Double t = num(s.value());
                if (t == null) return s.value(); // engine falls back to string equality
                double buf = Math.max(1.0, Math.abs(t) * 0.02);
                return fmt(type.equals("above") ? t + buf : t - buf);
            }
            case "range" -> {
                Double a = num(s.above()), b = num(s.below());
                if (a == null || b == null) return null;
                return fmt((a + b) / 2);
            }
            default -> {
                return s.value(); // "equal" and anything else: the engine compares strings
            }
        }
    }

    private static Double num(String s) {
        if (s == null) return null;
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String fmt(double d) {
        return new BigDecimal(d).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
}