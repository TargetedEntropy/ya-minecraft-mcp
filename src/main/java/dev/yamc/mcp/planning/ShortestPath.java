package dev.yamc.mcp.planning;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/** The fewest steps from one state to another, such as brewing a potion from water. Uses no Minecraft classes. */
public final class ShortestPath {
    private ShortestPath() {}

    /** A way from one state to the next. */
    public record Edge<S, E>(S from, E by, S to) {}

    /**
     * Searches breadth first, so the first way found has the fewest steps; among those, the ways each state gives first.
     *
     * @param maxStates stops looking after this many states
     * @return the steps in order (empty if start is the goal), or null if there is no way
     */
    @Nullable
    public static <S, E> List<Edge<S, E>> find(S start, Function<S, List<Edge<S, E>>> next, Predicate<S> goal, int maxStates) {
        Map<S, Edge<S, E>> cameBy = new HashMap<>();
        ArrayDeque<S> queue = new ArrayDeque<>(List.of(start));
        int seen = 1;
        while (!queue.isEmpty()) {
            S s = queue.poll();
            if (goal.test(s)) return path(start, s, cameBy);
            for (Edge<S, E> e : next.apply(s)) {
                if (e.to.equals(start) || cameBy.containsKey(e.to)) continue;
                cameBy.put(e.to, e);
                if (++seen > maxStates) return null;
                queue.add(e.to);
            }
        }
        return null;
    }

    private static <S, E> List<Edge<S, E>> path(S start, S end, Map<S, Edge<S, E>> cameBy) {
        List<Edge<S, E>> out = new ArrayList<>();
        for (S s = end; !s.equals(start); s = cameBy.get(s).from) out.add(cameBy.get(s));
        Collections.reverse(out);
        return out;
    }
}
