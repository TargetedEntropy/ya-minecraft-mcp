package dev.yamc.mcp.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Set;

/** Vanilla smithing recipes, whose inputs Minecraft's recipe API does not show before 1.21.2. */
final class SmithingReader implements RecipeReader {
    private static final String TRANSFORM = "minecraft:smithing_transform", TRIM = "minecraft:smithing_trim";
    private static final Set<String> KNOWN_KEYS = Set.of("type", "template", "base", "addition", "result",
            "neoforge:conditions", "fabric:load_conditions");

    @Override
    public boolean reads(RecipeKind kind) {
        return kind.serializer().equals(TRANSFORM) || kind.serializer().equals(TRIM);
    }

    @Override
    public RawRecipe read(JsonObject json) {
        RawRecipe r = new RawRecipe();
        for (String key : json.keySet()) if (!KNOWN_KEYS.contains(key)) r.gap("unknown field '" + key + "'");
        for (String key : new String[]{"template", "base", "addition"})
            if (json.has(key)) r.inputs().add(new RawRecipe.ItemInput(json.get(key), 1, 1));
        JsonElement result = json.get("result");
        if (result == null) {
            r.gap("the result depends on the items used");
            return r;
        }
        JsonObject stack = new JsonObject();
        if (result.isJsonObject()) stack = result.getAsJsonObject().deepCopy();
        else stack.add("id", result);
        long count = stack.has("count") ? stack.remove("count").getAsLong() : 1;
        r.outputs().add(new RawRecipe.ItemOutput(stack, count, 1));
        return r;
    }
}
