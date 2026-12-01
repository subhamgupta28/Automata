package dev.automata.automata.service;

import dev.automata.automata.dto.AnalyticsQueryRequest;
import dev.automata.automata.dto.SensorSummaryDto;
import dev.automata.automata.dto.SensorSummaryDto.AttributeStats;
import dev.automata.automata.model.Attribute;
import dev.automata.automata.model.Device;
import dev.automata.automata.repository.AttributeRepository;
import dev.automata.automata.repository.DataRepository;
import dev.automata.automata.repository.DeviceChartsRepository;
import dev.automata.automata.repository.DeviceRepository;
import dev.automata.automata.service.analytics.SensorInsightsBuilder;
import dev.automata.automata.service.analytics.SensorStatsCalculator;
import com.mongodb.client.MongoCursor;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

import static org.springframework.data.mongodb.core.aggregation.Aggregation.*;

/**
 * V2 analytics service: time-travel, sensor-typed summaries, flexible granularity.
 */
@Service
@RequiredArgsConstructor
public class AnalyticsServiceV2 {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final DataRepository dataRepository;
    private final AttributeRepository attributeRepository;
    private final DeviceChartsRepository deviceChartsRepository;
    private final DeviceRepository deviceRepository;
    private final MongoTemplate mongoTemplate;

    // ──────────────────────────────────────────────────────────
    // Public entry point
    // ──────────────────────────────────────────────────────────

    public SensorSummaryDto query(String deviceId, AnalyticsQueryRequest req) {

        Device device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found"));

        List<Attribute> attrs = getVisibleAttributes(deviceId);
        if (attrs.isEmpty()) {
            return SensorSummaryDto.builder()
                    .deviceId(deviceId)
                    .deviceName(device.getName())
                    .sensorType(inferSensorType(device, attrs))
                    .labels(List.of())
                    .attributes(List.of())
                    .dataPoints(List.of())
                    .stats(Map.of())
                    .build();
        }

        Instant[] window = resolveWindow(req);
        Instant from = window[0];
        Instant to = window[1];

        String granularity = resolveGranularity(req, from, to);
        String sensorType = inferSensorType(device, attrs);

        List<Map<String, Object>> points = aggregate(deviceId, attrs, from, to, granularity);
        List<String> labels = points.stream()
                .map(p -> String.valueOf(p.get("dateDay")))
                .collect(Collectors.toList());

        // Aggregation (Mongo-side) gives the bucketed chart series; stats come from either the
        // lightweight aggregation or the richer single-pass calculator below.
        Map<String, AttributeStats> stats;
        SensorStatsCalculator.Result rich = null;

        if (req.isDetailed()) {
            Map<String, Double> priorAvgs = computePriorAvgs(deviceId, attrs, from.minus(Duration.between(from, to)), from);
            rich = analyze(deviceId, attrs, from, to, priorAvgs);
            stats = toDtoStats(rich);
        } else {
            stats = computeStats(deviceId, attrs, from, to);
        }

        // Derived scores for env sensors
        Integer aqiScore = null;
        String aqiLabel = null;
        if ("ENV".equals(sensorType)) {
            aqiScore = computeAirQualityScore(stats);
            aqiLabel = airQualityLabel(aqiScore);
        }

        SensorSummaryDto.SensorSummaryDtoBuilder out = SensorSummaryDto.builder()
                .deviceId(deviceId)
                .deviceName(device.getName())
                .sensorType(sensorType)
                .labels(labels)
                .attributes(attrs.stream().map(Attribute::getKey).collect(Collectors.toList()))
                .dataPoints(points)
                .stats(stats)
                .airQualityScore(aqiScore)
                .airQualityLabel(aqiLabel);

        if (rich != null) {
            out.meta(toMeta(rich, from, to, granularity, points.size()))
                    .hourlyProfile(rich.hourlyProfile())
                    .weekdayProfile(rich.weekdayProfile())
                    .anomalies(rich.anomalies().stream()
                            .map(a -> SensorSummaryDto.Anomaly.builder()
                                    .key(a.key()).at(a.at()).value(a.value())
                                    .zScore(a.zScore()).kind(a.kind()).build())
                            .collect(Collectors.toList()))
                    .correlations(rich.correlations().stream()
                            .map(c -> SensorSummaryDto.Correlation.builder()
                                    .keyA(c.keyA()).keyB(c.keyB()).r(c.r())
                                    .samples(c.samples()).strength(c.strength()).build())
                            .collect(Collectors.toList()))
                    .gaps(rich.gaps().stream()
                            .map(g -> SensorSummaryDto.Gap.builder()
                                    .start(g.start()).end(g.end()).seconds(g.seconds()).build())
                            .collect(Collectors.toList()))
                    .insights(SensorInsightsBuilder.build(sensorType, rich, from, to, req.getTariff()));
        }
        return out.build();
    }

    // ──────────────────────────────────────────────────────────
    // Extended analytics (single streaming pass over raw readings)
    // ──────────────────────────────────────────────────────────

    /**
     * Streams the window's raw readings in time order into {@link SensorStatsCalculator}.
     * Only the needed fields are projected, and memory stays bounded regardless of window size.
     */
    @SuppressWarnings("unchecked")
    private SensorStatsCalculator.Result analyze(String deviceId, List<Attribute> attrs,
                                                 Instant from, Instant to, Map<String, Double> priorAvgs) {
        List<SensorStatsCalculator.AttrSpec> specs = attrs.stream()
                .map(a -> new SensorStatsCalculator.AttrSpec(a.getKey(), a.getUnits() == null ? "" : a.getUnits()))
                .collect(Collectors.toList());
        SensorStatsCalculator calc = new SensorStatsCalculator(specs, from, to, priorAvgs);

        // Uses the plain MongoDB driver cursor (stable across Spring Data versions) so readings are
        // streamed in batches instead of being loaded into memory all at once.
        Document filter = new Document("deviceId", deviceId)
                .append("updateDate", new Document("$gte", Date.from(from)).append("$lte", Date.from(to)));
        Document projection = new Document("_id", 0).append("updateDate", 1);
        for (Attribute a : attrs) projection.append("data." + a.getKey(), 1);

        try (MongoCursor<Document> cursor = mongoTemplate.getCollection("data")
                .find(filter)
                .projection(projection)
                .sort(new Document("updateDate", 1))
                .batchSize(2000)
                .cursor()) {
            while (cursor.hasNext()) {
                Document doc = cursor.next();
                Date d = doc.get("updateDate") instanceof Date dd ? dd : null;
                if (d == null) continue;
                Object raw = doc.get("data");
                calc.accept(d.toInstant(), raw instanceof Map<?, ?> m ? (Map<String, Object>) m : null);
            }
        }
        return calc.finish();
    }

    private Map<String, AttributeStats> toDtoStats(SensorStatsCalculator.Result res) {
        Map<String, AttributeStats> out = new LinkedHashMap<>();
        res.stats().forEach((k, s) -> out.put(k, AttributeStats.builder()
                .key(s.key()).unit(s.unit())
                .current(s.current()).min(s.min()).max(s.max()).avg(s.avg()).trend(s.trend())
                .count(s.count()).first(s.first()).median(s.median()).p5(s.p5()).p95(s.p95())
                .stdDev(s.stdDev()).sum(s.sum()).delta(s.delta()).priorAvg(s.priorAvg())
                .direction(s.direction())
                .lastAt(s.lastAt()).minAt(s.minAt()).maxAt(s.maxAt())
                .peakHour(s.peakHour()).lowHour(s.lowHour())
                .threshold(s.threshold()).exceedancePct(s.exceedancePct())
                .binary(s.binary()).activePct(s.activePct()).activations(s.activations())
                .estimatedKwh(s.integratedKwh())
                .build()));
        return out;
    }

    private SensorSummaryDto.QueryMeta toMeta(SensorStatsCalculator.Result res, Instant from, Instant to,
                                              String granularity, int bucketCount) {
        Instant now = Instant.now();
        return SensorSummaryDto.QueryMeta.builder()
                .from(from).to(to)
                .granularity(granularity)
                .timezone(IST.getId())
                .bucketCount(bucketCount)
                .totalReadings(res.totalReadings())
                .firstReading(res.firstReading())
                .lastReading(res.lastReading())
                .lastSeenSecondsAgo(res.lastReading() == null ? null
                        : Math.max(0, Duration.between(res.lastReading(), now).getSeconds()))
                .medianSampleIntervalSec(res.medianIntervalSec())
                .completenessPct(res.completenessPct())
                .gapCount(res.gaps().size())
                .totalDowntimeSeconds(res.totalDowntimeSec())
                .generatedAt(now)
                .build();
    }

    // ──────────────────────────────────────────────────────────
    // Window / granularity resolution
    // ──────────────────────────────────────────────────────────

    private Instant[] resolveWindow(AnalyticsQueryRequest req) {
        Instant to = Instant.now();
        Instant from;

        if ("custom".equalsIgnoreCase(req.getRange())
                && req.getFrom() != null && req.getTo() != null) {
            from = Instant.parse(req.getFrom());
            to = Instant.parse(req.getTo());
            return new Instant[]{from, to};
        }

        from = switch (req.getRange().toLowerCase()) {
            case "hour" -> to.minus(1, ChronoUnit.HOURS);
            case "6h" -> to.minus(6, ChronoUnit.HOURS);
            case "day" -> to.minus(24, ChronoUnit.HOURS);
            case "week" -> to.minus(7, ChronoUnit.DAYS);
            case "month" -> to.minus(30, ChronoUnit.DAYS);
            case "3month" -> to.minus(90, ChronoUnit.DAYS);
            case "year" -> to.minus(365, ChronoUnit.DAYS);
            default -> to.minus(24, ChronoUnit.HOURS);
        };
        return new Instant[]{from, to};
    }

    /** Upper bound on chart points per request, so a fine resolution on a long window can't overload the UI/DB. */
    private static final int MAX_CHART_POINTS = 1500;

    private record Bin(String unit, int size, String dateFormat) {
        long seconds() {
            return switch (unit) {
                case "minute" -> size * 60L;
                case "hour" -> size * 3600L;
                default -> size * 86400L;
            };
        }
    }

    /** Parses "<N>min", "<N>h" or "<N>d" (e.g. 1min, 5min, 10min, 15min, 3h, 12h, 1d). Returns null if invalid. */
    private Bin parseBin(String g) {
        if (g == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d{1,4})(min|h|d)$").matcher(g.trim().toLowerCase());
        if (!m.matches()) return null;
        int n = Integer.parseInt(m.group(1));
        if (n < 1) return null;
        return switch (m.group(2)) {
            case "min" -> new Bin("minute", n, "%m-%d %H:%M");
            case "h" -> new Bin("hour", n, "%m-%d %H:00");
            default -> new Bin("day", n, "%Y-%m-%d");
        };
    }

    private String resolveGranularity(AnalyticsQueryRequest req, Instant from, Instant to) {
        long windowSecs = Math.max(1, Duration.between(from, to).getSeconds());

        // Explicit override: honour it if valid and it wouldn't produce an excessive number of points
        String requested = req.getGranularity();
        if (requested != null && !"auto".equalsIgnoreCase(requested)) {
            Bin b = parseBin(requested);
            if (b != null && windowSecs / b.seconds() <= MAX_CHART_POINTS) {
                return requested.trim().toLowerCase();
            }
        }

        // Auto: aim for roughly 60–250 points per chart
        long hours = Duration.ofSeconds(windowSecs).toHours();
        if (hours <= 2) return "1min";     // 1h  -> 60 points
        if (hours <= 12) return "5min";    // 6h  -> 72 points
        if (hours <= 24) return "10min";   // 24h -> 144 points
        if (hours <= 48) return "15min";   // 48h -> 192 points
        if (hours <= 168) return "1h";     // 7d  -> 168 points
        if (hours <= 720) return "3h";     // 30d -> 240 points
        if (hours <= 2160) return "12h";   // 90d -> 180 points
        return "1d";                       // 1yr -> 365 points
    }

    // ──────────────────────────────────────────────────────────
    // MongoDB aggregation pipeline
    // ──────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> aggregate(
            String deviceId,
            List<Attribute> attrs,
            Instant from,
            Instant to,
            String granularity) {

        // ── Match ──────────────────────────────────────────────
        MatchOperation match = match(
                Criteria.where("deviceId").is(deviceId)
                        .and("updateDate").gte(Date.from(from)).lte(Date.from(to))
        );

        // ── Granularity → unit / binSize / dateFormat ──────────
        Bin bin = parseBin(granularity);
        if (bin == null) bin = new Bin("day", 1, "%Y-%m-%d");
        int binSize = bin.size();
        String unit = bin.unit();
        String dateFormat = bin.dateFormat();

        // ── Stage 1: $project — dateTrunc slot + numeric cast ──
        Document projectDoc = new Document();
        projectDoc.put("slot", new Document("$dateTrunc", new Document()
                .append("date", "$updateDate")
                .append("unit", unit)
                .append("binSize", binSize)
                .append("timezone", "Asia/Kolkata")));

        for (Attribute attr : attrs) {
            projectDoc.put(attr.getKey(), new Document("$convert", new Document()
                    .append("input", "$data." + attr.getKey())
                    .append("to", "double")
                    .append("onError", null)
                    .append("onNull", null)));
        }

        AggregationOperation project1Stage = ctx -> new Document("$project", projectDoc);

        // ── Stage 2: $group — avg per attribute ───────────────
        GroupOperation group = group("slot");
        for (Attribute attr : attrs) {
            group = group.avg(attr.getKey()).as(attr.getKey());
        }

        // ── Stage 3: $sort — on _id (the slot) before renaming
        SortOperation sortOp = sort(Sort.by("_id"));

        // ── Stage 4: $project — slot → dateDay string + round ─
        ProjectionOperation project2 = project()
                .andExpression("{ $dateToString: { format: \"" + dateFormat
                        + "\", date: \"$_id\", timezone: \"Asia/Kolkata\" } }")
                .as("dateDay");

        for (Attribute attr : attrs) {
            project2 = project2
                    .and(ArithmeticOperators.Round.roundValueOf(attr.getKey()).place(2))
                    .as(attr.getKey());
        }

        // ── Assemble & run ─────────────────────────────────────
        Aggregation agg = newAggregation(
                match,
                project1Stage,   // raw $project with $dateTrunc
                group,           // $group by slot
                sortOp,          // $sort by _id before dateDay exists
                project2         // $project renames _id → dateDay
        );

        return mongoTemplate.aggregate(agg, "data", Object.class)
                .getMappedResults()
                .stream()
                .map(o -> (Map<String, Object>) o)
                .collect(Collectors.toList());
    }

    // ──────────────────────────────────────────────────────────
    // Stats computation (min/max/avg/trend per attribute)
    // ──────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private Map<String, AttributeStats> computeStats(
            String deviceId,
            List<Attribute> attrs,
            Instant from,
            Instant to) {

        MatchOperation match = match(
                Criteria.where("deviceId").is(deviceId)
                        .and("updateDate").gte(Date.from(from)).lte(Date.from(to))
        );

        ProjectionOperation project = project();
        for (Attribute attr : attrs) {
            project = project.andExpression(
                            "{ $convert: { input: \"$data." + attr.getKey()
                                    + "\", to: \"double\", onError: null, onNull: null } }")
                    .as(attr.getKey());
        }

        GroupOperation group = group(); // single group = overall window
        for (Attribute attr : attrs) {
            group = group
                    .avg(attr.getKey()).as("avg_" + attr.getKey())
                    .min(attr.getKey()).as("min_" + attr.getKey())
                    .max(attr.getKey()).as("max_" + attr.getKey())
                    .last(attr.getKey()).as("last_" + attr.getKey());
        }

        Aggregation agg = newAggregation(match, project, group);
        List<Object> results = mongoTemplate.aggregate(agg, "data", Object.class).getMappedResults();

        Map<String, AttributeStats> statsMap = new LinkedHashMap<>();
        if (results.isEmpty()) return statsMap;

        Map<String, Object> row = (Map<String, Object>) results.get(0);
        Map<String, String> unitsMap = attrs.stream()
                .collect(Collectors.toMap(Attribute::getKey, a -> a.getUnits() == null ? "" : a.getUnits()));

        // Prior window for trend
        Duration windowLen = Duration.between(from, to);
        Instant priorFrom = from.minus(windowLen);
        Instant priorTo = from;
        Map<String, Double> priorAvgs = computePriorAvgs(deviceId, attrs, priorFrom, priorTo);

        for (Attribute attr : attrs) {
            String k = attr.getKey();
            Double avg = toDouble(row.get("avg_" + k));
            Double min = toDouble(row.get("min_" + k));
            Double max = toDouble(row.get("max_" + k));
            Double last = toDouble(row.get("last_" + k));
            Double priorAvg = priorAvgs.get(k);

            Double trend = null;
            if (avg != null && priorAvg != null && priorAvg != 0) {
                trend = ((avg - priorAvg) / Math.abs(priorAvg)) * 100.0;
                trend = Math.round(trend * 10.0) / 10.0;
            }

            statsMap.put(k, AttributeStats.builder()
                    .key(k)
                    .unit(unitsMap.getOrDefault(k, ""))
                    .current(last)
                    .min(min)
                    .max(max)
                    .avg(avg)
                    .trend(trend)
                    .build());
        }
        return statsMap;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Double> computePriorAvgs(String deviceId, List<Attribute> attrs,
                                                 Instant from, Instant to) {
        MatchOperation match = match(
                Criteria.where("deviceId").is(deviceId)
                        .and("updateDate").gte(Date.from(from)).lte(Date.from(to))
        );
        ProjectionOperation project = project();
        for (Attribute attr : attrs) {
            project = project.andExpression(
                            "{ $convert: { input: \"$data." + attr.getKey()
                                    + "\", to: \"double\", onError: null, onNull: null } }")
                    .as(attr.getKey());
        }
        GroupOperation group = group();
        for (Attribute attr : attrs) {
            group = group.avg(attr.getKey()).as("avg_" + attr.getKey());
        }
        Aggregation agg = newAggregation(match, project, group);
        List<Object> results = mongoTemplate.aggregate(agg, "data", Object.class).getMappedResults();
        if (results.isEmpty()) return Map.of();

        Map<String, Object> row = (Map<String, Object>) results.get(0);
        Map<String, Double> out = new LinkedHashMap<>();
        for (Attribute attr : attrs) {
            out.put(attr.getKey(), toDouble(row.get("avg_" + attr.getKey())));
        }
        return out;
    }

    // ──────────────────────────────────────────────────────────
    // Sensor type inference
    // ──────────────────────────────────────────────────────────

    private String inferSensorType(Device device, List<Attribute> attrs) {
        Set<String> keys = attrs.stream()
                .map(a -> a.getKey().toLowerCase())
                .collect(Collectors.toSet());

        // System monitor — check before ENERGY since "percent" would false-positive
        if (keys.stream().anyMatch(k -> k.contains("cpu") || k.contains("memory")
                || k.contains("disk") || k.contains("nvme") || k.contains("uptime"))) {
            return "SYSTEM";
        }
        // Energy / battery
        if (keys.stream().anyMatch(k -> k.contains("wh") || k.contains("energy")
                || k.contains("power") || k.contains("current") || k.contains("voltage")
                || k.contains("percent") || k.contains("battery"))) {
            return "ENERGY";
        }
        // Environment air quality
        if (keys.stream().anyMatch(k -> k.contains("aqi") || k.contains("pm")
                || k.contains("co2") || k.contains("co") || k.contains("tvoc")
                || k.contains("voc") || k.contains("temp") || k.contains("humid")
                || k.contains("pressure"))) {
            return "ENV";
        }
        // Presence / PIR / radar
        if (keys.stream().anyMatch(k -> k.contains("presence") || k.contains("motion")
                || k.contains("pir") || k.contains("occupancy"))) {
            return "PRESENCE";
        }
        // Light / lux / illuminance
        if (keys.stream().anyMatch(k -> k.contains("lux") || k.contains("light")
                || k.contains("illumin") || k.contains("uv"))) {
            return "LIGHT";
        }
        return "GENERIC";
    }

    // ──────────────────────────────────────────────────────────
    // Air quality score (0 = worst, 100 = best)
    // ──────────────────────────────────────────────────────────

    private Integer computeAirQualityScore(Map<String, AttributeStats> stats) {
        Double aqi = currentOf(stats, "aqi", "AQI", "air_quality");
        Double pm25 = currentOf(stats, "pm25", "pm2_5", "pm2.5", "particulate");
        Double co2 = currentOf(stats, "co2", "CO2", "carbon");
        Double tvoc = currentOf(stats, "tvoc", "voc", "TVOC");

        if (aqi == null && pm25 == null && co2 == null && tvoc == null) return null;

        double penalty = 0;
        int weights = 0;

        if (aqi != null) {
            penalty += Math.min(aqi / 300.0, 1) * 40;
            weights += 40;
        }
        if (pm25 != null) {
            penalty += Math.min(pm25 / 250.0, 1) * 30;
            weights += 30;
        }
        if (co2 != null) {
            penalty += Math.min(co2 / 2000.0, 1) * 20;
            weights += 20;
        }
        if (tvoc != null) {
            penalty += Math.min(tvoc / 1.0, 1) * 10;
            weights += 10;
        }

        if (weights == 0) return null;
        double scaled = (penalty / weights) * 100; // normalised 0-100 penalty
        return (int) Math.max(0, Math.min(100, Math.round(100 - scaled)));
    }

    private String airQualityLabel(Integer score) {
        if (score == null) return null;
        if (score >= 90) return "EXCELLENT";
        if (score >= 70) return "GOOD";
        if (score >= 50) return "MODERATE";
        if (score >= 30) return "POOR";
        return "HAZARDOUS";
    }

    // ──────────────────────────────────────────────────────────
    // Helpers
    // ──────────────────────────────────────────────────────────

    private List<Attribute> getVisibleAttributes(String deviceId) {
        var charts = deviceChartsRepository.findByDeviceId(deviceId);
        var allAttrs = attributeRepository.findByDeviceId(deviceId);

        // If chart config exists, filter by it
        if (!charts.isEmpty()) {
            return allAttrs.stream()
                    .filter(a -> charts.stream()
                            .anyMatch(c -> c.getAttributeKey().equals(a.getKey()) && c.isShowChart()))
                    .collect(Collectors.toList());
        }

        // Fallback: show all numeric DATA attributes (exclude ACTION, INFO, AUX status strings)
        return allAttrs.stream()
                .filter(a -> a.getType() != null
                        && a.getType().startsWith("DATA")
                        && !a.getType().contains("AUX")
                        && !a.getType().contains("INFO")
                        && a.getVisible())
                .collect(Collectors.toList());
    }

    private Double toDouble(Object val) {
        if (val == null) return null;
        try {
            return Double.parseDouble(val.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Double currentOf(Map<String, AttributeStats> stats, String... candidates) {
        for (String c : candidates) {
            // case-insensitive search
            for (var entry : stats.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(c) && entry.getValue().getCurrent() != null) {
                    return entry.getValue().getCurrent();
                }
            }
        }
        return null;
    }
}