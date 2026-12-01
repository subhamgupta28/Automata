package dev.automata.automata.mcp;

import dev.automata.automata.model.Device;
import dev.automata.automata.model.Status;
import dev.automata.automata.service.MainService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** Resolves a spoken device name to a {@link Device}. */
@Component
public class DeviceResolver {

    private final MainService mainService;
    private final Map<String, List<String>> aliases;
    private final boolean rejectOffline;

    public DeviceResolver(MainService mainService,
                          @Value("${automata.mcp.device-aliases:}") String aliasConfig,
                          @Value("${automata.mcp.reject-offline:true}") boolean rejectOffline) {
        this.mainService = mainService;
        this.aliases = NameMatcher.parseAliases(aliasConfig);
        this.rejectOffline = rejectOffline;
    }

    public NameMatcher.Result<Device> resolve(String spoken) {
        return NameMatcher.match(spoken, mainService.getAllDevice(), Device::getName,
                d -> aliases.getOrDefault(NameMatcher.normalize(d.getName()), List.of()));
    }

    /** Resolve or throw an {@link McpToolException} carrying the speakable error. */
    public Device require(String spoken) {
        return unwrap(resolve(spoken), spoken);
    }

    /** Like {@link #require} but also refuses offline devices (for commands, not for status reads). */
    public Device requireOnline(String spoken) {
        Device d = require(spoken);
        if (rejectOffline && d.getStatus() == Status.OFFLINE) {
            throw new McpToolException("ERROR: " + d.getName() + " is offline.");
        }
        return d;
    }

    static Device unwrap(NameMatcher.Result<Device> r, String spoken) {
        return switch (r) {
            case NameMatcher.Found<Device> f -> f.item();
            case NameMatcher.Ambiguous<Device> a -> throw new McpToolException("ERROR: " + a.items().size()
                    + " devices match '" + spoken + "': "
                    + String.join(", ", a.items().stream().map(Device::getName).toList())
                    + ". Ask the user which one.");
            case NameMatcher.NotFound<Device> n -> throw new McpToolException("ERROR: no device called '" + spoken
                    + "'. Known devices: " + String.join(", ", n.suggestions().stream().limit(12).toList()) + ".");
        };
    }

    public static String statusWord(Status s) {
        return s == null ? "unknown" : s.name().toLowerCase();
    }
}
