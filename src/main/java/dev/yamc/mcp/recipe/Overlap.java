package dev.yamc.mcp.recipe;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Whether the same items can be used for two recipes. A slot is the set of items it accepts; an empty set is an empty
 * cell of a shaped recipe. Uses no Minecraft classes.
 *
 * @param width 0 when the order of the slots does not matter
 */
public record Overlap<T>(List<Set<T>> slots, int width) {

    public int ingredientCount() {
        return (int) slots.stream().filter(s -> !s.isEmpty()).count();
    }

    /** Items that can be used for both recipes, one for each ingredient of this one, or null if there are none. */
    @Nullable
    public List<T> with(Overlap<T> other) {
        if (ingredientCount() != other.ingredientCount()) return null;
        if (width == 0 || other.width == 0) return anyOrder(filled(slots), filled(other.slots));
        if (width != other.width || slots.size() != other.slots.size()) return null;
        List<T> same = inOrder(slots, other.slots);
        return same != null ? same : inOrder(slots, other.mirrored()); // the game accepts shaped recipes mirrored too
    }

    private static <T> List<Set<T>> filled(List<Set<T>> slots) {
        return slots.stream().filter(s -> !s.isEmpty()).toList();
    }

    private List<Set<T>> mirrored() {
        List<Set<T>> out = new ArrayList<>(slots.size());
        for (int i = 0; i < slots.size(); i++) out.add(slots.get(i / width * width + width - 1 - i % width));
        return out;
    }

    @Nullable
    private static <T> List<T> inOrder(List<Set<T>> a, List<Set<T>> b) {
        List<T> items = new ArrayList<>();
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i).isEmpty() != b.get(i).isEmpty()) return null;
            if (a.get(i).isEmpty()) continue;
            T shared = shared(a.get(i), b.get(i));
            if (shared == null) return null;
            items.add(shared);
        }
        return items;
    }

    /** Pairs each slot of a with a different slot of b that shares an item with it. */
    @Nullable
    private static <T> List<T> anyOrder(List<Set<T>> a, List<Set<T>> b) {
        int n = a.size();
        int[] slotOfB = new int[n]; // the slot of a that each slot of b is paired with, or -1
        Arrays.fill(slotOfB, -1);
        for (int i = 0; i < n; i++) if (!pair(i, a, b, slotOfB, new boolean[n])) return null;
        List<T> items = new ArrayList<>(Collections.nCopies(n, null));
        for (int j = 0; j < n; j++) items.set(slotOfB[j], shared(a.get(slotOfB[j]), b.get(j)));
        return items;
    }

    private static <T> boolean pair(int i, List<Set<T>> a, List<Set<T>> b, int[] slotOfB, boolean[] tried) {
        for (int j = 0; j < b.size(); j++) {
            if (tried[j] || shared(a.get(i), b.get(j)) == null) continue;
            tried[j] = true;
            if (slotOfB[j] < 0 || pair(slotOfB[j], a, b, slotOfB, tried)) {
                slotOfB[j] = i;
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static <T> T shared(Set<T> a, Set<T> b) {
        Set<T> small = a.size() <= b.size() ? a : b, large = small == a ? b : a;
        for (T t : small) if (large.contains(t)) return t;
        return null;
    }
}
