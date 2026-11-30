package dev.yamc.mcp.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * GregTech CEu Modern's machine recipes. Their contents are lists by capability (item, fluid, energy, ...), used once per
 * recipe (inputs, outputs) or every tick (tickInputs, tickOutputs).
 */
final class GregTechReader implements RecipeReader {
    /** Matched by class, because the serializer id may differ between machines and add-ons. */
    private static final String RECIPE_CLASS = "com.gregtechceu.gtceu.api.recipe.GTRecipe";
    private static final String ITEM = "gtceu:item", FLUID = "gtceu:fluid", ENERGY = "gtceu:eu";
    /** ChanceLogic.getMaxChancedValue(), which the codec leaves out. */
    private static final long DEFAULT_MAX_CHANCE = 10_000;
    /** Rolls each entry on its own. The other logics (and, first, xor, none) link the entries. */
    private static final String INDEPENDENT = "gtceu:or";
    /** Fields that do not change what the recipe takes or makes. */
    private static final Set<String> IGNORED_KEYS = Set.of("type", "category", "groupColor", "keepSpoilingProgress",
            "neoforge:conditions");

    @Override
    public boolean reads(RecipeKind kind) {
        return kind.recipeClass().equals(RECIPE_CLASS);
    }

    @Override
    public RawRecipe read(JsonObject json) {
        RawRecipe r = new RawRecipe();
        for (Map.Entry<String, JsonElement> e : json.entrySet()) {
            JsonElement v = e.getValue();
            switch (e.getKey()) {
                case "inputs" -> contents(v, (capability, c) -> input(r, capability, c));
                case "outputs" -> contents(v, (capability, c) -> output(r, capability, c));
                case "tickInputs" -> contents(v, (capability, c) -> perTick(r, "energy_in_per_tick", capability, c));
                case "tickOutputs" -> contents(v, (capability, c) -> perTick(r, "energy_out_per_tick", capability, c));
                case "inputChanceLogics", "outputChanceLogics", "tickInputChanceLogics", "tickOutputChanceLogics" -> {
                    for (Map.Entry<String, JsonElement> logic : v.getAsJsonObject().entrySet())
                        if (!INDEPENDENT.equals(logic.getValue().getAsString()))
                            r.gap("linked chances (" + e.getKey() + " " + logic.getValue().getAsString() + ")");
                }
                case "duration" -> r.requirements().add("duration_ticks", v);
                case "data" -> {
                    if (!v.getAsJsonObject().isEmpty()) r.requirements().add("data", v);
                }
                case "recipeConditions" -> {
                    if (!v.getAsJsonArray().isEmpty()) r.requirements().add("conditions", v);
                }
                case "kubejs:actions" -> {
                    if (!v.getAsJsonArray().isEmpty()) r.gap("KubeJS ingredient actions");
                }
                // Set while a machine runs the recipe; a stored recipe has 1 of each, and the codec leaves that out.
                case "all_parallels" -> r.gap("parallels");
                default -> {
                    if (!IGNORED_KEYS.contains(e.getKey())) r.gap("unknown field '" + e.getKey() + "'");
                }
            }
        }
        return r;
    }

    private interface ContentVisitor {
        void visit(String capability, JsonObject content);
    }

    private static void contents(JsonElement byCapability, ContentVisitor visitor) {
        for (Map.Entry<String, JsonElement> e : byCapability.getAsJsonObject().entrySet())
            for (JsonElement c : e.getValue().getAsJsonArray()) visitor.visit(e.getKey(), c.getAsJsonObject());
    }

    private static void input(RawRecipe r, String capability, JsonObject c) {
        switch (capability) {
            case ITEM -> sized(r, capability, "count", c).ifPresent(s -> r.inputs().add(new RawRecipe.ItemInput(s.ingredient, s.amount, chance(r, c))));
            case FLUID -> sized(r, capability, "amount", c).ifPresent(s -> r.inputs().add(new RawRecipe.FluidInput(s.ingredient, s.amount, chance(r, c))));
            default -> r.gap("contents of type " + capability);
        }
    }

    private static void output(RawRecipe r, String capability, JsonObject c) {
        switch (capability) {
            case ITEM -> sized(r, capability, "count", c).ifPresent(s -> plainId(r, "item", s.ingredient).ifPresent(id -> {
                JsonObject stack = new JsonObject();
                stack.addProperty("id", id);
                r.outputs().add(new RawRecipe.ItemOutput(stack, s.amount, chance(r, c)));
            }));
            case FLUID -> sized(r, capability, "amount", c).ifPresent(s -> plainId(r, "fluid", s.ingredient)
                    .ifPresent(id -> r.outputs().add(new RawRecipe.FluidOutput(id, s.amount, chance(r, c)))));
            default -> r.gap("contents of type " + capability);
        }
    }

    /** Outputs are ingredients too. Only one that names a single item or fluid says what is made. Otherwise empty, with a gap. */
    private static Optional<String> plainId(RawRecipe r, String key, JsonElement ingredient) {
        if (ingredient.isJsonObject()) {
            JsonObject o = ingredient.getAsJsonObject();
            if (o.size() == 1 && o.has(key) && o.get(key).isJsonPrimitive()) return Optional.of(o.get(key).getAsString());
        }
        r.gap("an output that is not a single plain " + key);
        return Optional.empty();
    }

    private record Sized(JsonElement ingredient, long amount) {}

    /** The ingredient and amount of an entry, or empty (with a gap) when it cannot be read. */
    private static Optional<Sized> sized(RawRecipe r, String capability, String amountKey, JsonObject c) {
        JsonElement content = c.get("content");
        if (content == null || !content.isJsonObject() || !content.getAsJsonObject().has("ingredient")) {
            r.gap("an entry of " + capability + " in an unknown format");
            return Optional.empty();
        }
        JsonObject o = content.getAsJsonObject();
        JsonElement ingredient = o.get("ingredient");
        if (ingredient.isJsonObject() && ingredient.getAsJsonObject().has("count_provider")) {
            r.gap("an entry of " + capability + " with a random amount");
            return Optional.empty();
        }
        return Optional.of(new Sized(ingredient, o.has(amountKey) ? o.get(amountKey).getAsLong() : 1));
    }

    private static double chance(RawRecipe r, JsonObject c) {
        long max = c.has("maxChance") ? c.get("maxChance").getAsLong() : DEFAULT_MAX_CHANCE;
        long chance = c.has("chance") ? c.get("chance").getAsLong() : DEFAULT_MAX_CHANCE;
        if (max <= 0 || chance < 0 || chance > max) {
            r.gap("a chance outside its range");
            return 1;
        }
        return (double) chance / max;
    }

    /** Energy is a number (voltage at 1 A) or an object with voltage and amperage. */
    private static void perTick(RawRecipe r, String name, String capability, JsonObject c) {
        if (!capability.equals(ENERGY) || !c.has("content") || r.requirements().has(name)) {
            r.gap("per-tick contents of type " + capability);
            return;
        }
        r.requirements().add(name, c.get("content"));
    }
}
