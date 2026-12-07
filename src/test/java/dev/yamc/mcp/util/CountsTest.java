package dev.yamc.mcp.util;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CountsTest {
    @Test
    void largestFirstAndTiesInKeyOrder() {
        Map<String, Integer> m = Map.of("b", 2, "a", 2, "c", 5, "d", 1);
        assertEquals(List.of("c", "a", "b"), Counts.top(m, 3).stream().map(Map.Entry::getKey).toList());
        assertEquals(List.of("c"), Counts.top(Map.of("c", 9L, "x", 1L), 1).stream().map(Map.Entry::getKey).toList());
    }
}
