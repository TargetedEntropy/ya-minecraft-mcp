package dev.yamc.mcp.util;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.BiPredicate;

/**
 * A named value that differs between two states. Uses no Minecraft classes.
 *
 * @param before null if it was not there
 * @param after  null if it is not there any more
 */
public record Change<T>(String name, @Nullable T before, @Nullable T after) {

    /** What differs between two states, by name. Neither may hold null values. */
    public static <T> List<Change<T>> between(Map<String, ? extends T> before, Map<String, ? extends T> after, BiPredicate<T, T> same) {
        TreeSet<String> names = new TreeSet<>(before.keySet());
        names.addAll(after.keySet());
        List<Change<T>> out = new ArrayList<>();
        for (String name : names) {
            T was = before.get(name), is = after.get(name);
            if (was == null || is == null || !same.test(was, is)) out.add(new Change<>(name, was, is));
        }
        return out;
    }
}
