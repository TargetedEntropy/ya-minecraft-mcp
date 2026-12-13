package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.json.RecipeJson;
import dev.yamc.mcp.json.Stacks;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.planning.ItemLedger;
import dev.yamc.mcp.planning.Need;
import dev.yamc.mcp.recipe.Blocker;
import dev.yamc.mcp.recipe.RecipeView;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.IdFilter;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Paging;
import dev.yamc.mcp.util.Regs;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

final class RecipeTools {
    private RecipeTools() {}

    static void register(ToolRegistry r) {
        r.add(Tool.reading("recipe_types", Tool.From.BOTH).title("Recipe types").anyThread()
                .desc("All recipe types with recipe counts (vanilla and modded machines, e.g. create:mixing, mekanism:crushing).")
                .schema(Schema.of().idFilters().recipeSource())
                .handler(a -> {
                    RecipeSource s = RecipeSource.from(a);
                    IdFilter f = IdFilter.from(a);
                    Map<ResourceLocation, Integer> counts = new TreeMap<>();
                    for (RecipeView v : s.recipes()) {
                        ResourceLocation t = ResourceLocation.tryParse(v.type());
                        if (t != null && f.test(t, null)) counts.merge(t, 1, Integer::sum);
                    }
                    JsonArray arr = new JsonArray();
                    counts.forEach((k, v) -> {
                        JsonObject o = new JsonObject();
                        o.addProperty("type", k.toString());
                        o.addProperty("count", v);
                        arr.add(o);
                    });
                    JsonObject o = new JsonObject();
                    s.describe(o);
                    o.addProperty("total_recipes", s.recipes().size());
                    o.add("types", arr);
                    return ToolResult.json(o);
                }));

        r.add(Tool.reading("recipes_search", Tool.From.BOTH).title("Search recipes").anyThread()
                .desc("Search all recipes (vanilla and modded) by type, output item/tag, input item/tag ('what uses X'), recipe-id namespace, or query (matches recipe id and output name). Paged; each result has its ingredients and result, plus outputs when there are several, or fluids or chances. possibly_incomplete lists why a recipe may take or make more than is shown (never read empty ingredients as needing nothing): see include_raw. other_rules lists rules besides the items. possibly_missed counts recipes the output, input or query filter could not fully check.")
                .schema(Schema.of()
                        .str("type", "Recipe type id, e.g. minecraft:crafting, minecraft:smelting, create:mixing.")
                        .str("output", "Item id or #tag the recipe produces.")
                        .str("input", "Item id or #tag the recipe consumes.")
                        .idFilters()
                        .bool("include_raw", "Include the full codec-encoded recipe JSON (default false).")
                        .recipeSource()
                        .paging(25))
                .handler(a -> ToolResult.json(search(a))));

        r.add(Tool.reading("recipe_get", Tool.From.BOTH).title("Get recipe").anyThread()
                .desc("Full details of one recipe by id: type, serializer, result, ingredients (with tags when known), shaped pattern, cooking time/xp, plus the raw codec-encoded JSON which covers modded recipe fields.")
                .schema(Schema.of().reqStr("id", "Recipe id, e.g. minecraft:iron_pickaxe.")
                        .bool("include_raw", "Include the raw codec JSON (default true).")
                        .recipeSource())
                .handler(a -> {
                    RecipeSource s = RecipeSource.from(a);
                    RecipeView v = s.get(a.reqId("id"));
                    JsonObject o = RecipeJson.recipe(v, s.regs(), a.bool("include_raw", true));
                    s.describe(o);
                    return ToolResult.json(o);
                }));

        r.add(Tool.reading("craft_plan", Tool.From.BOTH).title("Crafting plan").anyThread()
                .desc("Recursive crafting plan for an item: chooses recipes, expands intermediate ingredients, subtracts what the player already has, and returns ordered craft steps, raw materials needed and what is missing. Reversible recipes (storage blocks, nuggets, compression/decompression tiers) are not used for intermediate steps unless the inventory already holds their input, so items like logs and ingots are treated as raw materials.")
                .schema(Schema.of().reqStr("item", "Item id to craft.")
                        .integer("count", "How many (default 1).")
                        .strArray("recipe_types", "Recipe types allowed for intermediate steps (default [minecraft:crafting]). Add minecraft:smelting etc. to include furnaces, or modded types. Recipes that need fluids, or are special or modded and not fully read, are skipped, with the reason; only guaranteed outputs count.")
                        .bool("use_inventory", "Subtract items already in the player inventory (default true).")
                        .bool("use_storage", "Also use items in the containers the player has opened in this world, as find_item knows them, after "
                                + "the player's own (default false). They are the contents when last seen, so they may have changed: storage.fetch "
                                + "says which containers to visit, nearest first, what to take from each, and when each was seen.")
                        .integer("max_depth", "Max recursion depth (default 8).")
                        .strArray("exclude_namespaces", "Ignore recipes whose id is in these namespaces, e.g. [\"allthecompressed\"].")
                        .strArray("raw_materials", "Items or #tags to always treat as raw (never expanded), e.g. [\"#c:ingots\"].")
                        .recipeSource())
                .handler(a -> ToolResult.json(CraftPlanner.plan(a, RecipeSource.from(a)))));

        r.add(Tool.reading("craftable_now", Tool.From.BOTH).title("Craftable now").anyThread()
                .desc("Recipes the player can craft right now from their inventory (ingredient counts only; reports whether a crafting table is needed).")
                .schema(Schema.of().str("type", "Recipe type (default minecraft:crafting).")
                        .idFilters()
                        .recipeSource()
                        .paging(50))
                .handler(a -> ToolResult.json(craftableNow(a))));
    }

    // ------------------------------------------------------------------ search

    /** Matches recipes with an ingredient option among the given items. Built once per search: big packs have 100k+ recipes. */
    static Predicate<RecipeView> consumesAny(Set<Item> items) {
        return r -> {
            for (RecipeView.ItemInput in : r.itemInputs())
                for (Item i : in.items().options()) if (items.contains(i)) return true;
            return false;
        };
    }

    static JsonObject search(Args a) throws Exception {
        RecipeSource s = RecipeSource.from(a);
        s.needsIdsFor(a, "namespace", "regex");
        String type = a.has("type") ? Args.parseId(a.str("type", "")).toString() : null;
        Set<Item> out = a.has("output") ? Regs.items(a.reqStr("output")) : null;
        Predicate<RecipeView> input = a.has("input") ? consumesAny(Regs.items(a.reqStr("input"))) : null;
        IdFilter f = IdFilter.from(a);
        boolean raw = a.bool("include_raw", false);
        List<RecipeView> list = new ArrayList<>();
        Map<String, Integer> missed = new TreeMap<>();
        for (RecipeView r : s.recipes()) {
            if (type != null && !type.equals(r.type()) || !f.testId(r.id())) continue;
            if ((out == null || makesAny(r, out)) && (input == null || input.test(r)) && f.test(r.id(), () -> outputNames(r))) list.add(r);
            else if (!r.doubts().itemsKnown()) missed.merge(r.type(), 1, Integer::sum);
        }
        list.sort(Comparator.comparing(RecipeView::id));
        JsonObject o = Paging.page(list, a, r -> RecipeJson.recipe(r, s.regs(), raw));
        if (!missed.isEmpty()) o.add("possibly_missed", possiblyMissed(missed));
        s.describe(o);
        return o;
    }

    private static boolean makesAny(RecipeView r, Set<Item> items) {
        return r.itemOutputs().stream().anyMatch(o -> items.contains(o.item().getItem()));
    }

    private static String outputNames(RecipeView r) {
        return r.itemOutputs().stream().map(o -> o.item().getHoverName().getString()).collect(Collectors.joining("\n"));
    }

    private static final int MAX_MISSED_TYPES = 20;

    private static JsonObject possiblyMissed(Map<String, Integer> byType) {
        JsonObject types = new JsonObject();
        byType.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(MAX_MISSED_TYPES)
                .forEach(e -> types.addProperty(e.getKey(), e.getValue()));
        JsonObject o = new JsonObject();
        o.addProperty("count", byType.values().stream().mapToInt(Integer::intValue).sum());
        o.add("types", types);
        if (byType.size() > MAX_MISSED_TYPES) o.addProperty("type_count", byType.size());
        o.addProperty("note", "These recipes did not match, but may not be fully read, so they could still take or make what you searched for. "
                + "To check them, search by type with include_raw=true and without output, input and query.");
        return o;
    }

    // ------------------------------------------------------------------ craftable now

    static JsonObject craftableNow(Args a) throws Exception {
        RecipeSource s = RecipeSource.from(a);
        s.needsIdsFor(a, "namespace", "regex");
        String type = Args.parseId(a.str("type", "minecraft:crafting")).toString();
        IdFilter f = IdFilter.from(a);
        Map<Item, Integer> inv = ClientThread.call(() -> Inventories.counts(Ctx.player().getInventory(), false));
        Map<String, Integer> skipped = new TreeMap<>();
        record Craftable(RecipeView r, int times, boolean table) {}
        List<Craftable> out = new ArrayList<>();
        for (RecipeView r : s.recipes()) {
            if (!type.equals(r.type()) || !f.test(r.id(), () -> outputNames(r))) continue;
            Optional<Blocker> blocker = r.blocker();
            if (blocker.isPresent()) {
                skipped.merge(blocker.get().toString(), 1, Integer::sum);
                continue;
            }
            List<Need<Item>> needs = r.needs();
            ItemLedger<Item> items = new ItemLedger<>(inv);
            int times = 0;
            while (times < 64 && items.takeAll(needs, 1)) times++;
            if (times == 0) continue;
            boolean table = r.shaped() ? (r.width() > 2 || r.height() > 2) : needs.size() > 4;
            out.add(new Craftable(r, times, table));
        }
        out.sort(Comparator.comparing(c -> c.r.id()));
        JsonObject o = Paging.page(out, a, c -> {
            JsonObject j = new JsonObject();
            j.addProperty("id", c.r.id().toString());
            j.add("result", Stacks.json(c.r.result(), false, s.regs()));
            j.addProperty("max_crafts", c.times);
            j.addProperty("needs_crafting_table", c.table);
            RecipeJson.addDetails(j, c.r);
            return j;
        });
        if (!skipped.isEmpty()) {
            JsonObject reasons = new JsonObject();
            skipped.forEach(reasons::addProperty);
            o.add("skipped_recipes", reasons);
        }
        s.describe(o);
        return o;
    }
}
