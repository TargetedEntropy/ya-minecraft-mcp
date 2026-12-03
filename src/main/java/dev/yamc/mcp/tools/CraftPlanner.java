package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.planning.Plan;
import dev.yamc.mcp.planning.Planner;
import dev.yamc.mcp.recipe.RecipeView;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Regs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The craft_plan tool: plans with the game's recipes and the player's items. */
final class CraftPlanner {
    private CraftPlanner() {}

    /** Off the client thread. */
    static JsonObject plan(Args a, RecipeSource src) throws Exception {
        src.needsIdsFor(a, "exclude_namespaces");
        Item target = Ctx.item(a.reqStr("item"));
        int count = a.integer("count", 1, 1, 100000);
        Set<String> types = new HashSet<>();
        for (String t : a.strList("recipe_types")) types.add(Args.parseId(t).toString());
        if (types.isEmpty()) types.add("minecraft:crafting");
        Set<Item> raw = new HashSet<>();
        for (String spec : a.strList("raw_materials")) raw.addAll(Regs.items(spec));
        Map<Item, Integer> owned = !a.bool("use_inventory", true) ? Map.of() : ClientThread.call(() ->
                Ctx.mc().player == null ? Map.<Item, Integer>of() : Inventories.counts(Ctx.player().getInventory(), false));
        boolean useStorage = a.bool("use_storage", false);
        StoredItems storage = useStorage ? ClientThread.call(StoredItems::read) : StoredItems.NONE;
        RecipeGraph graph = RecipeGraph.of(src, types);
        if (!graph.craftable(target)) throw src.notFound(noRecipe(graph, target, types));
        Plan<Item, RecipeView> plan = Planner.plan(graph.book(Set.copyOf(a.strList("exclude_namespaces"))), owned, storage.totals(), target,
                count, a.integer("max_depth", 8, 1, 20), raw::contains);
        JsonObject o = PlanJson.plan(plan, graph, src);
        if (useStorage) o.add("storage", ClientThread.call(() -> storage.fetch(plan.fromStorage())));
        return o;
    }

    private static String noRecipe(RecipeGraph graph, Item target, Set<String> types) {
        String id = BuiltInRegistries.ITEM.getKey(target).toString();
        List<RecipeGraph.Skipped> skipped = graph.skippedFor(target);
        StringBuilder s = new StringBuilder("No " + types + " recipe that can be planned with makes " + id + ".");
        if (!skipped.isEmpty()) s.append(" These make it but were skipped: ").append(Json.GSON.toJson(PlanJson.skipped(graph, target))).append('.');
        if (!graph.unknownOutput().isEmpty())
            s.append(" Some recipes do not show what they make, so they could not be checked (count by type): ")
                    .append(graph.unknownOutput()).append("; read them with recipes_search type=<type> include_raw=true.");
        return s.append(" For recipes of other types, try recipes_search output=").append(id)
                .append("; if one is of a type not listed here, pass that type in recipe_types.").toString();
    }
}
