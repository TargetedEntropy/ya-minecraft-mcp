package dev.yamc.mcp.planning;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemLedgerTest {
    private static Need<String> need(int amount, boolean kept, String... options) {
        return new Need<>(List.of(options), List.of(options), amount, kept);
    }

    @Test
    void borrowingAgainAndAgainUsesAnOwnedItemOnce() {
        ItemLedger<String> l = new ItemLedger<>(Map.of("circuit", 3));
        for (int i = 0; i < 5; i++) l.giveBack("circuit", l.take("circuit", 1));
        assertEquals(Map.of("circuit", 1), l.usedOwned());
        l.take("circuit", 1);
        l.take("circuit", 1);
        assertEquals(Map.of("circuit", 2), l.usedOwned());
    }

    @Test
    void itemsAreGivenBackToWhereTheyCameFrom() {
        ItemLedger<String> l = new ItemLedger<>(Map.of("a", 1));
        l.addMade("a", 1);
        l.addExpected("a", 1);
        ItemLedger.Taken taken = l.take("a", 5);
        assertEquals(new ItemLedger.Taken(1, 0, 1, 1), taken);
        assertEquals(0, l.available("a"));
        l.giveBack("a", taken);
        assertEquals(new ItemLedger.Taken(0, 0, 1, 1), l.take("a", 2)); // the player's own last
    }

    @Test
    void storedItemsAreTakenAfterThePlayersOwnAndCountedApart() {
        ItemLedger<String> l = new ItemLedger<>(Map.of("a", 2), Map.of("a", 5, "b", 1));
        assertEquals(7, l.available("a"));
        assertEquals(new ItemLedger.Taken(2, 1, 0, 0), l.take("a", 3));
        ItemLedger.Taken tool = l.take("b", 1);
        l.giveBack("b", tool);
        l.giveBack("b", l.take("b", 1));
        assertEquals(Map.of("a", 2), l.usedOwned());
        assertEquals(Map.of("a", 1, "b", 1), l.usedStored());
    }

    @Test
    void takingEverythingIsAllOrNothing() {
        ItemLedger<String> l = new ItemLedger<>(Map.of("a", 2, "b", 1, "tool", 1));
        assertFalse(l.takeAll(List.of(need(1, false, "a"), need(1, false, "c")), 1));
        assertEquals(Map.of(), l.usedOwned());
        ItemLedger<String> withStored = new ItemLedger<>(Map.of(), Map.of("s", 1));
        assertTrue(withStored.takeAll(List.of(need(1, false, "s")), 1));
        assertEquals(Map.of("s", 1), withStored.usedStored());
        assertTrue(l.covers(List.of(need(1, false, "a")), 2));
        assertEquals(2, l.available("a"));
        // The one that can only be b chooses first, and the tool is needed once.
        assertTrue(l.takeAll(List.of(need(1, false, "b", "a"), need(1, false, "b"), need(1, true, "tool")), 1));
        assertEquals(1, l.available("a"));
        assertEquals(0, l.available("b"));
        assertEquals(1, l.available("tool"));
        assertFalse(new ItemLedger<>(Map.of("a", 1)).takeAll(List.of(need(1, true, "a"), need(1, false, "a")), 1));
    }
}
