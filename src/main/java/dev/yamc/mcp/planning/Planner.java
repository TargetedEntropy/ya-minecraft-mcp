package dev.yamc.mcp.planning;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Plans how to make an item: chooses recipes, makes the ingredients that can be made, and uses what there is. Uses no
 * Minecraft classes.
 *
 * @param <T> items
 * @param <R> recipes, as the caller knows them
 */
public final class Planner<T, R> {
    private static final int MAX_NODES = 2000;

    /**
     * A recipe that makes an item.
     *
     * @param yield      how many each craft is sure to make
     * @param reversible one of its ingredients can itself be made from the item (blocks and ingots, compression tiers)
     */
    public record Option<T, R>(R recipe, long yield, List<Need<T>> needs, boolean reversible) {
        int craftsFor(int amount) {
            return Amounts.clamp((amount + yield - 1) / yield);
        }
    }

    /** The recipes to plan with. */
    public interface Book<T, R> {
        /** How an item can be made, the preferred ones first. */
        List<Option<T, R>> optionsFor(T item);
    }

    private final Book<T, R> book;
    private final ItemLedger<T> ledger;
    private final int maxDepth;
    private final Predicate<T> raw;

    private final List<Plan.Step<T, R>> steps = new ArrayList<>();
    private final Map<T, Integer> missing = new HashMap<>();
    private final Map<R, Integer> unknown = new LinkedHashMap<>();
    private final Map<T, Integer> treatedAsRaw = new HashMap<>();
    private final Set<T> notMade = new HashSet<>();
    private int nodes;

    private Planner(Book<T, R> book, Map<T, Integer> owned, Map<T, Integer> stored, int maxDepth, Predicate<T> raw) {
        this.book = book;
        this.ledger = new ItemLedger<>(owned, stored);
        this.maxDepth = maxDepth;
        this.raw = raw;
    }

    /**
     * Plans to make an amount of an item, besides any the player already has.
     *
     * @param owned  what the player carries
     * @param stored what is in containers, used after what the player carries
     * @param raw    items never to make, unless it is the one asked for
     */
    public static <T, R> Plan<T, R> plan(Book<T, R> book, Map<T, Integer> owned, Map<T, Integer> stored, T item, int amount, int maxDepth,
                                         Predicate<T> raw) {
        Planner<T, R> p = new Planner<>(book, owned, stored, maxDepth, raw);
        Plan.Node<T, R> root = p.make(item, amount, ItemLedger.Taken.NONE, Set.of());
        return new Plan<>(root, p.steps, p.missing, p.unknown, p.ledger.usedOwned(), p.ledger.usedStored(), p.ledger.leftovers(),
                p.treatedAsRaw, p.notMade);
    }

    /** Takes what there is of an ingredient, and makes the rest. */
    private Plan.Node<T, R> get(T item, int amount, Set<T> path) {
        ItemLedger.Taken taken = ledger.take(item, amount);
        return taken.total() == amount ? new Plan.Node<>(item, amount, taken, 0, null, true, false) : make(item, amount, taken, path);
    }

    /**
     * Makes what was not taken, or counts it as missing.
     *
     * @param path the items being made with this one; empty for the one asked for, whose depth is 0
     */
    private Plan.Node<T, R> make(T item, int needed, ItemLedger.Taken taken, Set<T> path) {
        int amount = needed - taken.total();
        boolean cutOff = ++nodes > MAX_NODES;
        boolean stop = cutOff || path.size() >= maxDepth || path.contains(item) || !path.isEmpty() && raw.test(item);
        Option<T, R> option = stop ? null : choose(item, amount, path);
        if (option == null) {
            missing.merge(item, amount, Amounts::add);
            return new Plan.Node<>(item, needed, taken, amount, null, true, cutOff);
        }
        int crafts = option.craftsFor(amount);
        Plan.Making<T, R> making = new Plan.Making<>(option.recipe, crafts, ingredients(item, option, crafts, path));
        int produces = Amounts.clamp(option.yield * crafts);
        steps.add(new Plan.Step<>(option.recipe, item, crafts, produces));
        if (produces > amount) ledger.addMade(item, produces - amount);
        return new Plan.Node<>(item, needed, taken, 0, making, true, false);
    }

    private List<Plan.Node<T, R>> ingredients(T item, Option<T, R> option, int crafts, Set<T> path) {
        Set<T> inner = new HashSet<>(path);
        inner.add(item);
        List<Plan.Node<T, R>> out = new ArrayList<>();
        List<Plan.Node<T, R>> kept = new ArrayList<>();
        for (Need<T> need : grouped(option.needs)) {
            int amount = need.amountFor(crafts);
            T pick = pick(need, amount, inner);
            if (pick == null) {
                unknown.merge(option.recipe, amount, Amounts::add);
                continue;
            }
            Plan.Node<T, R> node = get(pick, amount, inner);
            if (need.kept()) kept.add(node = node.kept());
            out.add(node);
        }
        // Only now, because one recipe cannot use the same item for two of its ingredients.
        kept.forEach(this::giveBack);
        return out;
    }

    /** Puts back a kept ingredient: what was taken where it came from, what was made with what is made, and what is missing as expected. */
    private void giveBack(Plan.Node<T, R> node) {
        ledger.giveBack(node.item(), node.taken());
        if (node.making() != null) ledger.addMade(node.item(), node.needed() - node.taken().total());
        else ledger.addExpected(node.item(), node.missing());
    }

    /** Adds up ingredients that are the same. */
    private static <T> List<Need<T>> grouped(List<Need<T>> needs) {
        record Key(Object need, boolean kept) {}
        Map<Key, Need<T>> out = new LinkedHashMap<>();
        for (Need<T> n : needs)
            out.merge(new Key(n.key(), n.kept()), n, (a, b) -> new Need<>(a.key(), a.options(), a.amount() + b.amount(), a.kept()));
        return List.copyOf(out.values());
    }

    // ------------------------------------------------------------------ choices

    /**
     * The best recipe for an item, or null if there is none to use. Prefers ingredients that there are, and avoids ones
     * that can only come from an item being made. Reversible recipes are only used for the item asked for, or when
     * everything they need is there.
     */
    @Nullable
    private Option<T, R> choose(T item, int amount, Set<T> path) {
        List<Option<T, R>> all = book.optionsFor(item);
        Option<T, R> best = null;
        int bestScore = Integer.MIN_VALUE;
        for (Option<T, R> o : all) {
            if (!path.isEmpty() && o.reversible && !ledger.covers(o.needs, o.craftsFor(amount))) continue;
            int score = score(o, item, path);
            if (score <= bestScore) continue;
            best = o;
            bestScore = score;
        }
        if (best == null && all.isEmpty()) notMade.add(item);
        else if (best == null) treatedAsRaw.merge(item, amount, Amounts::add);
        return best;
    }

    private int score(Option<T, R> o, T item, Set<T> path) {
        int score = 0;
        for (Need<T> need : o.needs) {
            if (need.options().stream().anyMatch(i -> ledger.available(i) > 0)) score += 3;
            if (need.options().stream().allMatch(i -> path.contains(i) || i.equals(item))) score -= 100;
        }
        return score;
    }

    /** The item to use for an ingredient: best one there is enough of, then some of, then one that can be made. Null if none is known. */
    @Nullable
    private T pick(Need<T> need, int amount, Set<T> path) {
        List<T> usable = need.options().stream().filter(i -> !path.contains(i)).toList();
        for (T i : usable) if (ledger.available(i) >= amount) return i;
        for (T i : usable) if (ledger.available(i) > 0) return i;
        for (T i : usable) if (!book.optionsFor(i).isEmpty()) return i;
        if (!usable.isEmpty()) return usable.get(0);
        return need.options().isEmpty() ? null : need.options().get(0);
    }
}
