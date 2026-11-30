package dev.yamc.mcp.recipe;

import dev.yamc.mcp.recipe.RecipeView.Coverage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CoverageTest {
    @Test
    void onlyKnownRecipesAreCompleteAndSpecialOnesAreNeverPlannedWith() {
        assertEquals(Coverage.COMPLETE, Coverage.ofApi(false, false, List.of()));
        assertEquals(Coverage.UNVERIFIED, Coverage.ofApi(false, false, List.of("only what the API shows")));
        assertEquals(Coverage.PARTIAL, Coverage.ofApi(true, false, List.of("special")));
        assertEquals(Coverage.PARTIAL, Coverage.ofApi(false, true, List.of("no item matches")));
    }

    @Test
    void aReaderThatMissesAnythingIsPartial() {
        assertEquals(Coverage.COMPLETE, Coverage.ofReader(List.of()));
        assertEquals(Coverage.PARTIAL, Coverage.ofReader(List.of("linked chances")));
    }
}
