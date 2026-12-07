package dev.yamc.mcp.recipe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * Finds recipes of the same type that the same items can be used for: the player can only get one of them. Uses no
 * Minecraft classes.
 */
public final class ConflictFinder {
    private ConflictFinder() {}

    /**
     * One way to use a recipe. A recipe whose last ingredient can repeat has one for each count, all with its id.
     *
     * @param <I> an item
     * @param <K> a recipe id: each pair is found once, with the lower id first
     */
    public interface Candidate<I, K extends Comparable<K>> {
        K id();

        String type();

        Overlap<I> items();

        /** Whether a pair with this one is wanted (the other one may still be). */
        boolean wanted();
    }

    /** Two recipes, the lower id first, and items that both can be used with. */
    public record Conflict<C, I>(C a, C b, List<I> example) {}

    /** @param cut whether the search stopped at the limit, so there are more */
    public record Result<C, I>(List<Conflict<C, I>> found, boolean cut) {}

    /** Recipes of one type with the same number of ingredients that accept an item: only those can conflict over it. */
    private record Key<I>(String type, int ingredients, I item) {}

    private record Pair<K>(K a, K b) {}

    /**
     * @param sameResult pairs that make the same thing are no conflict
     * @param max        stop after this many
     * @throws InterruptedException when the thread is interrupted (the client cancelled the call)
     */
    public static <I, K extends Comparable<K>, C extends Candidate<I, K>> Result<C, I> find(
            List<C> candidates, BiPredicate<C, C> sameResult, int max) throws InterruptedException {
        Map<Key<I>, List<C>> byItem = new HashMap<>();
        for (C c : candidates) {
            Set<I> accepted = new HashSet<>();
            c.items().slots().forEach(accepted::addAll);
            for (I i : accepted) byItem.computeIfAbsent(key(c, i), k -> new ArrayList<>()).add(c);
        }
        List<Conflict<C, I>> found = new ArrayList<>();
        Set<Pair<K>> pairs = new HashSet<>(); // recipes with several candidates can be found more than once
        for (C c : candidates) {
            Set<C> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            // Anything that overlaps has to share an item of every ingredient, so looking at the narrowest is enough.
            Set<I> narrowest = c.items().slots().stream().filter(s -> !s.isEmpty()).min(Comparator.comparingInt(Set::size)).orElseThrow();
            for (I i : narrowest) {
                for (C other : byItem.get(key(c, i))) {
                    // Each pair once, and not a recipe with itself.
                    if (c.id().compareTo(other.id()) >= 0 || !seen.add(other)) continue;
                    if (!c.wanted() && !other.wanted() || sameResult.test(c, other)) continue;
                    List<I> example = c.items().with(other.items());
                    if (example == null || !pairs.add(new Pair<>(c.id(), other.id()))) continue;
                    if (found.size() >= max) return new Result<>(found, true);
                    found.add(new Conflict<>(c, other, example));
                }
                if (Thread.interrupted()) throw new InterruptedException();
            }
        }
        return new Result<>(found, false);
    }

    private static <I> Key<I> key(Candidate<I, ?> c, I item) {
        return new Key<>(c.type(), c.items().ingredientCount(), item);
    }
}
