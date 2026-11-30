package dev.yamc.mcp.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Set;

/**
 * Create's processing recipes. Not read: sequenced assembly (steps repeated in loops, and outputs weighted against each
 * other), mechanical crafting (a plain shaped recipe) and item application (the held item may be kept).
 */
final class CreateReader implements RecipeReader {
    private static final Set<String> SERIALIZERS = Set.of("create:mixing", "create:compacting", "create:pressing", "create:crushing",
            "create:milling", "create:cutting", "create:splashing", "create:haunting", "create:sandpaper_polishing",
            "create:filling", "create:emptying");
    private static final Set<String> KNOWN_KEYS = Set.of("type", "ingredients", "results", "processing_time", "heat_requirement",
            "neoforge:conditions", "fabric:load_conditions");

    @Override
    public boolean reads(RecipeKind kind) {
        return SERIALIZERS.contains(kind.serializer());
    }

    @Override
    public RawRecipe read(JsonObject json) {
        RawRecipe r = new RawRecipe();
        for (String key : json.keySet()) if (!KNOWN_KEYS.contains(key)) r.gap("unknown field '" + key + "'");
        if (json.has("ingredients")) {
            for (JsonElement e : json.getAsJsonArray("ingredients")) {
                // Fluid ingredients are the ones with an amount.
                if (e.isJsonObject() && e.getAsJsonObject().has("amount")) {
                    JsonObject fluid = e.getAsJsonObject().deepCopy();
                    long amount = fluid.remove("amount").getAsLong();
                    r.inputs().add(new RawRecipe.FluidInput(fluid, amount, 1));
                } else {
                    r.inputs().add(new RawRecipe.ItemInput(e, 1, 1));
                }
            }
        }
        if (json.has("results")) for (JsonElement e : json.getAsJsonArray("results")) output(r, e);
        if (json.has("heat_requirement")) r.requirements().add("heat", json.get("heat_requirement"));
        if (json.has("processing_time")) r.requirements().add("duration_ticks", json.get("processing_time"));
        return r;
    }

    private static void output(RawRecipe r, JsonElement e) {
        if (!e.isJsonObject() || !e.getAsJsonObject().has("id")) {
            r.gap("a result in an unknown format");
            return;
        }
        JsonObject stack = e.getAsJsonObject().deepCopy();
        if (stack.has("amount")) {
            r.outputs().add(new RawRecipe.FluidOutput(stack.get("id").getAsString(), stack.remove("amount").getAsLong(), 1));
            return;
        }
        double chance = stack.has("chance") ? stack.remove("chance").getAsDouble() : 1;
        long count = stack.has("count") ? stack.remove("count").getAsLong() : 1;
        if (chance < 0 || chance > 1) r.gap("a result whose chance is not between 0 and 1");
        r.outputs().add(new RawRecipe.ItemOutput(stack, count, Math.max(0, Math.min(1, chance))));
    }
}
