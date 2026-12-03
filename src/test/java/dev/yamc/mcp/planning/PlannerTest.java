package dev.yamc.mcp.planning;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlannerTest {
    private final Map<String, List<Planner.Option<String, String>>> book = new HashMap<>();

    @SafeVarargs
    private void recipe(String item, int yield, boolean reversible, Need<String>... needs) {
        book.computeIfAbsent(item, k -> new ArrayList<>()).add(new Planner.Option<>("make_" + item, yield, List.of(needs), reversible));
    }

    private static Need<String> need(int amount, String... options) {
        return new Need<>(List.of(options), List.of(options), amount, false);
    }

    private static Need<String> kept(String item) {
        return new Need<>(item, List.of(item), 1, true);
    }

    private Plan<String, String> plan(String item, int amount, Map<String, Integer> owned) {
        return plan(item, amount, owned, Map.of());
    }

    private Plan<String, String> plan(String item, int amount, Map<String, Integer> owned, Map<String, Integer> stored) {
        return Planner.plan(i -> book.getOrDefault(i, List.of()), owned, stored, item, amount, 8, i -> false);
    }

    /** Two steps that both need the same circuit, which is not used up. */
    private void machines() {
        recipe("machine", 1, false, need(1, "part"), kept("circuit"));
        recipe("part", 1, false, need(2, "iron"), kept("circuit"));
    }

    @Test
    void aMissingKeptInputIsMissingOnceAndNeverFromTheInventory() {
        machines();
        Plan<String, String> p = plan("machine", 3, Map.of("iron", 6));
        assertEquals(Map.of("circuit", 1), p.missing());
        assertEquals(Map.of("iron", 6), p.fromInventory());
        Plan.Node<String, String> circuit = p.root().making().ingredients().get(1);
        assertFalse(circuit.consumed());
        assertEquals(new ItemLedger.Taken(0, 0, 0, 1), circuit.taken()); // the one that is missing for the parts
        assertEquals(Map.of(), p.leftovers());
    }

    @Test
    void storedItemsMakeUpWhatThePlayerLacksBeforeAnythingIsMissing() {
        machines();
        Plan<String, String> p = plan("machine", 3, Map.of("iron", 4), Map.of("iron", 10, "circuit", 2));
        assertEquals(Map.of(), p.missing());
        assertEquals(Map.of("iron", 4), p.fromInventory());
        assertEquals(Map.of("iron", 2, "circuit", 1), p.fromStorage());
    }

    @Test
    void anOwnedKeptInputIsCountedOnce() {
        machines();
        Plan<String, String> p = plan("machine", 3, Map.of("iron", 6, "circuit", 5));
        assertEquals(Map.of(), p.missing());
        assertEquals(Map.of("iron", 6, "circuit", 1), p.fromInventory());
    }

    @Test
    void leftoversThatAreUsedAreNeitherLeftNorOwned() {
        recipe("planks", 4, false, need(1, "log"));
        recipe("stick", 4, false, need(2, "planks"));
        recipe("sign", 1, false, need(1, "stick"), need(2, "planks"));
        Plan<String, String> p = plan("sign", 1, Map.of("log", 1));
        assertEquals(Map.of(), p.missing());
        assertEquals(Map.of("log", 1), p.fromInventory());
        assertEquals(Map.of("stick", 3), p.leftovers());
        assertEquals(2, p.root().making().ingredients().get(1).taken().fromEarlierSteps());
        assertEquals(List.of("make_planks", "make_stick", "make_sign"), p.steps().stream().map(Plan.Step::recipe).toList());
    }

    @Test
    void aKeptInputThatHasToBeMadeIsLeftOver() {
        recipe("gear", 1, false, need(1, "iron"), kept("mold"));
        recipe("mold", 1, false, need(4, "steel"));
        Plan<String, String> p = plan("gear", 2, Map.of());
        assertEquals(Map.of("iron", 2, "steel", 4), p.missing());
        assertEquals(Map.of("mold", 1), p.leftovers());
    }

    @Test
    void reversibleRecipesAreOnlyUsedWhenAskedForOrCovered() {
        recipe("ingot", 9, true, need(1, "block"));
        recipe("block", 1, true, need(9, "ingot"));
        recipe("sword", 1, false, need(2, "ingot"));
        Plan<String, String> without = plan("sword", 1, Map.of());
        assertEquals(Map.of("ingot", 2), without.missing());
        assertEquals(Map.of("ingot", 2), without.treatedAsRaw());
        Plan<String, String> with = plan("sword", 1, Map.of("block", 1));
        assertEquals(Map.of(), with.missing());
        assertEquals(Map.of("ingot", 7), with.leftovers());
        assertEquals(Map.of("block", 1), plan("ingot", 1, Map.of()).missing());
    }

    @Test
    void unknownIngredientsAndLoopsAreNotHidden() {
        recipe("odd", 1, false, new Need<>("custom", List.of(), 2, false));
        assertEquals(Map.of("make_odd", 6), plan("odd", 3, Map.of()).unknown());
        recipe("a", 1, false, need(1, "b"));
        recipe("b", 1, false, need(1, "c"));
        recipe("c", 1, false, need(1, "a"));
        Plan<String, String> loop = plan("a", 1, Map.of());
        assertEquals(Map.of("a", 1), loop.missing());
        assertTrue(plan("raw", 1, Map.of()).notMade().equals(Set.of("raw")));
    }

    @Test
    void hugeAmountsDoNotOverflow() {
        recipe("x", 1, false, need(1_000_000, "y"));
        assertEquals(Map.of("y", Integer.MAX_VALUE), plan("x", 100_000, Map.of()).missing());
    }
}
