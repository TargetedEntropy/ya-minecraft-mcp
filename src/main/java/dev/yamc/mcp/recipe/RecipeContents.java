package dev.yamc.mcp.recipe;

import com.google.gson.JsonObject;

import java.util.List;

/** What a recipe takes and makes, however it was read. See {@link RecipeView} for the fields. */
record RecipeContents(List<RecipeView.Input> inputs, List<RecipeView.Output> outputs, JsonObject requirements,
                      RecipeView.Coverage coverage, List<String> gaps) {}
