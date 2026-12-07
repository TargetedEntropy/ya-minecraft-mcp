package dev.yamc.mcp.recipe;

import com.google.gson.JsonObject;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What a recipe takes and makes, however it was read.
 *
 * @param inputs       what one craft takes
 * @param outputs      what one craft makes; empty when it is not known
 * @param requirements what it needs besides its inputs (heat, energy, duration, ...)
 */
public record RecipeContents(List<RecipeView.Input> inputs, List<RecipeView.Output> outputs, JsonObject requirements,
                             Traits traits, Doubts doubts) {
    static final String NO_MATCH = "an ingredient that no item matches, so it cannot be used";
    static final String NO_INPUTS = "no inputs could be read";

    /**
     * One of each ingredient and one result, as Minecraft's recipe API and the recipe book show recipes. Adds what is
     * true of any such recipe to the doubts: an ingredient that matches nothing, or no ingredients at all.
     *
     * @param missing   see {@link Doubts#missing}; the caller adds why there is no result, as only it knows
     * @param unchecked see {@link Doubts#unchecked}
     */
    static RecipeContents ofItems(List<Ing> ingredients, Optional<ItemStack> result, JsonObject requirements,
                                  List<String> missing, List<String> unchecked) {
        List<RecipeView.Input> inputs = ingredients.stream().<RecipeView.Input>map(i -> new RecipeView.ItemInput(i, 1, 1)).toList();
        List<RecipeView.Output> outputs = result.<List<RecipeView.Output>>map(s -> List.of(new RecipeView.ItemOutput(s.copyWithCount(1), s.getCount(), 1)))
                .orElse(List.of());
        List<String> all = new ArrayList<>(missing);
        if (ingredients.stream().anyMatch(Ing::matchesNothing)) all.add(NO_MATCH);
        if (inputs.isEmpty()) all.add(NO_INPUTS);
        return new RecipeContents(inputs, outputs, requirements, Traits.NONE, new Doubts(all, unchecked, List.of()));
    }
}
