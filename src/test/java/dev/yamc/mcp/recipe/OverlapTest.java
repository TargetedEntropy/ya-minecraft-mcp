package dev.yamc.mcp.recipe;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class OverlapTest {
    private static final Set<String> NONE = Set.of();

    @SafeVarargs
    private static Overlap<String> recipe(int width, Set<String>... slots) {
        return new Overlap<>(List.of(slots), width);
    }

    @Test
    void anyOrderNeedsADifferentPartnerForEachIngredient() {
        // Taking the first match would pair a|b with a and leave nothing for a.
        assertEquals(List.of("b", "a"), recipe(0, Set.of("a", "b"), Set.of("a")).with(recipe(0, Set.of("a"), Set.of("b"))));
        assertNull(recipe(0, Set.of("a"), Set.of("a")).with(recipe(0, Set.of("a"), Set.of("b"))));
        assertNull(recipe(0, Set.of("a")).with(recipe(0, Set.of("a"), Set.of("a"))));
    }

    @Test
    void shapesMustMatchOrBeMirrored() {
        Overlap<String> r = recipe(2, Set.of("a"), Set.of("b"), NONE, Set.of("c"));
        assertNotNull(r.with(recipe(2, Set.of("a", "x"), Set.of("b"), NONE, Set.of("c"))));
        assertNotNull(r.with(recipe(2, Set.of("b"), Set.of("a"), Set.of("c"), NONE)));
        assertNull(r.with(recipe(2, Set.of("a"), Set.of("b"), Set.of("c"), NONE)));
        assertNull(r.with(recipe(1, Set.of("a"), Set.of("b"), NONE, Set.of("c"))));
    }

    @Test
    void aShapelessRecipeAcceptsAnyShape() {
        Overlap<String> shaped = recipe(2, Set.of("a"), NONE, NONE, Set.of("b")), shapeless = recipe(0, Set.of("b"), Set.of("a"));
        assertEquals(List.of("a", "b"), shaped.with(shapeless));
        assertEquals(List.of("b", "a"), shapeless.with(shaped));
    }
}
