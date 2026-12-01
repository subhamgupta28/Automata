package dev.automata.automata.mcp;

import dev.automata.automata.automation_engine.AutomationService;
import dev.automata.automata.model.Automation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.automata.automata.mcp.ToolSupport.safe;

@Slf4j
@Service
@RequiredArgsConstructor
public class AutomationTools {

    private final AutomationService automationService;
    private final AutomationResolver automationResolver;

    @Tool(description = "List automation names and whether each is enabled.")
    public List<Map<String, Object>> listAutomations() {
        log.info("AutomationTools: listAutomations");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Automation a : automationService.findAll()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", a.getName());
            m.put("automationId", a.getId());
            m.put("enabled", Boolean.TRUE.equals(a.getIsEnabled()));
            out.add(m);
        }
        return out;
    }

    @Tool(description = "Enable or disable an automation by name.")
    public String setAutomationEnabled(
            @ToolParam(description = "Automation name, e.g. 'light on'") String automationName,
            @ToolParam(description = "true to enable, false to disable") Boolean enabled) {
        log.info("AutomationTools: setAutomationEnabled automation=[{}] enabled=[{}]", automationName, enabled);
        return safe("setAutomationEnabled", () -> {
            if (enabled == null) throw new McpToolException("ERROR: say whether to enable or disable it.");
            Automation a = automationResolver.require(automationName);
            // disableAutomation(id, enabled) assigns the flag as-is (isEnabled = enabled); not inverted.
            automationService.disableAutomation(a.getId(), enabled);
            // verify by reading back: the method returns "success" even for unknown ids
            boolean actual = automationService.findAll().stream().filter(x -> a.getId().equals(x.getId()))
                    .findFirst().map(x -> Boolean.TRUE.equals(x.getIsEnabled())).orElse(!enabled);
            if (actual != enabled)
                throw new McpToolException("ERROR: could not change automation '" + a.getName() + "'.");
            return "Automation '" + a.getName() + "' " + (enabled ? "enabled." : "disabled.");
        });
    }

    @Tool(description = "Run an automation now by name.")
    public String triggerAutomation(
            @ToolParam(description = "Automation name, e.g. 'light on'") String automationName) {

        return safe("triggerAutomation", () -> {
            Automation a = automationResolver.require(automationName);
            if (!Boolean.TRUE.equals(a.getIsEnabled()))
                throw new McpToolException("ERROR: automation '" + a.getName() + "' is disabled.");
            if (a.getTrigger() == null || a.getTrigger().getDeviceId() == null)
                throw new McpToolException("ERROR: automation '" + a.getName() + "' has no trigger device.");
            String deviceId = a.getTrigger().getDeviceId();


            // Payload shaped like a real trigger event, plus a value for every condition's triggerKey
            // that satisfies it (otherwise: "key 'x' missing from payload").
            List<TriggerPayloadBuilder.Spec> specs = new ArrayList<>();
            if (a.getConditions() != null) {
                for (Automation.Condition c : a.getConditions()) {
                    specs.add(new TriggerPayloadBuilder.Spec(c.getCondition(), c.getTriggerKey(), c.getValue(),
                            c.getAbove(), c.getBelow(), Boolean.TRUE.equals(c.getIsExact()), c.getDeviceId()));
                }
            }
            var built = TriggerPayloadBuilder.build(specs);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("device_id", deviceId);
            payload.put("last_seen", System.currentTimeMillis());
            if (a.getTrigger().getKey() != null) payload.put("key", a.getTrigger().getKey());
            if (a.getTrigger().getValue() != null) payload.put("value", a.getTrigger().getValue());
            payload.putAll(built.payload());
            log.info("AutomationTools: triggerAutomation automation=[{}] payload=[{}]", a.getName(), payload);

            automationService.triggerNow(a.getId(), deviceId, payload, "mcp");
            String note = built.unsatisfiable() > 0
                    ? " Note: " + built.unsatisfiable() + " condition(s) depend on time or other devices, so it may not fire."
                    : built.conflicts() > 0 ? " Note: its conditions conflict, so it may not fire." : "";
            return "Ran automation '" + a.getName() + "'." + note;
        });
    }
}
