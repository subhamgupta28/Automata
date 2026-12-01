package dev.automata.automata.mcp;

import dev.automata.automata.automation_engine.AutomationService;
import dev.automata.automata.model.Automation;
import org.springframework.stereotype.Component;

import java.util.List;

/** Resolves a spoken automation name to an {@link Automation}. */
@Component
public class AutomationResolver {

    private final AutomationService automationService;

    public AutomationResolver(AutomationService automationService) {
        this.automationService = automationService;
    }

    public NameMatcher.Result<Automation> resolve(String spoken) {
        return NameMatcher.match(spoken, automationService.findAll(), Automation::getName, a -> List.of());
    }

    public Automation require(String spoken) {
        return switch (resolve(spoken)) {
            case NameMatcher.Found<Automation> f -> f.item();
            case NameMatcher.Ambiguous<Automation> a -> throw new McpToolException("ERROR: " + a.items().size()
                    + " automations match '" + spoken + "': "
                    + String.join(", ", a.items().stream().map(Automation::getName).toList())
                    + ". Ask the user which one.");
            case NameMatcher.NotFound<Automation> n -> throw new McpToolException("ERROR: no automation called '"
                    + spoken + "'. Known automations: "
                    + String.join(", ", n.suggestions().stream().limit(12).toList()) + ".");
        };
    }
}
