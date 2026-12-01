package dev.automata.automata.mcp;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StatusFormatterTest {

    private static Map<String, Object> envData() {
        Map<String, Object> d = new HashMap<>();
        d.put("ch2oStatus", "Good");
        d.put("pm10count", 103);
        d.put("last_seen", 1.795031137337E12);
        d.put("co2", 541);
        d.put("displayOnOff", true);
        d.put("ch2o", 2);
        d.put("lux", "-2.00");
        d.put("s_temp", "32.04");
        d.put("button", 1);
        d.put("pm1", 154);
        d.put("tvocStatus", "Moderate");
        d.put("co2Status", "Good");
        return d;
    }

    @Test
    void envSensorSentence() {
        String s = StatusFormatter.format("Env Sensor", "SENSOR", "online", 180L, envData());
        assertEquals("Env Sensor, online, updated 3 minutes ago: temperature 32.0 C, CO2 541 ppm (Good), PM1 154, "
                + "PM10 103, TVOC Moderate, formaldehyde 2 (Good), light -2 lux.", s);
        assertFalse(s.contains("last_seen"));
        assertFalse(s.contains("button"));
    }

    @Test
    void unknownKeysAreIncludedButCapped() {
        Map<String, Object> d = new HashMap<>();
        for (int i = 0; i < 200; i++) d.put("custom" + i, "value" + i);
        String s = StatusFormatter.format("X", "SENSOR", "online", null, d);
        assertTrue(s.length() <= StatusFormatter.MAX_CHARS);
        assertTrue(s.endsWith("."));
    }

    @Test
    void wledReportsPowerPercentColor() {
        Map<String, Object> d = new HashMap<>();
        d.put("onOff", true);
        d.put("bright", 255);
        d.put("color1", "#FF0000");
        d.put("presets", 3);
        d.put("device_id", "abc");
        assertEquals("Light Strip, online, updated just now: on, brightness 100 percent, color red.",
                StatusFormatter.format("Light Strip", "WLED", "online", 5L, d));
    }

    @Test
    void emptyData() {
        assertEquals("Fan, offline: no readings yet.", StatusFormatter.format("Fan", "FAN", "offline", null, Map.of()));
    }

    @Test
    void ageAndLastSeenMilliseconds() {
        assertEquals("just now", AttributeLabels.formatAge(10));
        assertEquals("1 minute ago", AttributeLabels.formatAge(60));
        assertEquals("2 hours ago", AttributeLabels.formatAge(7200));
        assertEquals(180L, AttributeLabels.ageSeconds(1_000_000_000_000.0, 1_000_000_180_000L).orElseThrow());
        assertEquals(60L, AttributeLabels.ageSeconds(1_000_000_000L, 1_000_000_060_000L).orElseThrow());
    }

    @Test
    void historyStatsAndSentence() {
        var s = HistoryStats.compute(List.of(31.9, 32.0, 32.1)).orElseThrow();
        assertEquals(31.9, s.min());
        assertEquals(32.1, s.max());
        assertEquals(32.1, s.now());
        assertEquals(32.0, s.avg(), 1e-9);
        var label = AttributeLabels.forKey("s_temp").orElseThrow();
        assertEquals("Env Sensor temperature, last hour: min 31.9, average 32.0, max 32.1, now 32.1 C.",
                HistoryStats.format("Env Sensor", "temperature", 1, s, label));
        assertTrue(HistoryStats.compute(List.of()).isEmpty());
    }

    @Test
    void spokenAttributeResolvesToExistingKey() {
        var keys = envData().keySet();
        assertEquals("s_temp", AttributeLabels.resolveKey("temperature", keys).orElseThrow());
        assertEquals("co2", AttributeLabels.resolveKey("CO2", keys).orElseThrow());
        assertEquals("pm10count", AttributeLabels.resolveKey("pm 10", keys).orElseThrow());
        assertTrue(AttributeLabels.resolveKey("humidity", keys).isEmpty());
    }
}
