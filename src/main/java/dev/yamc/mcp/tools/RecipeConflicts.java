package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.json.Stacks;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.recipe.ConflictFinder;
import dev.yamc.mcp.recipe.Overlap;
import dev.yamc.mcp.recipe.RecipeView;
import dev.yamc.mcp.recipe.Traits;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Paging;
import dev.yamc.mcp.util.Regs;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Recipes that the same items can be used for, but that make different things: the player can only get one of them. */
final class RecipeConflicts {
    private RecipeConflicts() {}

    /** Types where the items decide the recipe. Not stonecutting, where the player chooses. */
    private static final List<String> TYPES = List.of("minecraft:crafting", "minecraft:smelting", "minecraft:blasting",
            "minecraft:smoking", "minecraft:campfire_cooking");
    private static final int MAX_FOUND = 5000;

    static void register(ToolRegistry r) {
        r.add(Tool.reading("recipe_conflicts").title("Recipe conflicts")
                .desc("Pairs of crafting or cooking recipes of the same type that the same items can be used for, but that make "
                        + "different results, so one hides the other. Handles shaped (also mirrored) and shapeless recipes, with example "
                        + "items for each pair. certain=false: a recipe may check more than its items (components, or its own rules), so "
                        + "check it in game. Not checked: other types (modded machines have rules of their own) and recipes that show no "
                        + "ingredients or result, counted in not_checked. Needs every recipe, so from 1.21.2 only in singleplayer or a LAN world you host.")
                .schema(Schema.of().enumStr("type", "Recipe type (default: all of these).", false, TYPES.toArray(String[]::new))
                        .str("namespace", "Only pairs where at least one recipe's id is in this namespace.")
                        .str("item", "Only pairs where at least one recipe makes this item (id or #tag).")
                        .recipeSource()
                        .paging(25))
                .anyThread()
                .handler(RecipeConflicts::find));
    }

    private record Candidate(RecipeView recipe, Overlap<Item> items, ItemStack result, boolean certain, boolean wanted)
            implements ConflictFinder.Candidate<Item, ResourceLocation> {
        @Override
        public ResourceLocation id() {
            return recipe.id();
        }

        @Override
        public String type() {
            return recipe.type();
        }
    }

    private static boolean certain(ConflictFinder.Conflict<Candidate, Item> c) {
        return c.a().certain() && c.b().certain();
    }

    private static ToolResult find(Args a) throws Exception {
        String type = a.str("type", null);
        String namespace = a.str("namespace", null);
        Set<Item> made = a.has("item") ? Regs.items(a.reqStr("item")) : null;
        RecipeSource src = RecipeSource.from(a);
        src.needsEveryRecipe();

        List<Candidate> candidates = new ArrayList<>();
        int checked = 0, notChecked = 0;
        for (RecipeView r : src.recipes()) {
            if (type == null ? !TYPES.contains(r.type()) : !type.equals(r.type())) continue;
            if (r.blocker().isPresent()
                    // A custom ingredient that lists no items would look like an empty cell.
                    || r.itemInputs().stream().anyMatch(i -> i.items().options().isEmpty())) notChecked++;
            else {
                checked++;
                candidates.addAll(candidates(r, namespace, made));
            }
        }
        var result = ConflictFinder.find(candidates, (x, y) -> ItemStack.matches(x.result(), y.result()), MAX_FOUND);
        List<ConflictFinder.Conflict<Candidate, Item>> found = new ArrayList<>(result.found());
        found.sort(Comparator.comparing((ConflictFinder.Conflict<Candidate, Item> c) -> !certain(c))
                .thenComparing(c -> c.a().id()).thenComparing(c -> c.b().id()));
        boolean cut = result.cut();
        JsonObject o = Paging.page(found, a, c -> json(c, src.regs()));
        o.addProperty("checked", checked);
        o.addProperty("not_checked", notChecked);
        if (cut) o.addProperty("note", "Stopped at " + MAX_FOUND + " pairs, so there are more. Narrow it down with type, namespace or item.");
        src.describe(o);
        return ToolResult.json(o);
    }

    /** One for each number of ingredients that the recipe can be used with. */
    private static List<Candidate> candidates(RecipeView r, String namespace, Set<Item> made) {
        Traits.Repeat repeat = r.traits().repeat();
        List<Candidate> out = new ArrayList<>();
        for (int extra = 0; extra <= (repeat == null ? 0 : repeat.max() - repeat.min()); extra++) out.add(candidate(r, extra, namespace, made));
        return out;
    }

    /** @param extra how many more of the last ingredient than are shown */
    private static Candidate candidate(RecipeView r, int extra, String namespace, Set<Item> made) {
        List<Set<Item>> slots = new ArrayList<>();
        if (r.shaped()) r.slots().forEach(s -> slots.add(s.map(i -> Set.copyOf(i.options())).orElse(Set.of())));
        else r.itemInputs().forEach(i -> slots.add(new HashSet<>(i.items().options())));
        for (int i = 0; i < extra; i++) slots.add(slots.get(slots.size() - 1));
        ItemStack result = r.result();
        if (extra > 0 && r.traits().repeat().addsToResult()) result.grow(extra);
        boolean custom = r.itemInputs().stream().anyMatch(i -> i.items().custom() != null);
        boolean wanted = (namespace == null || r.id().getNamespace().equals(namespace)) && (made == null || made.contains(result.getItem()));
        return new Candidate(r, new Overlap<>(slots, r.width()), result, r.doubts().none() && !custom, wanted);
    }

    private static JsonObject json(ConflictFinder.Conflict<Candidate, Item> c, HolderLookup.Provider regs) {
        JsonObject o = new JsonObject();
        o.addProperty("type", c.a().type());
        o.addProperty("certain", certain(c));
        JsonArray recipes = new JsonArray();
        for (Candidate x : List.of(c.a(), c.b())) {
            JsonObject j = new JsonObject();
            j.addProperty("id", x.recipe.id().toString());
            j.addProperty("shaped", x.recipe.shaped());
            j.add("result", Stacks.json(x.result, false, regs));
            recipes.add(j);
        }
        o.add("recipes", recipes);
        o.add("example_items", Json.strings(c.example().stream().map(i -> BuiltInRegistries.ITEM.getKey(i).toString()).toList()));
        return o;
    }
}
