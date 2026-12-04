package dev.yamc.mcp.planning;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The cheapest order to put books on an item in an anvil. Each use of an anvil costs the repair costs of both sides plus
 * what the right side's enchantments are worth, and leaves twice the larger repair cost plus one. A step that costs 40
 * levels or more is "Too Expensive!" in survival. Uses no Minecraft classes.
 */
public final class AnvilPlanner {
    private AnvilPlanner() {}

    public static final int TOO_EXPENSIVE = 40;
    /** Every way to group the books is tried, which takes 3^n steps. */
    public static final int MAX_BOOKS = 10;

    /**
     * A book with one enchantment.
     *
     * @param value the levels it adds to a step when it is on the right: its level times what the enchantment costs on a book
     */
    public record Book<E>(E enchantment, int value) {}

    /**
     * One use of the anvil.
     *
     * @param ontoItem whether the left side is the item (else it is a book)
     * @param left     the enchantments from the books already on the left side
     * @param right    the enchantments of the book on the right
     */
    public record Step<E>(boolean ontoItem, List<E> left, List<E> right, int cost) {}

    public record Plan<E>(List<Step<E>> steps, int totalCost, int finalRepairCost) {}

    /** What a set of books (or the item with them) became, and how. */
    private record Made(int cost, int repair, int mask, boolean item, @Nullable Made left, @Nullable Made right, int stepCost) {}

    /** The cheapest plan, or null if every order has a step that is too expensive. */
    @Nullable
    public static <E> Plan<E> plan(int itemRepairCost, List<Book<E>> books) {
        int n = books.size();
        if (n > MAX_BOOKS) throw new IllegalArgumentException("at most " + MAX_BOOKS + " books");
        int full = (1 << n) - 1;
        int[] value = new int[full + 1];
        for (int mask = 1; mask <= full; mask++) value[mask] = value[mask & (mask - 1)] + books.get(Integer.numberOfTrailingZeros(mask)).value();

        List<Map<Integer, Made>> book = new ArrayList<>(), item = new ArrayList<>();
        for (int mask = 0; mask <= full; mask++) {
            book.add(new HashMap<>());
            item.add(new HashMap<>());
        }
        for (int i = 0; i < n; i++) book.get(1 << i).put(0, new Made(0, 0, 1 << i, false, null, null, 0));
        item.get(0).put(itemRepairCost, new Made(0, itemRepairCost, 0, true, null, null, 0));
        for (int mask = 1; mask <= full; mask++) {
            for (int right = mask; right > 0; right = (right - 1) & mask) {
                int left = mask ^ right;
                if (left != 0) combine(book.get(left), book.get(right), value[right], book.get(mask), mask, false);
                combine(item.get(left), book.get(right), value[right], item.get(mask), mask, true);
            }
        }
        Made best = null;
        for (Made m : item.get(full).values())
            if (best == null || m.cost < best.cost || m.cost == best.cost && m.repair < best.repair) best = m;
        if (best == null) return null;
        List<Step<E>> steps = new ArrayList<>();
        steps(best, books, steps);
        return new Plan<>(steps, best.cost, best.repair);
    }

    /** Puts each side of the left on each of the right, keeping the cheapest result for each repair cost. */
    private static void combine(Map<Integer, Made> lefts, Map<Integer, Made> rights, int rightValue, Map<Integer, Made> into, int mask, boolean item) {
        for (Made l : lefts.values())
            for (Made r : rights.values()) {
                int step = l.repair + r.repair + rightValue;
                if (step >= TOO_EXPENSIVE) continue;
                int repair = 2 * Math.max(l.repair, r.repair) + 1, cost = l.cost + r.cost + step;
                Made old = into.get(repair);
                if (old == null || cost < old.cost) into.put(repair, new Made(cost, repair, mask, item, l, r, step));
            }
    }

    private static <E> void steps(Made m, List<Book<E>> books, List<Step<E>> out) {
        if (m.left == null || m.right == null) return;
        steps(m.left, books, out);
        steps(m.right, books, out);
        out.add(new Step<>(m.item, enchantments(m.left.mask, books), enchantments(m.right.mask, books), m.stepCost));
    }

    private static <E> List<E> enchantments(int mask, List<Book<E>> books) {
        List<E> out = new ArrayList<>();
        for (int i = 0; i < books.size(); i++) if ((mask & 1 << i) != 0) out.add(books.get(i).enchantment());
        return out;
    }
}
