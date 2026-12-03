package dev.yamc.mcp.planning;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The items a plan can use, by where they come from: owned by the player, stored in containers the player has seen, made
 * by earlier steps, or expected (missing, so the player has to get them, but there for later steps once they are no longer
 * in use). Uses no Minecraft classes.
 */
public final class ItemLedger<T> {
    private final Pool<T> owned;
    private final Pool<T> stored;
    private final Map<T, Integer> made;
    private final Map<T, Integer> expected;

    public ItemLedger(Map<T, Integer> owned) {
        this(owned, Map.of());
    }

    public ItemLedger(Map<T, Integer> owned, Map<T, Integer> stored) {
        this(new Pool<>(owned), new Pool<>(stored), Map.of(), Map.of());
    }

    private ItemLedger(Pool<T> owned, Pool<T> stored, Map<T, Integer> made, Map<T, Integer> expected) {
        this.owned = owned;
        this.stored = stored;
        this.made = new HashMap<>(made);
        this.expected = new HashMap<>(expected);
    }

    private ItemLedger<T> copy() {
        return new ItemLedger<>(owned.copy(), stored.copy(), made, expected);
    }

    /**
     * Items that were there before planning. What was lent and given back counts as used once, however often that
     * happens, so the fewest there ever were is kept.
     */
    private record Pool<T>(Map<T, Integer> start, Map<T, Integer> now, Map<T, Integer> fewest) {
        Pool(Map<T, Integer> start) {
            this(Map.copyOf(start), new HashMap<>(start), new HashMap<>(start));
        }

        Pool<T> copy() {
            return new Pool<>(start, new HashMap<>(now), new HashMap<>(fewest));
        }

        int take(T item, int amount) {
            int n = ItemLedger.take(now, item, amount);
            if (n > 0) fewest.merge(item, now.get(item), Math::min);
            return n;
        }

        void set(Pool<T> to) {
            replace(now, to.now);
            replace(fewest, to.fewest);
        }

        Map<T, Integer> used() {
            Map<T, Integer> used = new HashMap<>();
            start.forEach((item, n) -> {
                if (n > fewest.get(item)) used.put(item, n - fewest.get(item));
            });
            return used;
        }
    }

    /** How many of an item were taken, by where they came from. */
    public record Taken(int owned, int stored, int made, int expected) {
        public static final Taken NONE = new Taken(0, 0, 0, 0);

        public int total() {
            return owned + stored + made + expected;
        }

        public int fromEarlierSteps() {
            return made + expected;
        }
    }

    public int available(T item) {
        return Amounts.clamp((long) owned.now.getOrDefault(item, 0) + stored.now.getOrDefault(item, 0)
                + made.getOrDefault(item, 0) + expected.getOrDefault(item, 0));
    }

    /** Takes as many of an item as there are, up to an amount: the player's own after what earlier steps give, and stored ones last. */
    public Taken take(T item, int amount) {
        int fromMade = take(made, item, amount);
        int fromExpected = take(expected, item, amount - fromMade);
        int fromOwned = owned.take(item, amount - fromMade - fromExpected);
        int fromStored = stored.take(item, amount - fromMade - fromExpected - fromOwned);
        return new Taken(fromOwned, fromStored, fromMade, fromExpected);
    }

    private static <T> int take(Map<T, Integer> from, T item, int amount) {
        int n = Math.min(amount, from.getOrDefault(item, 0));
        if (n > 0) from.merge(item, -n, Integer::sum);
        return n;
    }

    /** Puts back what was taken but not used up, each where it came from. */
    public void giveBack(T item, Taken taken) {
        owned.now.merge(item, taken.owned, Amounts::add);
        stored.now.merge(item, taken.stored, Amounts::add);
        addMade(item, taken.made);
        addExpected(item, taken.expected);
    }

    public void addMade(T item, int amount) {
        made.merge(item, amount, Amounts::add);
    }

    /** Adds missing items that the player will still have after they were used. */
    public void addExpected(T item, int amount) {
        expected.merge(item, amount, Amounts::add);
    }

    /**
     * Takes everything some crafts need, giving back what is kept, or takes nothing and returns false. The ingredients
     * with the fewest options choose first; each is taken from a single option.
     */
    public boolean takeAll(List<Need<T>> needs, int crafts) {
        ItemLedger<T> trial = copy();
        Map<T, List<Taken>> kept = new HashMap<>();
        List<Need<T>> order = new ArrayList<>(needs);
        order.sort(Comparator.comparingInt(n -> n.options().size()));
        for (Need<T> need : order) {
            int amount = need.amountFor(crafts);
            T pick = need.options().stream().filter(o -> trial.available(o) >= amount).findFirst().orElse(null);
            if (pick == null) return false;
            Taken taken = trial.take(pick, amount);
            if (need.kept()) kept.computeIfAbsent(pick, k -> new ArrayList<>()).add(taken);
        }
        kept.forEach((item, all) -> all.forEach(t -> trial.giveBack(item, t)));
        owned.set(trial.owned);
        stored.set(trial.stored);
        replace(made, trial.made);
        replace(expected, trial.expected);
        return true;
    }

    private static <T> void replace(Map<T, Integer> to, Map<T, Integer> from) {
        to.clear();
        to.putAll(from);
    }

    /** Whether {@link #takeAll} would work. */
    public boolean covers(List<Need<T>> needs, int crafts) {
        return copy().takeAll(needs, crafts);
    }

    /** How many of the player's own items were needed. */
    public Map<T, Integer> usedOwned() {
        return owned.used();
    }

    /** How many stored items were needed. */
    public Map<T, Integer> usedStored() {
        return stored.used();
    }

    /** What was made and not used. */
    public Map<T, Integer> leftovers() {
        Map<T, Integer> left = new HashMap<>(made);
        left.values().removeIf(n -> n == 0);
        return left;
    }
}
