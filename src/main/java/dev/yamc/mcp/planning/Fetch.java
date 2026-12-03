package dev.yamc.mcp.planning;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Which containers to take stored items from. Uses no Minecraft classes. */
public final class Fetch {
    private Fetch() {}

    /** A container to go to, and what to take from it. */
    public record Visit<C, T>(C container, Map<T, Integer> take) {}

    /**
     * Takes each item from the first containers that hold it, so the ones preferred most are visited, and the others only
     * for what they still have to add.
     *
     * @param containers in the order to prefer them, e.g. nearest first
     * @return the containers to visit, in that order
     */
    public static <C, T> List<Visit<C, T>> plan(Map<T, Integer> needed, List<C> containers, Function<C, Map<T, Integer>> contents) {
        Map<T, Integer> left = new HashMap<>(needed);
        List<Visit<C, T>> visits = new ArrayList<>();
        for (C c : containers) {
            Map<T, Integer> take = new LinkedHashMap<>();
            contents.apply(c).forEach((item, held) -> {
                int n = Math.min(held, left.getOrDefault(item, 0));
                if (n <= 0) return;
                take.put(item, n);
                left.merge(item, -n, Integer::sum);
            });
            if (!take.isEmpty()) visits.add(new Visit<>(c, take));
        }
        return visits;
    }
}
