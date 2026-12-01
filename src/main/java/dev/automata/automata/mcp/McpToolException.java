package dev.automata.automata.mcp;

/** A user-level failure. The message is already speakable and starts with "ERROR: ". */
public class McpToolException extends RuntimeException {
    public McpToolException(String message) {
        super(message.startsWith("ERROR") ? message : "ERROR: " + message);
    }
}
