package dev.yamc.mcp.debug;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LangCheckTest {
    @Test
    void argumentsAreNumberedAsTheGameDoes() {
        assertEquals(List.of(1, 2), LangCheck.arguments("%s has %s"));
        assertEquals(List.of(1, 2), LangCheck.arguments("%2$s by %1$s"));
        assertEquals(List.of(), LangCheck.arguments("100%% sure"));
        assertEquals(List.of(1), LangCheck.arguments("%1$s and %1$s again"));
    }

    @Test
    void onlyPercentSAndDoublePercentAreSupported() {
        assertFalse(LangCheck.badFormat("%s, %2$s and 50%%"));
        assertTrue(LangCheck.badFormat("%x items"));
        assertTrue(LangCheck.badFormat("ends with %"));
        assertFalse(LangCheck.badFormat("% off"));  // not a format at all: the game shows it as written
    }

    @Test
    void numberFormatsAreRewrittenAsTheGameLoadsThem() {
        assertEquals("%s items, %2$s left, %s%%", LangCheck.loaded("%d items, %2$d left, %.1f%%"));
        Map<String, String> en = Map.of("level", "Level %s", "two", "%s of %s");
        LangCheck.Result r = LangCheck.compare("de_de", en, Map.of("level", "Stufe %d", "two", "%2$d"));
        assertEquals(List.of(), r.badFormat());
        assertEquals(List.of(new LangCheck.Mismatch("two", List.of(1, 2), List.of(2))), r.arguments());
    }

    @Test
    void aBlankTranslationIsOnlyReportedAsEmpty() {
        LangCheck.Result r = LangCheck.compare("de_de", Map.of("b", "%s ate %s"), Map.of("b", ""));
        assertEquals(List.of("b"), r.empty());
        assertEquals(List.of(), r.arguments());
    }

    @Test
    void comparesKeysTextAndArguments() {
        Map<String, String> en = Map.of("a", "Apple", "b", "%s ate %s", "c", "Cherry", "d", "Date");
        Map<String, String> de = Map.of("a", "Apfel", "b", "%2$s wurde von %1$s gegessen", "c", " ", "x", "Alt",
                "d", "%s Dattel");
        LangCheck.Result r = LangCheck.compare("de_de", en, de);
        assertEquals(List.of(), r.missing());
        assertEquals(List.of("x"), r.extra());
        assertEquals(List.of("c"), r.empty());
        assertEquals(List.of(new LangCheck.Mismatch("d", List.of(), List.of(1))), r.arguments());
        assertEquals(5, r.keys());
        assertFalse(r.clean());
    }

    @Test
    void missingKeysAndBadFormatsAreListedInKeyOrder() {
        Map<String, String> en = Map.of("z", "Z", "a", "A %s", "m", "M");
        LangCheck.Result r = LangCheck.compare("fr_fr", en, Map.of("a", "A %x"));
        assertEquals(List.of("m", "z"), r.missing());
        assertEquals(List.of("a"), r.badFormat());
        assertEquals(List.of(), r.arguments());  // a bad format is reported once, not also as a mismatch
    }

    @Test
    void aLanguageMatchingTheReferenceIsClean() {
        Map<String, String> en = Map.of("a", "A %s");
        assertTrue(LangCheck.compare("en_gb", en, Map.of("a", "Ay %s")).clean());
    }
}
