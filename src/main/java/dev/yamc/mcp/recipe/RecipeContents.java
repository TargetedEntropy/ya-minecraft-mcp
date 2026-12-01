package dev.yamc.mcp.recipe;

import com.google.gson.JsonObject;

import java.util.List;

/**
 * What a recipe takes and makes, however it was read.
 *
 * @param inputs       what one craft takes
 * @param outputs      what one craft makes; empty when it is not known
 * @param requirements what it needs besides its inputs (heat, energy, duration, ...)
 */
public record RecipeContents(List<RecipeView.Input> inputs, List<RecipeView.Output> outputs, JsonObject requirements,
                             Traits traits, Doubts doubts) {}
