package dev.yamc.mcp.recipe;

import com.google.gson.JsonObject;

import java.util.List;

/**
 * Reads the recipes of one mod, or of the game, whose contents Minecraft's recipe API does not show in full. Everything that is specific
 * to a recipe format is in its reader.
 */
interface RecipeReader {
    List<RecipeReader> ALL = List.of(new SmithingReader(), new TransmuteReader(), new CreateReader(), new GregTechReader());

    /** What tells recipe formats apart: the serializer's id and the recipe's class name. */
    record RecipeKind(String serializer, String recipeClass) {}

    /** Whether this reader knows the format of these recipes. */
    boolean reads(RecipeKind kind);

    /** Reads a recipe's codec JSON. Anything not understood must be reported with {@link RawRecipe#gap}. */
    RawRecipe read(JsonObject json);
}
