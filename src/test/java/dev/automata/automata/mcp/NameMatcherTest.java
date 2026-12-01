package dev.automata.automata.mcp;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NameMatcherTest {

    private static final List<String> DEVICES = List.of("Light Strip", "Ring Light", "Env Sensor", "Fan");
    private static final Map<String, List<String>> ALIASES = Map.of("ring light", List.of("ring lite", "rink light"));

    private NameMatcher.Result<String> m(String spoken) {
        return NameMatcher.match(spoken, DEVICES, n -> n, n -> ALIASES.getOrDefault(NameMatcher.normalize(n), List.of()));
    }

    private String found(String spoken) {
        return assertInstanceOf(NameMatcher.Found.class, m(spoken)).item().toString();
    }

    @Test
    void exactIgnoresCaseFillerAndPunctuation() {
        assertEquals("Light Strip", found("light strip"));
        assertEquals("Light Strip", found("The Light-Strip, please"));
        assertEquals("Env Sensor", found("my env sensor"));
    }

    @Test
    void exactAlias() {
        assertEquals("Ring Light", found("rink light"));
    }

    @Test
    void containsEitherWay() {
        assertEquals("Env Sensor", found("sensor"));
        assertEquals("Fan", found("bedroom fan"));
    }

    @Test
    void tokenOverlapIsOrderInsensitive() {
        assertEquals("Light Strip", found("strip light"));
    }

    @Test
    void fuzzyMisheardName() {
        assertEquals("Ring Light", found("ring right"));
        assertEquals("Env Sensor", found("env sensr"));
    }

    @Test
    void ambiguousNeverGuesses() {
        var r = assertInstanceOf(NameMatcher.Ambiguous.class, m("light"));
        assertEquals(2, r.items().size());
    }

    @Test
    void notFoundListsKnownNames() {
        var r = assertInstanceOf(NameMatcher.NotFound.class, m("toaster"));
        assertEquals(4, r.suggestions().size());
        assertTrue(r.suggestions().contains("Fan"));
    }

    @Test
    void blankInputIsNotFound() {
        assertInstanceOf(NameMatcher.NotFound.class, m("  "));
        assertInstanceOf(NameMatcher.NotFound.class, m(null));
    }

    @Test
    void indexMatchingForEffects() {
        List<String> effects = List.of("Solid", "Blink", "Breathe", "Wipe", "Rainbow", "Rainbow Runner");
        assertEquals(2, assertInstanceOf(NameMatcher.Found.class, NameMatcher.matchIndex("breathe", effects)).item());
        assertEquals(4, assertInstanceOf(NameMatcher.Found.class, NameMatcher.matchIndex("rainbow", effects)).item());
        assertInstanceOf(NameMatcher.NotFound.class, NameMatcher.matchIndex("disco inferno", effects));
    }

    @Test
    void parsesAliasConfig() {
        var a = NameMatcher.parseAliases("Ring Light=ring right|ring lite; light strip=strip ; bad ;=x");
        assertEquals(List.of("ring right", "ring lite"), a.get("ring light"));
        assertEquals(List.of("strip"), a.get("light strip"));
        assertEquals(2, a.size());
    }

    @Test
    void levenshtein() {
        assertEquals(1, NameMatcher.distance("ring light", "ring right"));
        assertEquals(3, NameMatcher.distance("kitten", "sitting"));
    }
}
