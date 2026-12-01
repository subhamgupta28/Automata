package dev.automata.automata.mcp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Bearer token comparison. Pure Java; never logs the token. */
public final class McpTokenCheck {
    private McpTokenCheck() {
    }

    public static boolean isAuthorized(String authorizationHeader, String expectedToken) {
        if (expectedToken == null || expectedToken.isBlank() || authorizationHeader == null) return false;
        String h = authorizationHeader.trim();
        if (h.length() < 8 || !h.regionMatches(true, 0, "Bearer ", 0, 7)) return false;
        String presented = h.substring(7).trim();
        return MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8),
                expectedToken.getBytes(StandardCharsets.UTF_8));
    }
}
