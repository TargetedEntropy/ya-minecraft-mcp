package dev.yamc.mcp.planning;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FetchTest {
    private static final Map<String, Map<String, Integer>> CHESTS = Map.of(
            "near", Map.of("iron", 3, "coal", 9),
            "middle", Map.of("gold", 4),
            "far", Map.of("iron", 64, "gold", 1));

    private static List<Fetch.Visit<String, String>> fetch(Map<String, Integer> needed) {
        return Fetch.plan(needed, List.of("near", "middle", "far"), CHESTS::get);
    }

    @Test
    void thePreferredContainersGiveWhatTheyHaveAndTheOthersTheRest() {
        assertEquals(List.of(new Fetch.Visit<>("near", Map.of("iron", 3)), new Fetch.Visit<>("far", Map.of("iron", 7))),
                fetch(Map.of("iron", 10)));
    }

    @Test
    void containersWithNothingNeededAreNotVisited() {
        assertEquals(List.of(new Fetch.Visit<>("middle", Map.of("gold", 2))), fetch(Map.of("gold", 2)));
        assertEquals(List.of(), fetch(Map.of()));
    }
}
