package dev.automata.automata.mcp;

import dev.automata.automata.automation_engine.AutomationService;
import dev.automata.automata.model.Data;
import dev.automata.automata.model.Device;
import dev.automata.automata.model.Status;
import dev.automata.automata.repository.DataRepository;
import dev.automata.automata.service.MainService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static dev.automata.automata.mcp.ToolSupport.cap;
import static dev.automata.automata.mcp.ToolSupport.safe;

/**
 * Voice-friendly, name-based device tools. See MCP_TOOLS_SPEC.md.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceTools {

    private final MainService mainService;
    private final AutomationService automationService;
    private final DeviceResolver deviceResolver;
    private final WledCatalog wledCatalog;
    private final DataRepository dataRepository;

    // ── read tools ──────────────────────────────────────────────────────────

    @Tool(description = "List all devices with name, type and online status.")
    public List<Map<String, Object>> listDevices() {
        log.info("DeviceTools: listDevices");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Device d : mainService.getAllDevice()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", d.getName());
            m.put("type", d.getType());
            m.put("deviceId", d.getId());
            m.put("status", DeviceResolver.statusWord(d.getStatus()));
            out.add(m);
        }
        return out;
    }

    @Tool(description = "Get the current readings of one device as a short sentence with units and age.")
    public String getDeviceStatus(
            @ToolParam(description = "Device name, e.g. 'env sensor'") String deviceName) {
        log.info("DeviceTools: getDeviceStatus device=[{}]", deviceName);
        return safe("getDeviceStatus", () -> {
            Device d = deviceResolver.require(deviceName);
            Data last = mainService.getLastFullData(d.getId());
            Map<String, Object> data = last == null || last.getData() == null ? Map.of() : last.getData();
            Long age = AttributeLabels.ageSeconds(data.get("last_seen"), System.currentTimeMillis())
                    .orElseGet(() -> last != null && last.getTimestamp() != null
                            ? Math.max(0, System.currentTimeMillis() / 1000 - last.getTimestamp()) : null);
            return cap(StatusFormatter.format(d.getName(), d.getType(),
                    DeviceResolver.statusWord(d.getStatus()), age, data));
        });
    }

    @Tool(description = "Get min, average, max and latest of one reading over the last hours, e.g. temperature.")
    public String getDeviceHistory(
            @ToolParam(description = "Device name, e.g. 'env sensor'") String deviceName,
            @ToolParam(description = "Reading name, e.g. 'temperature' or 'co2'") String attribute,
            @ToolParam(description = "Hours back, 1 to 72") Integer hoursBack) {
        log.info("DeviceTools: getDeviceHistory device=[{}] attribute=[{}] hours=[{}]", deviceName, attribute, hoursBack);
        return safe("getDeviceHistory", () -> {
            Device d = deviceResolver.require(deviceName);
            int hours = UnitConversions.clamp(hoursBack == null ? 1 : hoursBack, 1, 72);
            Instant now = Instant.now();
            List<Data> rows = new ArrayList<>(dataRepository.findByDeviceIdAndUpdateDateBetween(
                    d.getId(), now.minus(Duration.ofHours(hours)), now));
            rows.removeIf(r -> r.getData() == null || r.getUpdateDate() == null);
            if (rows.isEmpty()) return "ERROR: no history for " + d.getName() + " in the last "
                    + (hours == 1 ? "hour" : hours + " hours") + ".";
            rows.sort(Comparator.comparing(Data::getUpdateDate));
            java.util.Set<String> keys = new java.util.HashSet<>();
            rows.forEach(r -> keys.addAll(r.getData().keySet()));
            Optional<String> key = AttributeLabels.resolveKey(attribute, keys);
            if (key.isEmpty()) return "ERROR: " + d.getName() + " has no reading called '" + attribute + "'.";
            List<Double> values = new ArrayList<>();
            for (Data r : rows) AttributeLabels.number(r.getData().get(key.get())).ifPresent(values::add);
            var label = AttributeLabels.forKey(key.get());
            String shown = label.map(AttributeLabels.Label::label).orElse(key.get());
            return HistoryStats.compute(values)
                    .map(s -> cap(HistoryStats.format(d.getName(), shown, hours, s, label.orElse(null))))
                    .orElse("ERROR: '" + attribute + "' is not a number on " + d.getName() + ".");
        });
    }

    @Tool(description = "One-line summary of the home: online count, offline devices, lights on, air quality.")
    public String getHomeStatus() {
        log.info("DeviceTools: getHomeStatus");
        return safe("getHomeStatus", () -> {
            List<Device> all = mainService.getAllDevice();
            long online = all.stream().filter(d -> d.getStatus() == Status.ONLINE).count();
            List<String> offline = all.stream().filter(d -> d.getStatus() == Status.OFFLINE).map(Device::getName).toList();
            List<String> on = all.stream().filter(d -> d.getLastData() != null && d.getStatus() != Status.OFFLINE
                    && StatusFormatter.isTrue(d.getLastData().get("onOff"))).map(Device::getName).toList();
            StringBuilder sb = new StringBuilder(all.size() + " devices, " + online + " online.");
            if (!offline.isEmpty()) sb.append(" Offline: ").append(String.join(", ", offline)).append('.');
            if (!on.isEmpty()) sb.append(" On: ").append(String.join(", ", on)).append('.');
            List<String> air = new ArrayList<>();
            for (Device d : all) {
                if (d.getLastData() == null) continue;
                if (d.getLastData().get("co2Status") != null) air.add("CO2 " + d.getLastData().get("co2Status"));
                if (d.getLastData().get("tvocStatus") != null) air.add("TVOC " + d.getLastData().get("tvocStatus"));
            }
            if (!air.isEmpty()) sb.append(" Air quality: ").append(String.join(", ", air)).append('.');
            return cap(sb.toString());
        });
    }

    // ── typed control tools ─────────────────────────────────────────────────

    @Tool(description = "Turn a device on or off.")
    public String setPower(
            @ToolParam(description = "Device name, e.g. 'light strip'") String deviceName,
            @ToolParam(description = "true for on, false for off") Boolean on) {
        log.info("DeviceTools: setPower device=[{}] on=[{}]", deviceName, on);
        return safe("setPower", () -> {
            if (on == null) throw new McpToolException("ERROR: say whether to turn it on or off.");
            Device d = deviceResolver.requireOnline(deviceName);
            if (isWled(d)) send(d, "onOff", on.toString());
            else send(d, "power", on ? "1" : "0");
            return "Sent: " + d.getName() + " turn " + (on ? "on" : "off") + ".";
        });
    }

    @Tool(description = "Set brightness of a light as a percentage.")
    public String setBrightness(
            @ToolParam(description = "Device name, e.g. 'light strip'") String deviceName,
            @ToolParam(description = "Brightness percent, 0 to 100") Integer percent) {
        log.info("DeviceTools: setBrightness device=[{}] percent=[{}]", deviceName, percent);
        return safe("setBrightness", () -> {
            if (percent == null || percent < 0 || percent > 100)
                throw new McpToolException("ERROR: brightness must be between 0 and 100 percent.");
            Device d = deviceResolver.requireOnline(deviceName);
            if (isWled(d)) send(d, "bright", String.valueOf(UnitConversions.percentToWled(percent)));
            else send(d, "brightness", String.valueOf(percent));
            return "Sent: " + d.getName() + " brightness " + percent + " percent.";
        });
    }

    @Tool(description = "Set the color of a WLED light by name or hex.")
    public String setColor(
            @ToolParam(description = "Device name, e.g. 'light strip'") String deviceName,
            @ToolParam(description = "Color name like 'red' or 'warm white', or #RRGGBB") String color) {
        log.info("DeviceTools: setColor device=[{}] color=[{}]", deviceName, color);
        return safe("setColor", () -> {
            String hex = ColorNames.toHex(color).orElseThrow(() -> new McpToolException(ColorNames.unknownColorError(color)));
            Device d = deviceResolver.requireOnline(deviceName);
            if (!isWled(d)) throw new McpToolException("ERROR: " + d.getName() + " does not support color.");
            send(d, "color1", hex);
            return "Sent: " + d.getName() + " color " + ColorNames.describe(hex) + ".";
        });
    }

    @Tool(description = "Start a WLED effect (animation) by name, e.g. breathe, rainbow, blink.")
    public String setWledEffect(
            @ToolParam(description = "Device name, e.g. 'light strip'") String deviceName,
            @ToolParam(description = "Effect name, e.g. 'breathe'") String effect) {
        log.info("DeviceTools: setWledEffect device=[{}] effect=[{}]", deviceName, effect);
        return safe("setWledEffect", () -> {
            Device d = requireWled(deviceName);
            WledCatalog.Names names = wledCatalog.effects(d);
            int idx = pick("effect", effect, names.names());
            send(d, "effect", String.valueOf(idx));
            return "Sent: " + d.getName() + " effect " + names.names().get(idx)
                    + (names.isDefaultList() ? " (default effect list)." : ".");
        });
    }

    @Tool(description = "Start a saved WLED preset (not an effect) by name or number.")
    public String setWledPreset(
            @ToolParam(description = "Device name, e.g. 'light strip'") String deviceName,
            @ToolParam(description = "Saved preset name or number, e.g. 'movie night' or '3'") String preset) {
        log.info("DeviceTools: setWledPreset device=[{}] preset=[{}]", deviceName, preset);
        return safe("setWledPreset", () -> {
            Device d = requireWled(deviceName);
            String p = preset == null ? "" : preset.trim();
            if (p.matches("\\d{1,3}")) {
                send(d, "preset", p);
                return "Sent: " + d.getName() + " preset " + p + ".";
            }
            WledCatalog.Names names = wledCatalog.presets(d);
            if (names.names().isEmpty())
                throw new McpToolException("ERROR: cannot read preset names from " + d.getName() + ". Use a preset number.");
            int idx = pick("preset", p, names.names());
            send(d, "preset", String.valueOf(idx));
            return "Sent: " + d.getName() + " preset " + names.names().get(idx) + ".";
        });
    }

    @Tool(description = "Set fan speed from 0 (off) to 5.")
    public String setFanSpeed(
            @ToolParam(description = "Device name, e.g. 'fan'") String deviceName,
            @ToolParam(description = "Speed, 0 to 5") Integer speed) {
        log.info("DeviceTools: setFanSpeed device=[{}] speed=[{}]", deviceName, speed);
        return safe("setFanSpeed", () -> {
            if (speed == null || speed < 0 || speed > 5) throw new McpToolException("ERROR: fan speed must be 0 to 5.");
            Device d = deviceResolver.requireOnline(deviceName);
            send(d, "speed", String.valueOf(speed));
            return "Sent: " + d.getName() + " fan speed " + speed + ".";
        });
    }

    // ── escape hatch + legacy tools (hide from voice with HIDE_TOOLS) ───────

    @Tool(description = "Advanced: send a raw key and value to a device. Prefer the typed tools.")
    public String sendDeviceCommand(
            @ToolParam(description = "Device name") String deviceName,
            @ToolParam(description = "Attribute key, e.g. 'power'") String key,
            @ToolParam(description = "Value, e.g. '1'") String value) {
        log.info("DeviceTools: sendDeviceCommand device=[{}] key=[{}] value=[{}]", deviceName, key, value);
        return safe("sendDeviceCommand", () -> {
            if (key == null || key.isBlank()) throw new McpToolException("ERROR: missing key.");
            Device d = deviceResolver.requireOnline(deviceName);
            send(d, key, value);
            return "Sent: " + d.getName() + " " + key + " = " + value + ".";
        });
    }

    @Tool(description = "Legacy: get a device by ID with all attributes and last data.")
    public Device getDeviceById(@ToolParam(description = "The unique device ID") String deviceId) {
        log.info("DeviceTools: getDeviceById deviceId [{}]", deviceId);
        return mainService.getDevice(deviceId);
    }

    @Tool(description = "Legacy: get raw data of a device by ID.")
    public Data getDeviceData(@ToolParam(description = "The unique device ID") String deviceId) {
        log.info("DeviceTools: getDeviceData deviceId [{}]", deviceId);
        return mainService.getLastFullData(deviceId);
    }

    @Tool(description = "Legacy: send a raw WLED key and value by device ID.")
    public String sendWledCommand(
            @ToolParam(description = "The WLED device ID") String deviceId,
            @ToolParam(description = "Key, e.g. 'bright'") String key,
            @ToolParam(description = "Value, e.g. '128'") String value) {
        log.info("DeviceTools: sendWledCommand deviceId [{}] key [{}] value [{}]", deviceId, key, value);
        Map<String, Object> payload = new HashMap<>();
        payload.put("key", key);
        payload.put(key, value);
        payload.put("deviceId", deviceId);
        return automationService.handleAction(deviceId, payload, "WLED", "mcp", "AI");
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    static boolean isWled(Device d) {
        return "WLED".equalsIgnoreCase(d.getType());
    }

    private Device requireWled(String deviceName) {
        Device d = deviceResolver.requireOnline(deviceName);
        if (!isWled(d)) throw new McpToolException("ERROR: " + d.getName() + " is not a WLED light.");
        return d;
    }

    private static int pick(String what, String spoken, List<String> names) {
        return switch (WledCatalog.match(spoken, names)) {
            case NameMatcher.Found<Integer> f -> f.item();
            case NameMatcher.Ambiguous<Integer> a -> throw new McpToolException("ERROR: several " + what + "s match '"
                    + spoken + "': " + String.join(", ", a.items().stream().map(names::get).limit(10).toList()) + ".");
            case NameMatcher.NotFound<Integer> n -> throw new McpToolException("ERROR: no " + what + " called '"
                    + spoken + "'. Some options: "
                    + String.join(", ", n.suggestions().stream().limit(10).toList()) + ".");
        };
    }

    /**
     * Dispatch like the old tools did, but fail honestly when the backend reports a problem.
     */
    private void send(Device d, String key, String value) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("key", key);
        payload.put(key, value);
        if (!isWled(d)) payload.put("direct", true);
        payload.put("deviceId", d.getId());
        String res = automationService.handleAction(d.getId(), payload, d.getType(), "mcp", "AI");
        if (res == null || "Error".equals(res) || "Not found".equals(res)) {
            throw new McpToolException("ERROR: " + d.getName() + " did not accept the command.");
        }
    }
}
