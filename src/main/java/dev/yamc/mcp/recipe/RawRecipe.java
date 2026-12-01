package dev.yamc.mcp.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * What a mod's recipe takes and makes, as read from its codec JSON by a {@link RecipeReader}. Ingredients and stacks are
 * still JSON: {@link RecipeResolver} resolves them. Uses no Minecraft classes, so readers can be tested with sample recipes.
 */
final class RawRecipe {
    private final List<Input> inputs = new ArrayList<>();
    private final List<Output> outputs = new ArrayList<>();
    private final JsonObject requirements = new JsonObject();
    private final List<String> gaps = new ArrayList<>();
    private final List<String> rules = new ArrayList<>();
    private Traits traits = Traits.NONE;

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
    record ItemOutput(JsonObject stack, long amount, double chance) implements Output {
        /** A result that is always made. @param result an item id, or an object with the id and any count and components */
        static ItemOutput of(JsonElement result) {
            JsonObject stack = new JsonObject();
            if (result.isJsonObject()) stack = result.getAsJsonObject().deepCopy();
            else stack.add("id", result);
            long count = stack.has("count") ? stack.remove("count").getAsLong() : 1;
            return new ItemOutput(stack, count, 1);
        }
    }

    record FluidOutput(String id, long amount, double chance) implements Output {}

    List<Input> inputs() {
        return inputs;
    }

    List<Output> outputs() {
        return outputs;
    }

    /** What the recipe needs besides its inputs (heat, energy, duration, ...), as shown to the model. */
    JsonObject requirements() {
        return requirements;
    }

    Traits traits() {
        return traits;
    }

    void traits(Traits value) {
        traits = value;
    }

    /** Why this is not everything the recipe takes and makes. */
    List<String> gaps() {
        return gaps;
    }

    /** Reports something that is left out, so that the recipe is not planned with. */
    void gap(String reason) {
        gaps.add(reason);
    }

    /** Reports a rule besides the items, when those are all read. */
    void rule(String reason) {
        rules.add(reason);
    }

    Doubts doubts() {
        return new Doubts(gaps, List.of(), rules);
    }
}
