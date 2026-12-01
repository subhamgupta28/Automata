package dev.automata.automata.mcp;

import dev.automata.automata.model.Device;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Effect and preset names for a WLED device.
 *
 * <p>The backend talks to WLED over MQTT, so it is not guaranteed to reach the strip over HTTP.
 * We try {@code http://<accessUrl>/json/eff} and {@code /presets.json} (2 s timeout, cached 1 h) and
 * fall back to a bundled stock effect list; presets have no fallback (only numeric ids work then).
 */
@Slf4j
@Component
public class WledCatalog {

    public record Names(List<String> names, boolean isDefaultList) {
    }

    private record Cached(Names names, long at) {
    }

    private static final long TTL_MS = 3_600_000L;

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final boolean httpLookup;
    private final Map<String, Cached> effects = new ConcurrentHashMap<>();
    private final Map<String, Cached> presets = new ConcurrentHashMap<>();
    private volatile List<String> bundled;

    public WledCatalog(@Value("${automata.mcp.wled.http-lookup:true}") boolean httpLookup) {
        this.httpLookup = httpLookup;
    }

    public Names effects(Device d) {
        Cached c = effects.get(d.getId());
        if (c != null && System.currentTimeMillis() - c.at < TTL_MS) return c.names;
        List<String> live = httpLookup ? fetchArray(d, "/json/eff") : null;
        Names n = live != null && !live.isEmpty() ? new Names(live, false) : new Names(bundledEffects(), true);
        effects.put(d.getId(), new Cached(n, System.currentTimeMillis()));
        return n;
    }

    /** Index = preset id; unnamed slots are "" (id 0 is ignored). Empty list when unreachable. */
    public Names presets(Device d) {
        Cached c = presets.get(d.getId());
        if (c != null && System.currentTimeMillis() - c.at < TTL_MS) return c.names;
        Names n = new Names(httpLookup ? fetchPresets(d) : List.of(), false);
        if (!n.names.isEmpty()) presets.put(d.getId(), new Cached(n, System.currentTimeMillis()));
        return n;
    }

    private List<String> bundledEffects() {
        List<String> b = bundled;
        if (b == null) {
            try (InputStream in = getClass().getResourceAsStream("/wled-effects.json")) {
                JsonNode root = mapper.readTree(in);
                b = new ArrayList<>();
                for (JsonNode n : root) b.add(n.asText());
            } catch (Exception e) {
                log.error("WledCatalog: cannot read bundled wled-effects.json", e);
                b = List.of();
            }
            bundled = b;
        }
        return b;
    }

    private List<String> fetchArray(Device d, String path) {
        JsonNode root = get(d, path);
        if (root == null || !root.isArray()) return null;
        List<String> out = new ArrayList<>();
        for (JsonNode n : root) out.add(n.asText());
        return out;
    }

    private List<String> fetchPresets(Device d) {
        JsonNode root = get(d, "/presets.json");
        if (root == null || !root.isObject()) return List.of();
        int max = 0;
        for (String k : root.propertyNames()) {
            try {
                max = Math.max(max, Integer.parseInt(k));
            } catch (NumberFormatException ignored) {
            }
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i <= max; i++) {
            JsonNode p = root.get(String.valueOf(i));
            out.add(i == 0 || p == null ? "" : p.path("n").asText(""));
        }
        return out;
    }

    private JsonNode get(Device d, String path) {
        String base = d.getAccessUrl();
        if (base == null || base.isBlank()) return null;
        try {
            if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(base + path))
                    .timeout(Duration.ofSeconds(2)).GET().build(), HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200 ? mapper.readTree(r.body()) : null;
        } catch (Exception e) {
            log.debug("WledCatalog: {}{} unreachable: {}", base, path, e.toString());
            return null;
        }
    }

    /** Name to index, or the closest options. */
    public static NameMatcher.Result<Integer> match(String spoken, List<String> names) {
        return NameMatcher.matchIndex(spoken, names);
    }
}
