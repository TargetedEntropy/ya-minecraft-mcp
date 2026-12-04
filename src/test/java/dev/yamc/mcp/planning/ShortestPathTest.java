package dev.yamc.mcp.planning;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ShortestPathTest {
    /** Water brews to awkward with wart, awkward to swiftness with sugar, swiftness to strong with glowstone; water to mundane with sugar. */
    private static final Map<String, List<ShortestPath.Edge<String, String>>> BREWS = Map.of(
            "water", List.of(new ShortestPath.Edge<>("water", "sugar", "mundane"), new ShortestPath.Edge<>("water", "wart", "awkward")),
            "awkward", List.of(new ShortestPath.Edge<>("awkward", "sugar", "swiftness")),
            "swiftness", List.of(new ShortestPath.Edge<>("swiftness", "glowstone", "strong_swiftness"),
                    new ShortestPath.Edge<>("swiftness", "redstone", "long_swiftness")),
            "long_swiftness", List.of(new ShortestPath.Edge<>("long_swiftness", "glowstone", "strong_swiftness")));

    private static List<String> by(String goal) {
        var path = ShortestPath.find("water", s -> BREWS.getOrDefault(s, List.of()), goal::equals, 100);
        return path == null ? null : path.stream().map(ShortestPath.Edge::by).toList();
    }

    @Test
    void findsTheFewestSteps() {
        assertEquals(List.of("wart", "sugar", "glowstone"), by("strong_swiftness"));
        assertEquals(List.of(), by("water"));
    }

    @Test
    void anUnreachableGoalOrTooManyStatesIsNull() {
        assertNull(by("healing"));
        assertNull(ShortestPath.find("water", s -> BREWS.getOrDefault(s, List.of()), "strong_swiftness"::equals, 3));
    }
}
