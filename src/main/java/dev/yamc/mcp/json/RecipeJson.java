package dev.yamc.mcp.json;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.recipe.Ing;
import dev.yamc.mcp.recipe.RecipeView;
import dev.yamc.mcp.recipe.Traits;
import dev.yamc.mcp.util.Json;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** JSON for recipes and ingredients. */
public final class RecipeJson {
    private RecipeJson() {}

    private static final int MAX_LISTED_OPTIONS = 16;

    public static JsonObject ingredient(Ing ing) {
        JsonObject o = new JsonObject();
        if (ing.custom() != null) {
            o.addProperty("custom_type", ing.custom().type());
        } else {
            List<String> tags = ing.tags();
            if (!tags.isEmpty()) o.add("tags", Json.strings(tags));
        }
        JsonArray arr = new JsonArray();
        for (Item i : ing.options()) {
            if (arr.size() >= MAX_LISTED_OPTIONS) break;
            arr.add(BuiltInRegistries.ITEM.getKey(i).toString());
        }
        o.add("items", arr);
        if (ing.options().size() > MAX_LISTED_OPTIONS) o.addProperty("item_count", ing.options().size());
        return o;
    }

    private static JsonObject input(RecipeView.Input in) {
        JsonObject o = switch (in) {
            case RecipeView.ItemInput i -> ingredient(i.items());
            case RecipeView.FluidInput f -> {
                JsonObject fluid = new JsonObject();
                fluid.add("fluid", f.ingredient());
                yield fluid;
            }
        };
        if (in instanceof RecipeView.FluidInput || in.amount() != 1) o.addProperty("amount", in.amount());
        if (in.kept()) o.addProperty("consumed", false);
        else if (in.chance() < 1) o.addProperty("consume_chance", chance(in.chance()));
        return o;
    }

    /** Without the noise of chances stored as floats. */
    private static double chance(double c) {
        return Math.round(c * 1e6) / 1e6;
    }

    private static JsonObject output(RecipeView.Output out, HolderLookup.Provider regs) {
        JsonObject o = switch (out) {
            case RecipeView.ItemOutput i -> Stacks.json(i.item(), false, regs);
            case RecipeView.FluidOutput f -> {
                JsonObject fluid = new JsonObject();
                fluid.addProperty("fluid", f.id());
                yield fluid;
            }
        };
        o.remove("count"); // always 1: the amount is what counts
        o.addProperty("amount", out.amount());
        if (!out.guaranteed()) o.addProperty("chance", chance(out.chance()));
        return o;
    }

    /** What to know about using a recipe besides its ingredients and result. The same wherever recipes are shown. */
    public static void addDetails(JsonObject o, RecipeView r) {
        if (!r.requirements().isEmpty()) o.add("requirements", r.requirements());
        if (r.traits().keepsDataOf() != null) o.addProperty("result_keeps_data_of", "ingredient " + (r.traits().keepsDataOf() + 1));
        Traits.Repeat repeat = r.traits().repeat();
        if (repeat != null) {
            JsonObject j = new JsonObject();
            j.addProperty("min", repeat.min());
            j.addProperty("max", repeat.max());
            j.addProperty("note", "shown with the fewest; each one more " + (repeat.addsToResult() ? "makes one more" : "does not make more"));
            o.add("last_ingredient_count", j);
        }
        if (!r.doubts().rules().isEmpty()) o.add("other_rules", Json.strings(r.doubts().rules()));
        if (!r.doubts().itemsKnown()) o.add("possibly_incomplete", Json.strings(r.doubts().possiblyIncomplete()));
    }

    /** id, type, result, pattern/key or ingredients, cooking data; plus the codec JSON when raw. */
    public static JsonObject recipe(RecipeView r, HolderLookup.Provider regs, boolean raw) {
        JsonObject o = new JsonObject();
        o.addProperty("id", r.id().toString());
        o.addProperty("type", r.type());
        r.serializer().ifPresent(s -> o.addProperty("serializer", s));
        if (!r.group().isEmpty()) o.addProperty("group", r.group());
        if (!r.result().isEmpty()) o.add("result", Stacks.json(r.result(), false, regs));
        if (r.outputs().size() > 1 || r.outputs().stream().anyMatch(x -> x instanceof RecipeView.FluidOutput || !x.guaranteed()))
            o.add("outputs", Json.array(r.outputs(), x -> output(x, regs)));
        if (r.special()) o.addProperty("special", true);
        if (r.shaped()) {
            o.addProperty("width", r.width());
            o.addProperty("height", r.height());
            Map<String, Character> keyOf = new LinkedHashMap<>();
            JsonObject key = new JsonObject();
            JsonArray pattern = new JsonArray();
            for (int y = 0; y < r.height(); y++) {
                StringBuilder row = new StringBuilder();
                for (int x = 0; x < r.width(); x++) {
                    Optional<Ing> cell = r.slots().get(y * r.width() + x);
                    if (cell.isEmpty()) {
                        row.append(' ');
                        continue;
                    }
                    Ing ing = cell.get();
                    row.append(keyOf.computeIfAbsent(ing.signature(), sig -> {
                        char k = (char) ('A' + keyOf.size());
                        key.add(String.valueOf(k), ingredient(ing));
                        return k;
                    }));
                }
                pattern.add(row.toString());
            }
            o.add("pattern", pattern);
            o.add("key", key);
        } else {
            JsonArray arr = new JsonArray();
            for (RecipeView.Input in : r.inputs()) arr.add(input(in));
            o.add("ingredients", arr);
        }
        if (r.cooking() != null) {
            o.addProperty("cooking_time_ticks", r.cooking().ticks());
            o.addProperty("experience", r.cooking().experience());
        }
        addDetails(o, r);
        if (raw) o.add("raw", r.raw().encode(regs));
        return o;
    }
}
