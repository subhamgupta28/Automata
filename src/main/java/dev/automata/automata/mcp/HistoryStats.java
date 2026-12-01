package dev.automata.automata.mcp;

import java.util.List;
import java.util.Optional;

/** Min / average / max / latest over a series of readings. Pure Java. */
public final class HistoryStats {

    public record Stats(double min, double avg, double max, double now, int count) {
    }

    private HistoryStats() {
    }

    /** @param valuesOldestFirst chronological readings */
    public static Optional<Stats> compute(List<Double> valuesOldestFirst) {
        if (valuesOldestFirst == null || valuesOldestFirst.isEmpty()) return Optional.empty();
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE, sum = 0;
        for (double v : valuesOldestFirst) {
            min = Math.min(min, v);
            max = Math.max(max, v);
            sum += v;
        }
        return Optional.of(new Stats(min, sum / valuesOldestFirst.size(), max,
                valuesOldestFirst.get(valuesOldestFirst.size() - 1), valuesOldestFirst.size()));
    }

    public static String format(String device, String attrLabel, int hoursBack, Stats s, AttributeLabels.Label l) {
        int dec = l == null ? -1 : l.decimals();
        String unit = l == null || l.unit().isEmpty() ? "" : " " + l.unit();
        return device + " " + attrLabel + ", last " + (hoursBack == 1 ? "hour" : hoursBack + " hours") + ": min "
                + AttributeLabels.formatNumber(s.min(), dec) + ", average " + AttributeLabels.formatNumber(s.avg(), dec)
                + ", max " + AttributeLabels.formatNumber(s.max(), dec) + ", now "
                + AttributeLabels.formatNumber(s.now(), dec) + unit + ".";
    }
}
