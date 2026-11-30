package dev.yamc.mcp.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * What a mod's recipe takes and makes, as read from its codec JSON by a {@link RecipeReader}. Ingredients and stacks are
 * still JSON: {@link RecipeResolver} resolves them. Uses no Minecraft classes, so readers can be tested with sample recipes.
 *
 * @param requirements what the recipe needs besides its inputs (heat, energy, duration, ...), as shown to the model
 * @param gaps         why this may not be everything the recipe takes and makes; empty when it is
 */
record RawRecipe(List<Input> inputs, List<Output> outputs, JsonObject requirements, List<String> gaps) {

    /** Its chance is how likely it is used up, 0 to 1; 0 for one that only has to be present. */
    sealed interface Input {
        long amount();

        double chance();
    }

    record ItemInput(JsonElement ingredient, long amount, double chance) implements Input {}

    record FluidInput(JsonElement ingredient, long amount, double chance) implements Input {}

    sealed interface Output {
        long amount();

        double chance();
    }

    /** @param stack an object with the item's id and any components */
    record ItemOutput(JsonObject stack, long amount, double chance) implements Output {}

    record FluidOutput(String id, long amount, double chance) implements Output {}

    RawRecipe() {
        this(new ArrayList<>(), new ArrayList<>(), new JsonObject(), new ArrayList<>());
    }

    void gap(String reason) {
        if (!gaps.contains(reason)) gaps.add(reason);
    }
}
