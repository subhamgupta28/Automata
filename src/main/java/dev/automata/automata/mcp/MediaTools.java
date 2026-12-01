package dev.automata.automata.mcp;

import dev.automata.automata.model.Device;
import dev.automata.automata.modules.Spotify;
import dev.automata.automata.modules.SpotifyService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Service;

import java.util.Map;

import static dev.automata.automata.mcp.ToolSupport.safe;

/**
 * Spotify control. Calls the Spotify module directly: the "direct" dispatch path in
 * AutomationService only publishes MQTT/WebSocket and never reaches Spotify, so the old
 * guess of deviceType=MEDIA key=play reported "Direct action sent" without doing anything.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaTools {

    public enum MediaAction {PLAY, PAUSE, NEXT, PREVIOUS}

    private final DeviceResolver deviceResolver;
    private final SpotifyService spotifyService;

    @Tool(description = "Play, pause, skip or go back on the music player.")
    public String mediaControl(
            @ToolParam(description = "Media device name, e.g. 'spotify'") String deviceName,
            @ToolParam(description = "PLAY, PAUSE, NEXT or PREVIOUS") MediaAction action) {
        log.info("MediaTools: mediaControl device=[{}] action=[{}]", deviceName, action);
        return safe("mediaControl", () -> {
            if (action == null) throw new McpToolException("ERROR: say play, pause, next or previous.");
            Device d = requireMedia(deviceName);
            String key = action.name().toLowerCase();
            run(Map.of(key, ""));
            return "Sent: " + d.getName() + " " + key + ".";
        });
    }

    @Tool(description = "Set the music volume as a percentage.")
    public String setVolume(
            @ToolParam(description = "Media device name, e.g. 'spotify'") String deviceName,
            @ToolParam(description = "Volume percent, 0 to 100") Integer percent) {
        log.info("MediaTools: setVolume device=[{}] percent=[{}]", deviceName, percent);
        return safe("setVolume", () -> {
            if (percent == null || percent < 0 || percent > 100)
                throw new McpToolException("ERROR: volume must be between 0 and 100 percent.");
            Device d = requireMedia(deviceName);
            run(Map.of("volume", percent));
            return "Sent: " + d.getName() + " volume " + percent + " percent.";
        });
    }

    private Device requireMedia(String deviceName) {
        Device d = deviceResolver.require(deviceName);
        if (!"MEDIA".equalsIgnoreCase(d.getType()))
            throw new McpToolException("ERROR: " + d.getName() + " is not a music player.");
        return d;
    }

    private void run(Map<String, Object> input) {
        Spotify spotify = new Spotify(spotifyService, null);
        if (!spotify.isAuthenticated()) throw new McpToolException("ERROR: Spotify is not logged in.");
        if (!"success".equals(spotify.handleAction(new java.util.HashMap<>(input))))
            throw new McpToolException("ERROR: Spotify did not accept the command. Is a player open?");
    }
}
