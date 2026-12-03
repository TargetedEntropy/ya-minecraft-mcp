package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.json.RecipeJson;
import dev.yamc.mcp.planning.Plan;
import dev.yamc.mcp.recipe.RecipeView;
import dev.yamc.mcp.util.Json;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** JSON of crafting plans. */
final class PlanJson {
    private PlanJson() {}

    /** Recipes shown per item when explaining why none was used. */
    private static final int MAX_SKIPPED = 5;

    static JsonObject plan(Plan<Item, RecipeView> p, RecipeGraph graph, RecipeSource source) {
        Map<String, Integer> missing = byId(p.missing());
        p.unknown().forEach((recipe, n) -> missing.put("unknown item for " + recipe.id(), n));
        JsonObject o = new JsonObject();
        o.addProperty("item", id(p.root().item()));
        o.addProperty("count", p.root().needed());
        source.describe(o);
        o.addProperty("complete", missing.isEmpty());
        o.add("missing", counts(missing));
        o.add("from_inventory", counts(byId(p.fromInventory())));
        if (!p.fromStorage().isEmpty()) o.add("from_storage", counts(byId(p.fromStorage())));
        o.add("steps", Json.array(p.steps(), PlanJson::step));
        if (!p.leftovers().isEmpty()) o.add("leftovers", counts(byId(p.leftovers())));
        if (!p.treatedAsRaw().isEmpty()) {
            o.add("treated_as_raw", counts(byId(p.treatedAsRaw())));
            o.addProperty("note", "Items in treated_as_raw only had reversible recipes (storage blocks, nuggets, compression tiers) and were treated as raw materials. Ask for them directly to plan those.");
        }
        TreeSet<String> incomplete = new TreeSet<>();
        for (var step : p.steps()) if (!step.recipe().doubts().itemsKnown()) incomplete.add(step.recipe().id().toString());
        if (!incomplete.isEmpty()) o.add("possibly_incomplete_recipes", Json.strings(incomplete));
        JsonObject skipped = new JsonObject();
        for (Collection<Item> items : List.of(p.notMade(), p.treatedAsRaw().keySet()))
            for (Item item : items) if (!graph.skippedFor(item).isEmpty()) skipped.add(id(item), skipped(graph, item));
        if (!skipped.isEmpty()) o.add("skipped_recipes", skipped);
        if (!missing.isEmpty() && !graph.unknownOutput().isEmpty()) o.add("recipes_with_unknown_output", counts(graph.unknownOutput()));
        o.add("tree", node(p.root()));
        return o;
    }

    /** Recipes that make an item but were not used, with the reason. */
    static JsonArray skipped(RecipeGraph graph, Item item) {
        return Json.array(graph.skippedFor(item).stream().limit(MAX_SKIPPED).toList(), s -> {
            JsonObject o = new JsonObject();
            o.addProperty("recipe", s.recipe().id().toString());
            o.addProperty("type", s.recipe().type());
            o.addProperty("reason", s.why().toString());
            return o;
        });
    }

    private static JsonObject step(Plan.Step<Item, RecipeView> s) {
        JsonObject o = new JsonObject();
        o.addProperty("recipe", s.recipe().id().toString());
        o.addProperty("type", s.recipe().type());
        o.addProperty("output", id(s.output()));
        o.addProperty("crafts", s.crafts());
        o.addProperty("produces", s.produces());
        RecipeJson.addDetails(o, s.recipe());
        return o;
    }

    private static JsonObject node(Plan.Node<Item, RecipeView> n) {
        JsonObject o = new JsonObject();
        o.addProperty("item", id(n.item()));
        o.addProperty("needed", n.needed());
        if (n.taken().owned() > 0) o.addProperty("from_inventory", n.taken().owned());
        if (n.taken().stored() > 0) o.addProperty("from_storage", n.taken().stored());
        if (n.taken().fromEarlierSteps() > 0) o.addProperty("from_earlier_steps", n.taken().fromEarlierSteps());
        if (n.missing() > 0) o.addProperty("missing", n.missing());
        if (n.cutOff()) o.addProperty("truncated", true);
        if (n.making() != null) {
            o.addProperty("recipe", n.making().recipe().id().toString());
            o.addProperty("crafts", n.making().crafts());
            o.add("ingredients", Json.array(n.making().ingredients(), PlanJson::node));
        }
        if (!n.consumed()) o.addProperty("consumed", false);
        return o;
    }

    private static String id(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }

    private static Map<String, Integer> byId(Map<Item, Integer> counts) {
        Map<String, Integer> out = new TreeMap<>();
        counts.forEach((item, n) -> out.put(id(item), n));
        return out;
    }

    static JsonObject counts(Map<String, Integer> counts) {
        JsonObject o = new JsonObject();
        counts.forEach(o::addProperty);
        return o;
    }
}
