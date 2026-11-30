package dev.yamc.mcp.util;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChangeTest {
    @Test
    void findsWhatChangedAppearedAndWentAway() {
        assertEquals(List.of(new Change<>("a", 1, 2), new Change<>("gone", 5, null), new Change<>("new", null, 7)),
                Change.between(Map.of("a", 1, "same", 3, "gone", 5), Map.of("a", 2, "same", 3, "new", 7), Integer::equals));
    }

    /** Like an item whose durability changed: its text is the same, but it is not. */
    @Test
    void valuesAreComparedNotTheirText() {
        record Item(int damage) {
            @Override
            public String toString() {
                return "1 pickaxe";
            }
        }
        assertEquals(1, Change.between(Map.of("hand", new Item(0)), Map.of("hand", new Item(1)), Item::equals).size());
    }
}
