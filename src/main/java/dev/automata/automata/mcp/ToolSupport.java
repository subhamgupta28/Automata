package dev.automata.automata.mcp;

import lombok.extern.slf4j.Slf4j;

import java.util.function.Supplier;

/** Turns user-level failures into "ERROR: ..." strings instead of exceptions. */
@Slf4j
final class ToolSupport {
    private ToolSupport() {
    }

    static String safe(String tool, Supplier<String> body) {
        try {
            return body.get();
        } catch (McpToolException e) {
            return e.getMessage();
        } catch (Exception e) {
            log.error("MCP tool {} failed", tool, e);
            return "ERROR: " + tool + " failed. Try again.";
        }
    }

    /** Results are capped around 600 chars so a 4B model with a small context can read them. */
    static String cap(String s) {
        return s.length() <= 600 ? s : s.substring(0, 597) + "...";
    }
}
