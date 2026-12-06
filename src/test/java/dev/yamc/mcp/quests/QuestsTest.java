package dev.yamc.mcp.quests;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuestsTest {
    @Test
    void versionsCompareByTheirNumbers() {
        assertTrue(Quests.atLeast("2101.1.19", "2101.1.19"));
        assertTrue(Quests.atLeast("2101.1.39", "2101.1.19"));
        assertFalse(Quests.atLeast("2101.1.9", "2101.1.19"));
        assertFalse(Quests.atLeast("2101.1.18", "2101.1.19"));
        assertTrue(Quests.atLeast("26.1.2.10", "26.1.2.1"));
        assertTrue(Quests.atLeast("2111.1.5+build.7", "2111.1.0"));
        assertFalse(Quests.atLeast("2101.1", "2101.1.19"));
    }

    @Test
    void theMinimumIsForThisMinecraftVersion() {
        assertTrue(Quests.atLeast(Quests.MINIMUM, "1"));
    }
}
