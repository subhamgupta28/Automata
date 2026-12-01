package dev.automata.automata.dto;

import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Rich analytics response for a single device with typed summaries for
 * energy, environment (AQI/CO2/temp/humidity), presence, and light sensors.
 */
@Data
@Builder
public class SensorSummaryDto {

    private String deviceId;
    private String deviceName;
    private String sensorType;   // "ENERGY", "ENV", "PRESENCE", "LIGHT", "GENERIC"

    // ── Time-series chart data (already aggregated per chosen granularity) ──
    private List<String> labels;          // x-axis labels
    private List<String> attributes;      // which keys appear in dataPoints
    private List<Map<String, Object>> dataPoints; // one entry per time bucket

    // ── Stat summary (last-window min/max/avg per attribute) ──
    private Map<String, AttributeStats> stats;

    // ── Derived / convenience fields ──
    private Integer airQualityScore;   // 0–100, null if not an env device
    private String airQualityLabel;   // "GOOD", "MODERATE", "POOR", etc.

    // ── Extended analytics (all additive; older clients can ignore these) ──
    private QueryMeta meta;                          // window, cadence, data-quality info
    private List<Map<String, Object>> hourlyProfile; // 24 rows: {hour, <attr>: avg} in Asia/Kolkata
    private List<Map<String, Object>> weekdayProfile;// 7 rows: {day: MON..SUN, <attr>: avg}
    private List<Anomaly> anomalies;                 // statistical outliers (|z| >= 3)
    private List<Correlation> correlations;          // notable attribute pairs (|r| >= 0.5)
    private List<Gap> gaps;                          // longest periods with no readings
    private Map<String, Object> insights;            // sensor-type specific derived metrics

    @Data
    @Builder
    public static class AttributeStats {
        private String key;
        private String unit;
        private Double current;
        private Double min;
        private Double max;
        private Double avg;
        private Double trend;   // % change vs prior window

        // ── Extended per-attribute stats ──
        private Long count;               // readings with a numeric value in the window
        private Double first;             // first value in the window
        private Double median;
        private Double p5;
        private Double p95;
        private Double stdDev;
        private Double sum;
        private Double delta;             // last - first
        private Double priorAvg;          // average over the previous window of equal length
        private String direction;         // UP | DOWN | FLAT vs prior window (+/-2%)
        private Instant lastAt;
        private Instant minAt;
        private Instant maxAt;
        private Integer peakHour;         // hour of day (IST) with the highest average
        private Integer lowHour;          // hour of day (IST) with the lowest average
        private Double threshold;         // alert-style threshold, when one applies (CO2, PM2.5, CPU...)
        private Double exceedancePct;     // % of readings above threshold
        private Boolean binary;           // true for 0/1 attributes (motion, relays)
        private Double activePct;         // binary only: % of readings that were "on"
        private Long activations;         // binary only: number of off->on transitions
        private Double estimatedKwh;      // power attributes only: integrated energy
    }

    @Data
    @Builder
    public static class QueryMeta {
        private Instant from;
        private Instant to;
        private String granularity;
        private String timezone;
        private Integer bucketCount;
        private Long totalReadings;
        private Instant firstReading;
        private Instant lastReading;
        private Long lastSeenSecondsAgo;
        private Double medianSampleIntervalSec;
        private Double completenessPct;       // readings received vs. expected at the observed cadence
        private Integer gapCount;
        private Long totalDowntimeSeconds;
        private Instant generatedAt;
    }

    @Data
    @Builder
    public static class Anomaly {
        private String key;
        private Instant at;
        private Double value;
        private Double zScore;
        private String kind;   // SPIKE | DIP
    }

    @Data
    @Builder
    public static class Correlation {
        private String keyA;
        private String keyB;
        private Double r;       // Pearson, -1..1
        private Long samples;
        private String strength; // MODERATE | STRONG
    }

    @Data
    @Builder
    public static class Gap {
        private Instant start;
        private Instant end;
        private Long seconds;
    }
}