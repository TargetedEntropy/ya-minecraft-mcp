package dev.yamc.mcp.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Set;

/**
 * Vanilla recipes that turn an item into another and keep its data, such as dyeing a shulker box. Since 26.1 they can take
 * a range of materials, and can make more with more of them, such as copying a map. Minecraft's recipe API shows the most
 * materials together with the result of the fewest, so this reads the craft with the fewest, and the range ({@link Traits.Repeat}).
 */
final class TransmuteReader implements RecipeReader {
    private static final Set<String> KNOWN_KEYS = Set.of("type", "category", "group", "show_notification", "input", "material",
            "material_count", "result", "add_material_count_to_result", "neoforge:conditions", "fabric:load_conditions");
    /** What the game allows, and uses for a limit that is left out. */
    private static final int MIN = 1, MAX = 8;

    private record Range(int min, int max) {
        static Range of(JsonElement json) {
            if (json == null) return new Range(1, 1);
            if (json.isJsonPrimitive()) return new Range(json.getAsInt(), json.getAsInt());
            JsonObject o = json.getAsJsonObject();
            return new Range(o.has("min") ? o.get("min").getAsInt() : MIN, o.has("max") ? o.get("max").getAsInt() : MAX);
        }

        boolean valid() {
            return MIN <= min && min <= max && max <= MAX;
        }
    }

    @Override
    public boolean reads(RecipeKind kind) {
        return kind.serializer().equals("minecraft:crafting_transmute");
    }

    @Override
    public RawRecipe read(JsonObject json) {
        RawRecipe r = new RawRecipe();
        for (String key : json.keySet()) if (!KNOWN_KEYS.contains(key)) r.gap("unknown field '" + key + "'");
        Range materials = Range.of(json.get("material_count"));
        if (!json.has("input") || !json.has("material") || !materials.valid()) {
            r.gap("the recipe is in an unknown format");
            return r;
        }
        r.inputs().add(new RawRecipe.ItemInput(json.get("input"), 1, 1));
        // One input for each, because each goes in its own slot of the crafting grid.
        for (int i = 0; i < materials.min; i++) r.inputs().add(new RawRecipe.ItemInput(json.get("material"), 1, 1));
        boolean addsToResult = json.has("add_material_count_to_result") && json.get("add_material_count_to_result").getAsBoolean();
        r.traits(new Traits(0, materials.min == materials.max ? null : new Traits.Repeat(materials.min, materials.max, addsToResult)));
        r.rule("the game refuses it for an item that it would not change, such as dyeing something the color it already is");

        JsonElement result = json.get("result");
        if (result == null || result.isJsonObject() && !result.getAsJsonObject().has("id")) {
            r.gap("the result depends on the items used"); // since 26.3: the same item as the input
            return r;
        }
        RawRecipe.ItemOutput one = RawRecipe.ItemOutput.of(result);
        r.outputs().add(new RawRecipe.ItemOutput(one.stack(), one.amount() + (addsToResult ? materials.min : 0), 1));
        return r;
    }
}
