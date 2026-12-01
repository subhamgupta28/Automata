package dev.automata.automata.service.analytics;

import dev.automata.automata.service.analytics.SensorStatsCalculator.AttrSpec;
import dev.automata.automata.service.analytics.SensorStatsCalculator.AttrStats;
import dev.automata.automata.service.analytics.SensorStatsCalculator.Result;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class SensorStatsCalculatorTest {

    private static Instant from;
    private static Instant to;
    private static Result res;
    private static long fed;

    /** 24h of 1/min readings with a 2h outage, one temp spike, 100 W constant power, alternating motion. */
    @BeforeAll
    static void feed() {
        to = Instant.now();
        from = to.minus(Duration.ofHours(24));
        var specs = List.of(new AttrSpec("temp", "C"), new AttrSpec("humidity", "%"),
                new AttrSpec("power", "W"), new AttrSpec("motion", ""), new AttrSpec("co2", "ppm"));
        var calc = new SensorStatsCalculator(specs, from, to, Map.of("temp", 20.0));
        Random r = new Random(1);
        int i = 0;
        for (Instant t = from; t.isBefore(to.minusSeconds(60)); t = t.plusSeconds(60)) {
            if (t.isAfter(from.plus(Duration.ofHours(10))) && t.isBefore(from.plus(Duration.ofHours(12)))) continue;
            double temp = 22 + r.nextGaussian() * 0.3;
            if (i == 500) temp = 40;
            double hum = 80 - 2 * (temp - 22) + r.nextGaussian() * 0.1;
            Map<String, Object> d = new HashMap<>();
            d.put("temp", temp);
            d.put("humidity", String.valueOf(hum)); // string values must be coerced
            d.put("power", 100);
            d.put("motion", (i / 60) % 2 == 0 ? 1 : 0);
            d.put("co2", 1200);
            calc.accept(t, d);
            i++;
        }
        fed = i;
        res = calc.finish();
    }

    @Test
    void basicStats() {
        AttrStats temp = res.stats().get("temp");
        assertEquals(fed, res.totalReadings());
        assertEquals(22.0, temp.avg(), 0.2);
        assertEquals(22.0, temp.median(), 0.2);
        assertEquals(40.0, temp.max());
        assertEquals("UP", temp.direction());   // vs prior avg of 20
    }

    @Test
    void detectsSpikeAndGap() {
        assertTrue(res.anomalies().stream().anyMatch(a -> a.key().equals("temp") && a.value() == 40.0 && a.kind().equals("SPIKE")));
        assertEquals(1, res.gaps().size());
        assertTrue(res.gaps().get(0).seconds() >= 7200);
        assertEquals(60.0, res.medianIntervalSec());
        assertTrue(res.completenessPct() > 85 && res.completenessPct() < 100);
    }

    @Test
    void integratesEnergyAndBinaryAttributes() {
        double expectedKwh = 0.1 * (fed - 1) / 60.0;
        assertEquals(expectedKwh, res.stats().get("power").integratedKwh(), 0.1);
        AttrStats motion = res.stats().get("motion");
        assertTrue(motion.binary());
        assertEquals(50.0, motion.activePct(), 5.0);
        assertTrue(motion.activations() > 5);
        assertEquals(100.0, res.stats().get("co2").exceedancePct());
    }

    @Test
    void findsCorrelationsAndProfiles() {
        assertTrue(res.correlations().stream().anyMatch(c ->
                c.keyA().equals("temp") && c.keyB().equals("humidity") && c.r() < -0.9));
        assertEquals(24, res.hourlyProfile().size());
        assertEquals(7, res.weekdayProfile().size());
    }

    @Test
    void insightsBuilderProducesEnergyAndEnvSections() {
        var energy = SensorInsightsBuilder.build("ENERGY", res, from, to, 8.0);
        assertTrue(energy.containsKey("totalEstimatedKwh"));
        var env = SensorInsightsBuilder.build("ENV", res, from, to, null);
        assertTrue(env.containsKey("comfort"));
        assertTrue(env.containsKey("currentCategories"));
    }

    @Test
    void emptyWindowIsSafe() {
        var empty = new SensorStatsCalculator(List.of(new AttrSpec("temp", "C")), from, to, null).finish();
        assertEquals(0, empty.totalReadings());
        assertEquals(0, empty.stats().get("temp").count());
        assertTrue(empty.hourlyProfile().isEmpty());
        assertTrue(SensorInsightsBuilder.build("ENV", empty, from, to, null).isEmpty());
    }
}
