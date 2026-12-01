package dev.automata.automata.service.analytics;

import dev.automata.automata.service.analytics.SensorStatsCalculator.AttrStats;
import dev.automata.automata.service.analytics.SensorStatsCalculator.Result;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static dev.automata.automata.service.analytics.SensorStatsCalculator.round;

/**
 * Derives sensor-type-specific, human-meaningful metrics from raw {@link Result} statistics
 * (energy totals / cost, dew point / heat index, occupancy, system health, ...).
 */
public final class SensorInsightsBuilder {

    private SensorInsightsBuilder() {
    }

    public static Map<String, Object> build(String sensorType, Result res, Instant from, Instant to, Double tariff) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (res == null || res.totalReadings() == 0) return out;

        addCommon(out, res);

        switch (sensorType) {
            case "ENERGY" -> addEnergy(out, res, from, to, tariff);
            case "ENV" -> addEnv(out, res);
            case "PRESENCE" -> addPresence(out, res);
            case "LIGHT" -> addLight(out, res);
            case "SYSTEM" -> addSystem(out, res);
            default -> {
            }
        }
        return out;
    }

    // ── Common ──────────────────────────────────────────────────────────────

    private static void addCommon(Map<String, Object> out, Result res) {
        // Most volatile / most stable continuous attribute, by coefficient of variation
        String volatileKey = null, stableKey = null;
        double hi = -1, lo = Double.MAX_VALUE;
        for (AttrStats s : res.stats().values()) {
            if (s.binary() || s.count() < 10 || s.avg() == null || s.stdDev() == null) continue;
            if (Math.abs(s.avg()) < 1e-9) continue;
            double cv = s.stdDev() / Math.abs(s.avg());
            if (cv > hi) {
                hi = cv;
                volatileKey = s.key();
            }
            if (cv < lo) {
                lo = cv;
                stableKey = s.key();
            }
        }
        if (volatileKey != null) {
            out.put("mostVolatileAttribute", Map.of("key", volatileKey, "coefficientOfVariation", round(hi, 3)));
            if (!Objects.equals(volatileKey, stableKey)) {
                out.put("mostStableAttribute", Map.of("key", stableKey, "coefficientOfVariation", round(lo, 3)));
            }
        }
    }

    // ── Energy ──────────────────────────────────────────────────────────────

    private static void addEnergy(Map<String, Object> out, Result res, Instant from, Instant to, Double tariff) {
        double windowHours = effectiveHours(res, from, to);
        List<Map<String, Object>> power = new ArrayList<>();
        double totalKwh = 0;

        for (AttrStats s : res.stats().values()) {
            if (s.integratedKwh() == null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", s.key());
            m.put("estimatedKwh", s.integratedKwh());
            m.put("avgPower", s.avg());
            m.put("peakPower", s.max());
            m.put("peakAt", s.maxAt());
            m.put("p95Power", s.p95());
            if (s.max() != null && s.max() > 0 && s.avg() != null) {
                m.put("loadFactorPct", round(s.avg() / s.max() * 100.0, 1));
            }
            if (windowHours > 0) {
                m.put("projectedMonthlyKwh", round(s.integratedKwh() / windowHours * 24 * 30, 2));
            }
            if (tariff != null && tariff > 0) {
                m.put("estimatedCost", round(s.integratedKwh() * tariff, 2));
                if (windowHours > 0) {
                    m.put("projectedMonthlyCost", round(s.integratedKwh() / windowHours * 24 * 30 * tariff, 2));
                }
            }
            totalKwh += s.integratedKwh();
            power.add(m);
        }
        if (!power.isEmpty()) {
            out.put("power", power);
            out.put("totalEstimatedKwh", round(totalKwh, 3));
        }

        // Battery / state-of-charge style attributes
        List<Map<String, Object>> battery = new ArrayList<>();
        for (AttrStats s : res.stats().values()) {
            String k = s.key().toLowerCase(Locale.ROOT);
            if (!(k.contains("battery") || k.contains("percent") || k.contains("soc"))) continue;
            if (s.count() == 0) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", s.key());
            m.put("current", s.current());
            m.put("lowest", s.min());
            m.put("highest", s.max());
            m.put("netChange", s.delta());
            m.put("state", s.delta() == null ? "UNKNOWN" : s.delta() > 1 ? "CHARGING" : s.delta() < -1 ? "DISCHARGING" : "STEADY");
            battery.add(m);
        }
        if (!battery.isEmpty()) out.put("battery", battery);
    }

    // ── Environment ─────────────────────────────────────────────────────────

    private static void addEnv(Map<String, Object> out, Result res) {
        AttrStats temp = find(res, "temp", "cpu");
        AttrStats hum = find(res, "humid", null);

        if (temp != null && hum != null && temp.avg() != null && hum.avg() != null) {
            double tC = isFahrenheit(temp.unit()) ? (temp.avg() - 32) * 5.0 / 9.0 : temp.avg();
            double rh = hum.avg();
            double dew = dewPointC(tC, rh);
            Map<String, Object> comfort = new LinkedHashMap<>();
            comfort.put("avgTempC", round(tC, 1));
            comfort.put("avgHumidityPct", round(rh, 1));
            comfort.put("dewPointC", round(dew, 1));
            comfort.put("heatIndexC", round(heatIndexC(tC, rh), 1));
            comfort.put("label", comfortLabel(tC, rh, dew));
            out.put("comfort", comfort);
        }

        Map<String, Object> categories = new LinkedHashMap<>();
        for (AttrStats s : res.stats().values()) {
            if (s.current() == null) continue;
            String k = s.key().toLowerCase(Locale.ROOT);
            String cat = null;
            if (k.contains("aqi")) cat = aqiCategory(s.current());
            else if (k.contains("co2")) cat = co2Category(s.current());
            else if (k.contains("pm25") || k.contains("pm2_5") || k.contains("pm2.5")) cat = pm25Category(s.current());
            if (cat != null) categories.put(s.key(), cat);
        }
        if (!categories.isEmpty()) out.put("currentCategories", categories);

        List<Map<String, Object>> exceed = new ArrayList<>();
        for (AttrStats s : res.stats().values()) {
            if (s.threshold() == null || s.exceedancePct() == null) continue;
            exceed.add(Map.of("key", s.key(), "threshold", s.threshold(), "pctTimeAbove", s.exceedancePct()));
        }
        if (!exceed.isEmpty()) out.put("thresholdExceedance", exceed);

        // Worst time of day for air quality
        for (AttrStats s : res.stats().values()) {
            String k = s.key().toLowerCase(Locale.ROOT);
            if ((k.contains("co2") || k.contains("pm25") || k.contains("aqi")) && s.peakHour() != null) {
                out.put("worstAirQualityHour", Map.of("key", s.key(), "hour", s.peakHour()));
                break;
            }
        }
    }

    // ── Presence ────────────────────────────────────────────────────────────

    private static void addPresence(Map<String, Object> out, Result res) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (AttrStats s : res.stats().values()) {
            if (!s.binary() || s.count() == 0) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", s.key());
            m.put("activePct", s.activePct());
            m.put("activations", s.activations());
            m.put("busiestHour", s.peakHour());
            m.put("quietestHour", s.lowHour());
            list.add(m);
        }
        if (!list.isEmpty()) out.put("presence", list);
    }

    // ── Light ───────────────────────────────────────────────────────────────

    private static void addLight(Map<String, Object> out, Result res) {
        for (AttrStats s : res.stats().values()) {
            String k = s.key().toLowerCase(Locale.ROOT);
            if (!(k.contains("lux") || k.contains("light") || k.contains("illumin"))) continue;
            if (s.count() == 0) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", s.key());
            m.put("brightestHour", s.peakHour());
            m.put("darkestHour", s.lowHour());
            m.put("peak", s.max());
            m.put("peakAt", s.maxAt());
            int bright = 0;
            for (Map<String, Object> row : res.hourlyProfile()) {
                Object v = row.get(s.key());
                if (v instanceof Number n && n.doubleValue() >= 100.0) bright++;
            }
            m.put("brightHoursPerDay", bright);
            out.put("light", m);
            break;
        }
    }

    // ── System ──────────────────────────────────────────────────────────────

    private static void addSystem(Map<String, Object> out, Result res) {
        List<Map<String, Object>> usage = new ArrayList<>();
        double penaltySum = 0;
        int n = 0;
        for (AttrStats s : res.stats().values()) {
            if (s.threshold() == null || s.count() == 0 || s.p95() == null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", s.key());
            m.put("avg", s.avg());
            m.put("p95", s.p95());
            m.put("peak", s.max());
            m.put("peakAt", s.maxAt());
            m.put("pctTimeAbove90", s.exceedancePct());
            usage.add(m);
            // 0 penalty up to p95=70, full penalty at p95=100
            penaltySum += Math.min(1.0, Math.max(0.0, (s.p95() - 70.0) / 30.0)) * 100.0;
            n++;
        }
        if (!usage.isEmpty()) out.put("resourceUsage", usage);
        if (n > 0) {
            int score = (int) Math.round(100 - penaltySum / n);
            out.put("healthScore", score);
            out.put("healthLabel", score >= 85 ? "HEALTHY" : score >= 60 ? "BUSY" : "STRESSED");
        }
        for (AttrStats s : res.stats().values()) {
            if (s.key().toLowerCase(Locale.ROOT).contains("uptime") && s.current() != null) {
                out.put("currentUptime", s.current());
                // uptime that dropped over the window means a reboot happened
                if (s.delta() != null && s.delta() < 0) out.put("rebootDetected", true);
                break;
            }
        }
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private static double effectiveHours(Result res, Instant from, Instant to) {
        if (res.firstReading() == null) return 0;
        Instant start = from != null && from.isAfter(res.firstReading()) ? from : res.firstReading();
        Instant now = Instant.now();
        Instant end = to != null && to.isBefore(now) ? to : now;
        long secs = Duration.between(start, end).getSeconds();
        return secs <= 0 ? 0 : secs / 3600.0;
    }

    private static AttrStats find(Result res, String contains, String excludes) {
        for (AttrStats s : res.stats().values()) {
            String k = s.key().toLowerCase(Locale.ROOT);
            if (k.contains(contains) && (excludes == null || !k.contains(excludes)) && s.count() > 0) return s;
        }
        return null;
    }

    private static boolean isFahrenheit(String unit) {
        if (unit == null) return false;
        String u = unit.toLowerCase(Locale.ROOT);
        return u.contains("f") && !u.contains("c");
    }

    /** Magnus-formula dew point (°C). */
    static double dewPointC(double tC, double rh) {
        double a = 17.62, b = 243.12;
        double gamma = Math.log(Math.max(rh, 0.01) / 100.0) + (a * tC) / (b + tC);
        return (b * gamma) / (a - gamma);
    }

    /** Rothfusz regression heat index (°C); falls back to air temp when it does not apply (<27 °C). */
    static double heatIndexC(double tC, double rh) {
        if (tC < 27.0) return tC;
        double t = tC * 9.0 / 5.0 + 32.0;
        double hi = -42.379 + 2.04901523 * t + 10.14333127 * rh - 0.22475541 * t * rh
                - 6.83783e-3 * t * t - 5.481717e-2 * rh * rh + 1.22874e-3 * t * t * rh
                + 8.5282e-4 * t * rh * rh - 1.99e-6 * t * t * rh * rh;
        return (hi - 32.0) * 5.0 / 9.0;
    }

    static String comfortLabel(double tC, double rh, double dewC) {
        if (dewC >= 21) return "OPPRESSIVE";
        if (tC >= 31) return "HOT";
        if (tC <= 15) return "COLD";
        if (rh < 30) return "DRY";
        if (rh > 70) return "HUMID";
        if (tC >= 20 && tC <= 26 && rh >= 30 && rh <= 60) return "COMFORTABLE";
        return "FAIR";
    }

    static String aqiCategory(double v) {
        if (v <= 50) return "GOOD";
        if (v <= 100) return "MODERATE";
        if (v <= 150) return "UNHEALTHY_SENSITIVE";
        if (v <= 200) return "UNHEALTHY";
        if (v <= 300) return "VERY_UNHEALTHY";
        return "HAZARDOUS";
    }

    static String co2Category(double ppm) {
        if (ppm < 800) return "EXCELLENT";
        if (ppm < 1000) return "GOOD";
        if (ppm < 1500) return "STUFFY";
        if (ppm < 2500) return "POOR";
        return "UNHEALTHY";
    }

    static String pm25Category(double ug) {
        if (ug <= 12) return "GOOD";
        if (ug <= 35.4) return "MODERATE";
        if (ug <= 55.4) return "UNHEALTHY_SENSITIVE";
        if (ug <= 150.4) return "UNHEALTHY";
        return "VERY_UNHEALTHY";
    }
}
