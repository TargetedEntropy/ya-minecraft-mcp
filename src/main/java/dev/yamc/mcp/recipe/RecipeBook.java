package dev.yamc.mcp.recipe;

//? if >=1.21.2 {
/*import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.yamc.mcp.util.IdentityCache;
import dev.yamc.mcp.util.Json;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.FurnaceRecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.item.crafting.display.SmithingRecipeDisplay;
import net.minecraft.world.item.crafting.display.StonecutterRecipeDisplay;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
*///?}

/**
 * Reads the recipes in the player's recipe book into {@link RecipeView}s. {@link Origin#RECIPE_BOOK} says what they lack. Since 1.21.2 these are the only recipes that a
 * server sends: those the player has unlocked, as they are displayed. Only uses the displays: the crafting requirements
 * of an entry are those of the whole recipe, which can have several displays that take different amounts.
 */
public final class RecipeBook {
    private RecipeBook() {}

    //? if >=1.21.2 {
    /*private static final IdentityCache<RecipeDisplayEntry, List<RecipeView>> CACHE = new IdentityCache<>();

    // Copies the entries now, on the client thread. Make the views on another thread, as with Recipes.capture. The game
    // makes new entries whenever the server sends them, such as after a reload.
    public static Callable<List<RecipeView>> capture(LocalPlayer player) {
        HolderLookup.Provider regs = player.registryAccess();
        ContextMap context = SlotDisplayContext.fromLevel(player.level());
        List<RecipeDisplayEntry> entries = player.getRecipeBook().getCollections().stream().flatMap(c -> c.getRecipes().stream()).toList();
        FutureTask<List<RecipeView>> views = CACHE.capture(entries, regs, list -> {
            Map<ResourceLocation, RecipeView> out = new LinkedHashMap<>(); // entries with the same display are the same to the player
            for (RecipeDisplayEntry e : list) {
                RecipeView v = new Reader(regs, context).view(e);
                out.putIfAbsent(v.id(), v);
            }
            return List.copyOf(out.values());
        });
        return () -> CACHE.get(views);
    }

    // Accepts the items that are listed. Ingredients that need more than that are gaps.
    private record Listed(Set<Item> items, List<String> tags) implements Ing.Match {
        @Override
        public boolean accepts(ItemStack stack) {
            return items.contains(stack.getItem());
        }
    }

    // Reads one entry.
    private static final class Reader {
        private final HolderLookup.Provider regs;
        private final ContextMap context;
        private final Set<String> gaps = new LinkedHashSet<>();

        Reader(HolderLookup.Provider regs, ContextMap context) {
            this.regs = regs;
            this.context = context;
        }

        RecipeView view(RecipeDisplayEntry entry) {
            RecipeDisplay display = entry.display();
            String kind = String.valueOf(BuiltInRegistries.RECIPE_DISPLAY.getKey(display.type()));
            List<Optional<Ing>> slots = new ArrayList<>(); // empty: an empty cell
            for (SlotDisplay s : slots(display, kind)) slots.add(ingredient(s));
            Optional<ItemStack> result = result(display.result());
            JsonObject requirements = new JsonObject();
            String type = type(display, kind, requirements);
            ResourceLocation id = id(entry, result);
            Layout layout = display instanceof ShapedCraftingRecipeDisplay d ? new Layout(List.copyOf(slots), d.width(), d.height()) : Layout.NONE;
            RecipeView.Cooking cooking = display instanceof FurnaceRecipeDisplay d ? new RecipeView.Cooking(d.duration(), d.experience()) : null;
            return new RecipeView(id, type, Optional.empty(), "", contents(slots, result, requirements), layout, false, cooking,
                    r -> Json.encode(RecipeDisplay.CODEC, display, r));
        }

        private List<SlotDisplay> slots(RecipeDisplay display, String kind) {
            if (display instanceof ShapedCraftingRecipeDisplay d) return d.ingredients();
            if (display instanceof ShapelessCraftingRecipeDisplay d) return d.ingredients();
            if (display instanceof FurnaceRecipeDisplay d) return List.of(d.ingredient());
            if (display instanceof StonecutterRecipeDisplay d) return List.of(d.input());
            if (display instanceof SmithingRecipeDisplay d) return List.of(d.template(), d.base(), d.addition());
            gaps.add("a kind of recipe display that cannot be read: " + kind);
            return List.of();
        }

        private String type(RecipeDisplay display, String kind, JsonObject requirements) {
            String station = key(display.craftingStation().resolveForFirstStack(context).getItem()).toString();
            return BookNames.type(kind, station).orElseGet(() -> {
                gaps.add("the recipe type is not known");
                requirements.addProperty("crafting_station", station);
                return kind;
            });
        }

        // Named after the result, unless the game picks an example of it at random.
        private ResourceLocation id(RecipeDisplayEntry entry, Optional<ItemStack> result) {
            JsonElement json = Json.encode(RecipeDisplay.CODEC, entry.display(), regs);
            String path;
            if (json.isJsonObject()) {
                path = BookNames.path(result.map(s -> key(s.getItem()).getPath()).orElse("varies"), json);
            } else {
                path = "unreadable/" + entry.id().index();
                gaps.add("the display could not be encoded, so this id can change"); // a gap, so it is not crafted
            }
            return ResourceLocation.fromNamespaceAndPath(BookNames.NAMESPACE, path);
        }

        // Call this last: it includes the gaps that were found.
        private RecipeContents contents(List<Optional<Ing>> slots, Optional<ItemStack> result, JsonObject requirements) {
            List<RecipeView.Input> inputs = new ArrayList<>();
            for (Optional<Ing> slot : slots) slot.ifPresent(i -> inputs.add(new RecipeView.ItemInput(i, 1, 1)));
            if (inputs.isEmpty()) gaps.add("no inputs could be read");
            List<RecipeView.Output> outputs = new ArrayList<>();
            result.ifPresentOrElse(s -> outputs.add(new RecipeView.ItemOutput(s.copyWithCount(1), s.getCount(), 1)),
                    () -> gaps.add("the result depends on the items used, or could not be read"));
            return new RecipeContents(List.copyOf(inputs), List.copyOf(outputs), requirements, Traits.NONE, Doubts.ofMissing(List.copyOf(gaps)));
        }

        private static ResourceLocation key(Item item) {
            return BuiltInRegistries.ITEM.getKey(item);
        }

        private Optional<Ing> ingredient(SlotDisplay slot) {
            if (slot instanceof SlotDisplay.Empty) return Optional.empty();
            Set<Item> items = new LinkedHashSet<>();
            List<String> tags = new ArrayList<>();
            collect(slot, items, tags);
            Ing ing = new Ing(List.copyOf(items), null, new Listed(Set.copyOf(items), List.copyOf(tags)));
            if (ing.matchesNothing()) gaps.add(Recipes.NO_MATCH);
            return Optional.of(ing);
        }

        private void collect(SlotDisplay slot, Set<Item> items, List<String> tags) {
            if (slot instanceof SlotDisplay.Composite c) {
                for (SlotDisplay s : c.contents()) collect(s, items, tags);
                return;
            }
            if (slot instanceof SlotDisplay.WithRemainder w) { // what is left over is not an output, as in Recipes
                collect(w.input(), items, tags);
                return;
            }
            List<ItemStack> stacks = slot.resolveForStacks(context);
            for (ItemStack s : stacks) if (!s.isEmpty()) items.add(s.getItem());
            if (slot instanceof SlotDisplay.TagSlotDisplay t) {
                //? if >=26.3 {
                /^t.tag().unwrapKey().ifPresent(k -> tags.add("#" + k.location())); // or it is a list of items
                ^///?} else
                tags.add("#" + t.tag().location());
            } else if (slot instanceof SlotDisplay.ItemStackSlotDisplay) {
                if (stacks.stream().anyMatch(s -> !s.getComponentsPatch().isEmpty())) gaps.add("an ingredient that needs certain item data");
            } else if (!(slot instanceof SlotDisplay.ItemSlotDisplay)) {
                gaps.add("an ingredient with rules of its own: " + BuiltInRegistries.SLOT_DISPLAY.getKey(slot.type()));
            }
        }

        // The result, if it is always the same.
        private Optional<ItemStack> result(SlotDisplay slot) {
            if (slot instanceof SlotDisplay.Composite c && c.contents().size() == 1) return result(c.contents().get(0));
            if (!(slot instanceof SlotDisplay.ItemSlotDisplay) && !(slot instanceof SlotDisplay.ItemStackSlotDisplay)) return Optional.empty();
            return Optional.of(slot.resolveForFirstStack(context)).filter(s -> !s.isEmpty());
        }
    }
    *///?}
}
