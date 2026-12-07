package dev.yamc.mcp.util;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Counts kept in a map. Uses no Minecraft classes. */
public final class Counts {
    private Counts() {}

    /** The n largest counts, largest first; equal counts in key order, so results do not change from call to call. */
    public static <K extends Comparable<? super K>, N extends Number> List<Map.Entry<K, N>> top(Map<K, N> counts, int n) {
        Comparator<Map.Entry<K, N>> byCount = Comparator.comparingLong(e -> e.getValue().longValue());
        return counts.entrySet().stream().sorted(byCount.reversed().thenComparing(Map.Entry::getKey)).limit(n).toList();
    }
}
