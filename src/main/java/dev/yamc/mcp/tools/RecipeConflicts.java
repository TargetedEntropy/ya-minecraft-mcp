package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.json.Stacks;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.recipe.Overlap;
import dev.yamc.mcp.recipe.RecipeView;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Paging;
import dev.yamc.mcp.util.Regs;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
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
                        + "ingredients or result, counted in not_checked. Data as for recipes_search.")
                .schema(Schema.of().enumStr("type", "Recipe type (default: all of these).", false, TYPES.toArray(String[]::new))
                        .str("namespace", "Only pairs where at least one recipe's id is in this namespace.")
                        .str("item", "Only pairs where at least one recipe makes this item (id or #tag).")
                        .recipeSource()
                        .paging(25))
                .anyThread()
                .handler(RecipeConflicts::find));
    }

    private record Candidate(RecipeView recipe, Overlap<Item> items, ItemStack result, boolean certain) {}

    private record Conflict(Candidate a, Candidate b, List<Item> example) {
        boolean certain() {
            return a.certain && b.certain;
        }
    }

    /** Recipes of one type with the same number of ingredients that accept an item: only those can conflict over it. */
    private record Key(String type, int ingredients, Item item) {}

    private static ToolResult find(Args a) throws Exception {
        String type = a.str("type", null);
        if (type != null && !TYPES.contains(type)) throw new ToolException("Only these types can be checked: " + String.join(", ", TYPES) + ".");
        String namespace = a.str("namespace", null);
        Set<Item> made = a.has("item") ? Regs.items(a.reqStr("item")) : null;
        RecipeSource src = RecipeSource.from(a);

        List<Candidate> candidates = new ArrayList<>();
        int notChecked = 0;
        for (RecipeView r : src.recipes()) {
            if (type == null ? !TYPES.contains(r.type()) : !type.equals(r.type())) continue;
            if (r.blocker().isPresent()
                    // A custom ingredient that lists no items would look like an empty cell.
                    || r.itemInputs().stream().anyMatch(i -> i.items().options().isEmpty())) notChecked++;
            else candidates.add(candidate(r));
        }
        Map<Key, List<Candidate>> byItem = new HashMap<>();
        for (Candidate c : candidates) {
            Set<Item> accepted = new HashSet<>();
            c.items.slots().forEach(accepted::addAll);
            for (Item i : accepted) byItem.computeIfAbsent(key(c, i), k -> new ArrayList<>()).add(c);
        }

        List<Conflict> found = new ArrayList<>();
        boolean cut = false;
        search:
        for (Candidate c : candidates) {
            boolean wanted = wanted(c, namespace, made);
            Set<Candidate> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            // Anything that overlaps has to share an item of every ingredient, so looking at the narrowest is enough.
            Set<Item> narrowest = c.items.slots().stream().filter(s -> !s.isEmpty()).min(Comparator.comparingInt(Set::size)).orElseThrow();
            for (Item i : narrowest) {
                for (Candidate other : byItem.get(key(c, i))) {
                    // Each pair once, and not a recipe with itself.
                    if (c.recipe.id().compareTo(other.recipe.id()) >= 0 || !seen.add(other)) continue;
                    if (!wanted && !wanted(other, namespace, made) || ItemStack.matches(c.result, other.result)) continue;
                    List<Item> example = c.items.with(other.items);
                    if (example == null) continue;
                    if (found.size() >= MAX_FOUND) {
                        cut = true;
                        break search;
                    }
                    found.add(new Conflict(c, other, example));
                }
                if (Thread.interrupted()) throw new InterruptedException(); // the client cancelled the call
            }
        }
        found.sort(Comparator.comparing((Conflict c) -> !c.certain()).thenComparing(c -> c.a.recipe.id()).thenComparing(c -> c.b.recipe.id()));
        JsonObject o = Paging.page(found, a, c -> json(c, src.regs()), 25);
        o.addProperty("checked", candidates.size());
        o.addProperty("not_checked", notChecked);
        if (cut) o.addProperty("note", "Stopped at " + MAX_FOUND + " pairs, so there are more. Narrow it down with type, namespace or item.");
        o.addProperty("source", src.source());
        return ToolResult.json(o);
    }

    private static Key key(Candidate c, Item item) {
        return new Key(c.recipe.type(), c.items.ingredientCount(), item);
    }

    private static Candidate candidate(RecipeView r) {
        List<Set<Item>> slots = new ArrayList<>();
        if (r.shaped()) r.slots().forEach(s -> slots.add(s.map(i -> Set.copyOf(i.options())).orElse(Set.of())));
        else r.itemInputs().forEach(i -> slots.add(new HashSet<>(i.items().options())));
        boolean custom = r.itemInputs().stream().anyMatch(i -> i.items().custom() != null);
        return new Candidate(r, new Overlap<>(slots, r.width()), r.result(), r.coverage() == RecipeView.Coverage.COMPLETE && !custom);
    }

    private static boolean wanted(Candidate c, String namespace, Set<Item> made) {
        return (namespace == null || c.recipe.id().getNamespace().equals(namespace)) && (made == null || made.contains(c.result.getItem()));
    }

    private static JsonObject json(Conflict c, HolderLookup.Provider regs) {
        JsonObject o = new JsonObject();
        o.addProperty("type", c.a.recipe.type());
        o.addProperty("certain", c.certain());
        JsonArray recipes = new JsonArray();
        for (Candidate x : List.of(c.a, c.b)) {
            JsonObject j = new JsonObject();
            j.addProperty("id", x.recipe.id().toString());
            j.addProperty("shaped", x.recipe.shaped());
            j.add("result", Stacks.json(x.result, false, regs));
            recipes.add(j);
        }
        o.add("recipes", recipes);
        o.add("example_items", Json.strings(c.example.stream().map(i -> BuiltInRegistries.ITEM.getKey(i).toString()).toList()));
        return o;
    }
}
