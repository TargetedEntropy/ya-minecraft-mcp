package dev.yamc.mcp.planning;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The items a plan can use, by where they come from: owned by the player, made by earlier steps, or expected (missing, so
 * the player has to get them, but there for later steps once they are no longer in use). Uses no Minecraft classes.
 */
public final class ItemLedger<T> {
    private final Map<T, Integer> start;
    private final Map<T, Integer> owned;
    /** The fewest owned there ever were. What was lent and given back counts as used once, however often that happens. */
    private final Map<T, Integer> fewestOwned;
    private final Map<T, Integer> made;
    private final Map<T, Integer> expected;

    public ItemLedger(Map<T, Integer> owned) {
        this(owned, owned, owned, Map.of(), Map.of());
    }

    private ItemLedger(Map<T, Integer> start, Map<T, Integer> owned, Map<T, Integer> fewestOwned, Map<T, Integer> made, Map<T, Integer> expected) {
        this.start = Map.copyOf(start);
        this.owned = new HashMap<>(owned);
        this.fewestOwned = new HashMap<>(fewestOwned);
        this.made = new HashMap<>(made);
        this.expected = new HashMap<>(expected);
    }

    private ItemLedger<T> copy() {
        return new ItemLedger<>(start, owned, fewestOwned, made, expected);
    }

    /** How many of an item were taken, by where they came from. */
    public record Taken(int owned, int made, int expected) {
        public int total() {
            return owned + made + expected;
        }

        public int fromEarlierSteps() {
            return made + expected;
        }
    }

    public int available(T item) {
        return Amounts.clamp((long) owned.getOrDefault(item, 0) + made.getOrDefault(item, 0) + expected.getOrDefault(item, 0));
    }

    /** Takes as many of an item as there are, up to an amount; the player's own last. */
    public Taken take(T item, int amount) {
        int fromMade = take(made, item, amount);
        int fromExpected = take(expected, item, amount - fromMade);
        int fromOwned = take(owned, item, amount - fromMade - fromExpected);
        if (fromOwned > 0) fewestOwned.merge(item, owned.get(item), Math::min);
        return new Taken(fromOwned, fromMade, fromExpected);
    }

    private static <T> int take(Map<T, Integer> from, T item, int amount) {
        int n = Math.min(amount, from.getOrDefault(item, 0));
        if (n > 0) from.merge(item, -n, Integer::sum);
        return n;
    }

    /** Puts back what was taken but not used up, each where it came from. */
    public void giveBack(T item, Taken taken) {
        owned.merge(item, taken.owned, Amounts::add);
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
        replace(owned, trial.owned);
        replace(fewestOwned, trial.fewestOwned);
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
        Map<T, Integer> used = new HashMap<>();
        start.forEach((item, n) -> {
            if (n > fewestOwned.get(item)) used.put(item, n - fewestOwned.get(item));
        });
        return used;
    }

    /** What was made and not used. */
    public Map<T, Integer> leftovers() {
        Map<T, Integer> left = new HashMap<>(made);
        left.values().removeIf(n -> n == 0);
        return left;
    }
}
