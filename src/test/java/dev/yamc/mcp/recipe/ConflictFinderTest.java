package dev.yamc.mcp.recipe;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConflictFinderTest {
    private record R(String id, String type, Overlap<String> items, String result, boolean wanted)
            implements ConflictFinder.Candidate<String, String> {}

    @SafeVarargs
    private static R shapeless(String id, String result, boolean wanted, Set<String>... slots) {
        return new R(id, "crafting", new Overlap<>(List.of(slots), 0), result, wanted);
    }

    private static ConflictFinder.Result<R, String> find(int max, R... recipes) throws InterruptedException {
        return ConflictFinder.find(List.of(recipes), (a, b) -> a.result().equals(b.result()), max);
    }

    @Test
    void recipesThatShareItemsButMakeDifferentThingsConflictOnce() throws InterruptedException {
        R b = shapeless("b", "door", true, Set.of("oak", "birch"), Set.of("oak"));
        R a = shapeless("a", "boat", true, Set.of("oak"), Set.of("oak", "spruce"));
        var r = find(10, b, a);
        assertEquals(1, r.found().size());
        assertEquals("a", r.found().get(0).a().id());  // lower id first
        assertEquals(List.of("oak", "oak"), r.found().get(0).example());
        assertFalse(r.cut());
    }

    @Test
    void sameResultsOtherTypesAndOtherCountsAreNoConflict() throws InterruptedException {
        R a = shapeless("a", "door", true, Set.of("oak"));
        assertTrue(find(10, a, shapeless("b", "door", true, Set.of("oak"))).found().isEmpty());
        assertTrue(find(10, a, new R("b", "smelting", new Overlap<>(List.of(Set.of("oak")), 0), "x", true)).found().isEmpty());
        assertTrue(find(10, a, shapeless("b", "x", true, Set.of("oak"), Set.of("oak"))).found().isEmpty());
    }

    @Test
    void aPairIsKeptIfEitherIsWantedAndTheSearchStopsAtTheLimit() throws InterruptedException {
        R a = shapeless("a", "1", false, Set.of("oak"));
        assertTrue(find(10, a, shapeless("b", "2", false, Set.of("oak"))).found().isEmpty());
        assertEquals(1, find(10, a, shapeless("b", "2", true, Set.of("oak"))).found().size());
        var r = find(1, shapeless("a", "1", true, Set.of("oak")), shapeless("b", "2", true, Set.of("oak")), shapeless("c", "3", true, Set.of("oak")));
        assertEquals(1, r.found().size());
        assertTrue(r.cut());
    }

    @Test
    void severalCandidatesOfOneRecipeGiveOnePair() throws InterruptedException {
        R a1 = shapeless("a", "1", true, Set.of("oak")), a2 = shapeless("a", "1", true, Set.of("oak"), Set.of("oak"));
        R b1 = shapeless("b", "2", true, Set.of("oak")), b2 = shapeless("b", "2", true, Set.of("oak"), Set.of("oak"));
        assertEquals(1, find(10, a1, a2, b1, b2).found().size());
    }
}
