package dev.yamc.mcp.recipe;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DoubtsTest {
    private static final List<String> NO = List.of(), WHY = List.of("why");

    @Test
    void onlyWhatIsMissingStopsPlanning() {
        assertFalse(new Doubts(WHY, NO, NO).canBePlannedWith());
        assertTrue(new Doubts(NO, WHY, WHY).canBePlannedWith());
    }

    @Test
    void rulesDoNotMakeTheItemsUnknown() {
        Doubts rules = new Doubts(NO, NO, WHY);
        assertTrue(rules.itemsKnown());
        assertEquals(NO, rules.possiblyIncomplete());
        assertFalse(rules.none());
        assertFalse(new Doubts(NO, WHY, NO).itemsKnown());
        assertTrue(new Doubts(NO, NO, NO).none());
    }

    @Test
    void reasonsAreShownOnceWithWhatIsMissingFirst() {
        assertEquals(List.of("a", "b"), new Doubts(List.of("a", "a"), List.of("b"), WHY).possiblyIncomplete());
    }

    @Test
    void onlyTheRecipeBookLacksRecipesAndIds() {
        for (Origin origin : Origin.values()) {
            boolean book = origin == Origin.RECIPE_BOOK;
            assertEquals(!book, origin.hasEveryRecipe());
            assertEquals(!book, origin.hasRealIds());
            assertEquals(book, !origin.limits().isEmpty());
        }
    }
}
