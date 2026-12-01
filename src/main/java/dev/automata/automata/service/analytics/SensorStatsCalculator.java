package dev.automata.automata.service.analytics;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Single-pass, streaming statistics engine for time-ordered sensor readings.
 * <p>
 * Feed readings in ascending time order via {@link #accept(Instant, Map)}, then call {@link #finish}.
 * Memory is bounded (reservoir sampling for percentiles), so it is safe for year-long windows.
 * <p>
 * Deliberately has no Spring / Mongo / Lombok dependencies so it can be unit tested in isolation.
 */
public final class SensorStatsCalculator {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private static final int RESERVOIR = 20_000;
    private static final int MAX_CORR_ATTRS = 12;
    private static final int WARMUP = 30;
    private static final double Z_THRESHOLD = 3.0;
    private static final int ANOMALY_CANDIDATES_PER_ATTR = 25;
    private static final int ANOMALIES_PER_ATTR = 5;
    private static final int ANOMALIES_TOTAL = 20;
    private static final long MIN_GAP_SEC = 120;
    private static final int MAX_GAP_CANDIDATES = 100_000;
    private static final long MAX_INTEGRATION_GAP_SEC = 900;
    private static final String[] DOW = {"MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"};

    // ── Public input / output types ─────────────────────────────────────────

    /** Describes one attribute to track. */
    public record AttrSpec(String key, String unit) {
    }

    public record AttrStats(
            String key, String unit, long count,
            Double current, Double first, Double min, Double max, Double avg, Double median,
            Double p5, Double p95, Double stdDev, Double sum, Double delta,
            Instant lastAt, Instant minAt, Instant maxAt,
            Integer peakHour, Integer lowHour,
            Double trend, String direction, Double priorAvg,
            Double threshold, Double exceedancePct,
            boolean binary, Double activePct, Long activations,
            Double integratedKwh) {
    }

    public record Anomaly(String key, Instant at, double value, double zScore, String kind) {
    }

    public record Correlation(String keyA, String keyB, double r, long samples, String strength) {
    }

    public record Gap(Instant start, Instant end, long seconds) {
    }

    public record Result(
            Map<String, AttrStats> stats,
            long totalReadings,
            Instant firstReading,
            Instant lastReading,
            Double medianIntervalSec,
            Double completenessPct,
            List<Gap> gaps,
            long totalDowntimeSec,
            List<Map<String, Object>> hourlyProfile,
            List<Map<String, Object>> weekdayProfile,
            List<Anomaly> anomalies,
            List<Correlation> correlations) {
    }

    // ── Per-attribute accumulator ───────────────────────────────────────────

    private record Candidate(Instant at, double value, double z) {
    }

    private static final class Acc {
        final AttrSpec spec;
        final Double threshold;
        final boolean integrate;
        final double integrationFactor;

        long n;
        double mean, m2, sum;
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
        Instant minAt, maxAt, firstAt, lastAt;
        double first, last;

        final double[] reservoir = new double[RESERVOIR];
        final double[] hourSum = new double[24];
        final long[] hourCnt = new long[24];
        final double[] dowSum = new double[7];
        final long[] dowCnt = new long[7];

        boolean binary = true;
        long active, activations;
        double prev = Double.NaN;
        long above;

        double prevVal = Double.NaN;
        Instant prevTime;
        double integral; // kWh

        final PriorityQueue<Candidate> candidates =
                new PriorityQueue<>(Comparator.comparingDouble((Candidate c) -> Math.abs(c.z)));

        Acc(AttrSpec spec) {
            this.spec = spec;
            String k = spec.key().toLowerCase(Locale.ROOT);
            String u = spec.unit() == null ? "" : spec.unit().toLowerCase(Locale.ROOT);
            this.threshold = thresholdFor(k, u);
            this.integrate = (k.contains("power") || k.contains("watt")) && !k.contains("factor");
            this.integrationFactor = u.startsWith("kw") ? 1.0 : 0.001; // W -> kW
        }

        void add(Instant at, double v, int hour, int dow) {
            // anomaly check against stats *before* this sample
            if (n >= WARMUP) {
                double sd = Math.sqrt(m2 / (n - 1));
                if (sd > 1e-9) {
                    double z = (v - mean) / sd;
                    if (Math.abs(z) >= Z_THRESHOLD) {
                        candidates.add(new Candidate(at, v, z));
                        if (candidates.size() > ANOMALY_CANDIDATES_PER_ATTR) candidates.poll();
                    }
                }
            }

            n++;
            double d = v - mean;
            mean += d / n;
            m2 += d * (v - mean);
            sum += v;

            if (v < min) {
                min = v;
                minAt = at;
            }
            if (v > max) {
                max = v;
                maxAt = at;
            }
            if (firstAt == null) {
                firstAt = at;
                first = v;
            }
            last = v;
            lastAt = at;

            if (n <= RESERVOIR) {
                reservoir[(int) (n - 1)] = v;
            } else {
                long j = ThreadLocalRandom.current().nextLong(n);
                if (j < RESERVOIR) reservoir[(int) j] = v;
            }

            hourSum[hour] += v;
            hourCnt[hour]++;
            dowSum[dow] += v;
            dowCnt[dow]++;

            if (v != 0.0 && v != 1.0) binary = false;
            if (v > 0.5) active++;
            if (!Double.isNaN(prev) && prev <= 0.5 && v > 0.5) activations++;
            else if (Double.isNaN(prev) && v > 0.5) activations++;
            prev = v;

            if (threshold != null && v > threshold) above++;

            if (integrate) {
                if (!Double.isNaN(prevVal) && prevTime != null) {
                    long dt = at.getEpochSecond() - prevTime.getEpochSecond();
                    if (dt > 0 && dt <= MAX_INTEGRATION_GAP_SEC) {
                        integral += ((prevVal + v) / 2.0) * (dt / 3600.0) * integrationFactor;
                    }
                }
                prevVal = v;
                prevTime = at;
            }
        }
    }

    // ── Calculator state ────────────────────────────────────────────────────

    private final List<Acc> accs = new ArrayList<>();
    private final Instant from;
    private final Instant to;
    private final Map<String, Double> priorAvgs;

    private long rows;
    private Instant firstRow, lastRow;
    private final double[] intervalReservoir = new double[RESERVOIR];
    private long intervalCount;
    private final List<long[]> gapCandidates = new ArrayList<>();

    // pairwise correlation accumulators (upper triangle, flat)
    private final int corrK;
    private final long[] cN;
    private final double[] cSx, cSy, cSxx, cSyy, cSxy;

    public SensorStatsCalculator(List<AttrSpec> attrs, Instant from, Instant to, Map<String, Double> priorAvgs) {
        for (AttrSpec a : attrs) accs.add(new Acc(a));
        this.from = from;
        this.to = to;
        this.priorAvgs = priorAvgs == null ? Map.of() : priorAvgs;
        this.corrK = Math.min(accs.size(), MAX_CORR_ATTRS);
        int pairs = corrK * corrK;
        cN = new long[pairs];
        cSx = new double[pairs];
        cSy = new double[pairs];
        cSxx = new double[pairs];
        cSyy = new double[pairs];
        cSxy = new double[pairs];
    }

    /** Feed one reading. Must be called in ascending time order. */
    public void accept(Instant at, Map<String, Object> data) {
        if (at == null) return;

        rows++;
        if (firstRow == null) firstRow = at;
        if (lastRow != null) {
            long dt = at.getEpochSecond() - lastRow.getEpochSecond();
            if (dt > 0) {
                if (intervalCount < RESERVOIR) {
                    intervalReservoir[(int) intervalCount] = dt;
                } else {
                    long j = ThreadLocalRandom.current().nextLong(intervalCount + 1);
                    if (j < RESERVOIR) intervalReservoir[(int) j] = dt;
                }
                intervalCount++;
                if (dt >= MIN_GAP_SEC && gapCandidates.size() < MAX_GAP_CANDIDATES) {
                    gapCandidates.add(new long[]{lastRow.getEpochSecond(), at.getEpochSecond()});
                }
            }
        }
        lastRow = at;

        ZonedDateTime z = at.atZone(IST);
        int hour = z.getHour();
        int dow = z.getDayOfWeek().getValue() - 1;

        double[] vals = new double[corrK];
        Arrays.fill(vals, Double.NaN);

        for (int i = 0; i < accs.size(); i++) {
            Acc a = accs.get(i);
            double v = data == null ? Double.NaN : toDouble(data.get(a.spec.key()));
            if (Double.isNaN(v)) continue;
            a.add(at, v, hour, dow);
            if (i < corrK) vals[i] = v;
        }

        for (int i = 0; i < corrK; i++) {
            if (Double.isNaN(vals[i])) continue;
            for (int j = i + 1; j < corrK; j++) {
                if (Double.isNaN(vals[j])) continue;
                int idx = i * corrK + j;
                cN[idx]++;
                cSx[idx] += vals[i];
                cSy[idx] += vals[j];
                cSxx[idx] += vals[i] * vals[i];
                cSyy[idx] += vals[j] * vals[j];
                cSxy[idx] += vals[i] * vals[j];
            }
        }
    }

    public Result finish() {
        Map<String, AttrStats> stats = new LinkedHashMap<>();
        List<Anomaly> anomalies = new ArrayList<>();

        for (Acc a : accs) {
            stats.put(a.spec.key(), buildStats(a));
            anomalies.addAll(buildAnomalies(a));
        }
        anomalies.sort(Comparator.comparingDouble((Anomaly x) -> Math.abs(x.zScore())).reversed());
        if (anomalies.size() > ANOMALIES_TOTAL) anomalies = new ArrayList<>(anomalies.subList(0, ANOMALIES_TOTAL));

        // sampling cadence / gaps / completeness
        Double medianInterval = null;
        if (intervalCount > 0) {
            int len = (int) Math.min(intervalCount, RESERVOIR);
            double[] copy = Arrays.copyOf(intervalReservoir, len);
            Arrays.sort(copy);
            medianInterval = percentile(copy, 50);
        }

        List<Gap> gaps = new ArrayList<>();
        long downtime = 0;
        if (medianInterval != null) {
            double gapThreshold = Math.max(MIN_GAP_SEC, medianInterval * 5);
            for (long[] g : gapCandidates) {
                long secs = g[1] - g[0];
                if (secs > gapThreshold) {
                    gaps.add(new Gap(Instant.ofEpochSecond(g[0]), Instant.ofEpochSecond(g[1]), secs));
                    downtime += secs - Math.round(medianInterval);
                }
            }
            gaps.sort(Comparator.comparingLong(Gap::seconds).reversed());
        }
        int totalGaps = gaps.size();
        List<Gap> topGaps = totalGaps > 10 ? new ArrayList<>(gaps.subList(0, 10)) : gaps;

        Double completeness = null;
        if (rows > 0 && medianInterval != null && medianInterval > 0) {
            Instant effStart = from != null && from.isAfter(firstRow) ? from : firstRow;
            Instant now = Instant.now();
            Instant effEnd = to != null && to.isBefore(now) ? to : now;
            long span = Math.max(1, effEnd.getEpochSecond() - effStart.getEpochSecond());
            double expected = span / medianInterval + 1;
            completeness = round(Math.min(100.0, rows / expected * 100.0), 1);
        }

        return new Result(stats, rows, firstRow, lastRow,
                medianInterval == null ? null : round(medianInterval, 1),
                completeness, topGaps, downtime,
                buildProfile(true), buildProfile(false),
                anomalies, buildCorrelations());
    }

    // ── Builders ────────────────────────────────────────────────────────────

    private AttrStats buildStats(Acc a) {
        String key = a.spec.key();
        String unit = a.spec.unit() == null ? "" : a.spec.unit();
        Double prior = priorAvgs.get(key);

        if (a.n == 0) {
            return new AttrStats(key, unit, 0, null, null, null, null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null, null, prior, a.threshold, null,
                    false, null, null, null);
        }

        int len = (int) Math.min(a.n, RESERVOIR);
        double[] sorted = Arrays.copyOf(a.reservoir, len);
        Arrays.sort(sorted);

        double sd = a.n > 1 ? Math.sqrt(a.m2 / (a.n - 1)) : 0.0;
        double avg = a.mean;

        Double trend = null;
        String direction = null;
        if (prior != null && prior != 0) {
            trend = round((avg - prior) / Math.abs(prior) * 100.0, 1);
            direction = trend > 2 ? "UP" : trend < -2 ? "DOWN" : "FLAT";
        }

        Integer peakHour = null, lowHour = null;
        double bestHi = Double.NEGATIVE_INFINITY, bestLo = Double.POSITIVE_INFINITY;
        for (int h = 0; h < 24; h++) {
            if (a.hourCnt[h] == 0) continue;
            double m = a.hourSum[h] / a.hourCnt[h];
            if (m > bestHi) {
                bestHi = m;
                peakHour = h;
            }
            if (m < bestLo) {
                bestLo = m;
                lowHour = h;
            }
        }

        Double exceed = a.threshold == null ? null : round(a.above * 100.0 / a.n, 1);

        return new AttrStats(
                key, unit, a.n,
                round(a.last, 2), round(a.first, 2), round(a.min, 2), round(a.max, 2),
                round(avg, 2), round(percentile(sorted, 50), 2),
                round(percentile(sorted, 5), 2), round(percentile(sorted, 95), 2),
                round(sd, 3), round(a.sum, 2), round(a.last - a.first, 2),
                a.lastAt, a.minAt, a.maxAt,
                peakHour, lowHour,
                trend, direction, prior == null ? null : round(prior, 2),
                a.threshold, exceed,
                a.binary, a.binary ? round(a.active * 100.0 / a.n, 1) : null,
                a.binary ? a.activations : null,
                a.integrate ? round(a.integral, 3) : null);
    }

    private List<Anomaly> buildAnomalies(Acc a) {
        if (a.n < WARMUP || a.binary) return List.of();
        double sd = Math.sqrt(a.m2 / (a.n - 1));
        if (sd <= 1e-9) return List.of();

        List<Anomaly> out = new ArrayList<>();
        for (Candidate c : a.candidates) {
            double z = (c.value - a.mean) / sd; // re-score against final window stats
            if (Math.abs(z) >= Z_THRESHOLD) {
                out.add(new Anomaly(a.spec.key(), c.at, round(c.value, 2), round(z, 2), z > 0 ? "SPIKE" : "DIP"));
            }
        }
        out.sort(Comparator.comparingDouble((Anomaly x) -> Math.abs(x.zScore())).reversed());
        return out.size() > ANOMALIES_PER_ATTR ? out.subList(0, ANOMALIES_PER_ATTR) : out;
    }

    private List<Map<String, Object>> buildProfile(boolean hourly) {
        int buckets = hourly ? 24 : 7;
        List<Map<String, Object>> out = new ArrayList<>(buckets);
        boolean anyData = accs.stream().anyMatch(a -> a.n > 0);
        if (!anyData) return out;
        for (int b = 0; b < buckets; b++) {
            Map<String, Object> row = new LinkedHashMap<>();
            if (hourly) row.put("hour", b);
            else row.put("day", DOW[b]);
            for (Acc a : accs) {
                long c = hourly ? a.hourCnt[b] : a.dowCnt[b];
                double s = hourly ? a.hourSum[b] : a.dowSum[b];
                row.put(a.spec.key(), c == 0 ? null : round(s / c, 2));
            }
            out.add(row);
        }
        return out;
    }

    private List<Correlation> buildCorrelations() {
        List<Correlation> out = new ArrayList<>();
        for (int i = 0; i < corrK; i++) {
            for (int j = i + 1; j < corrK; j++) {
                int idx = i * corrK + j;
                long n = cN[idx];
                if (n < 30) continue;
                double varX = cSxx[idx] - cSx[idx] * cSx[idx] / n;
                double varY = cSyy[idx] - cSy[idx] * cSy[idx] / n;
                if (varX <= 1e-12 || varY <= 1e-12) continue;
                double cov = cSxy[idx] - cSx[idx] * cSy[idx] / n;
                double r = cov / Math.sqrt(varX * varY);
                if (Double.isNaN(r) || Math.abs(r) < 0.5) continue;
                String strength = Math.abs(r) >= 0.8 ? "STRONG" : "MODERATE";
                out.add(new Correlation(accs.get(i).spec.key(), accs.get(j).spec.key(),
                        round(r, 2), n, strength));
            }
        }
        out.sort(Comparator.comparingDouble((Correlation c) -> Math.abs(c.r())).reversed());
        return out.size() > 10 ? new ArrayList<>(out.subList(0, 10)) : out;
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    static Double thresholdFor(String k, String u) {
        if (k.contains("co2")) return 1000.0;
        if (k.contains("pm25") || k.contains("pm2_5") || k.contains("pm2.5")) return 35.0;
        if (k.contains("pm10")) return 50.0;
        if (k.contains("aqi")) return 100.0;
        boolean sys = k.contains("cpu") || k.contains("memory") || k.contains("mem")
                || k.contains("disk") || k.contains("nvme") || k.contains("ram");
        boolean usageLike = u.equals("%") || k.contains("usage") || k.contains("percent")
                || k.contains("util") || k.contains("used");
        if (sys && usageLike && !k.contains("temp") && !k.contains("uptime")) return 90.0;
        return null;
    }

    static double toDouble(Object o) {
        double v;
        if (o instanceof Number n) v = n.doubleValue();
        else if (o instanceof Boolean b) v = b ? 1.0 : 0.0;
        else if (o instanceof String s) {
            try {
                v = Double.parseDouble(s.trim());
            } catch (NumberFormatException e) {
                return Double.NaN;
            }
        } else return Double.NaN;
        return (Double.isNaN(v) || Double.isInfinite(v)) ? Double.NaN : v;
    }

    /** Linear-interpolated percentile on an ascending-sorted array. */
    static double percentile(double[] sorted, double p) {
        if (sorted.length == 0) return Double.NaN;
        if (sorted.length == 1) return sorted[0];
        double rank = p / 100.0 * (sorted.length - 1);
        int lo = (int) Math.floor(rank);
        int hi = (int) Math.ceil(rank);
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (rank - lo);
    }

    static double round(double v, int places) {
        double f = Math.pow(10, places);
        return Math.round(v * f) / f;
    }
}
