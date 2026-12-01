package dev.automata.automata.mcp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConversionsTest {

    @Test
    void percentToWled() {
        assertEquals(0, UnitConversions.percentToWled(0));
        assertEquals(128, UnitConversions.percentToWled(50));
        assertEquals(255, UnitConversions.percentToWled(100));
        assertEquals(255, UnitConversions.percentToWled(150));
        assertEquals(0, UnitConversions.percentToWled(-5));
    }

    @Test
    void wledToPercent() {
        assertEquals(100, UnitConversions.wledToPercent(255));
        assertEquals(50, UnitConversions.wledToPercent(128));
        assertEquals(0, UnitConversions.wledToPercent(0));
    }

    @Test
    void colorNames() {
        assertEquals("#FF0000", ColorNames.toHex("Red").orElseThrow());
        assertEquals("#FFB46B", ColorNames.toHex("the warm white").orElseThrow());
        assertEquals("#00FF7F", ColorNames.toHex("#00ff7f").orElseThrow());
        assertEquals("#00FF7F", ColorNames.toHex("00ff7f").orElseThrow());
        assertTrue(ColorNames.toHex("plaid").isEmpty());
        assertEquals("red", ColorNames.describe("#ff0000"));
        assertEquals("#123456", ColorNames.describe("#123456"));
        assertTrue(ColorNames.unknownColorError("plaid").startsWith("ERROR: unknown color 'plaid'"));
    }

    @Test
    void tokenCheck() {
        assertTrue(McpTokenCheck.isAuthorized("Bearer s3cret", "s3cret"));
        assertTrue(McpTokenCheck.isAuthorized("bearer s3cret", "s3cret"));
        assertFalse(McpTokenCheck.isAuthorized("Bearer wrong", "s3cret"));
        assertFalse(McpTokenCheck.isAuthorized("s3cret", "s3cret"));
        assertFalse(McpTokenCheck.isAuthorized(null, "s3cret"));
        assertFalse(McpTokenCheck.isAuthorized("Bearer ", "s3cret"));
        assertFalse(McpTokenCheck.isAuthorized("Bearer x", ""));
    }
}
