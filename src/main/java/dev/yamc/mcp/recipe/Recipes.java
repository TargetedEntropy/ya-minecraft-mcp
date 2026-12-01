package dev.yamc.mcp.recipe;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.util.IdentityCache;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/**
 * Reads recipes into {@link RecipeView}s. The only place that knows the recipe API of the Minecraft
 * version being built; everything version-specific about recipes is in this file, and in {@link RecipeBook} for displays.
 */
public final class Recipes {
    private Recipes() {}

    private static final IdentityCache<RecipeHolder<?>, List<RecipeView>> CACHE = new IdentityCache<>();

    /**
     * Copies a manager's recipes as they are now, on the thread that changes them. Make the views on another
     * thread: big packs have 100k+ recipes, and those with a {@link RecipeReader} are encoded to JSON. They are
     * kept until a recipe is added, removed or replaced.
     */
    public static Callable<List<RecipeView>> capture(RecipeManager manager, HolderLookup.Provider regs, @Nullable Level level) {
        FutureTask<List<RecipeView>> views = CACHE.capture(manager.getRecipes(), regs, recipes -> readAll(recipes, regs, level));
        return () -> CACHE.get(views);
    }

    private static List<RecipeView> readAll(List<RecipeHolder<?>> recipes, HolderLookup.Provider regs, @Nullable Level level) {
        long start = System.nanoTime();
        List<RecipeView> out = new ArrayList<>(recipes.size());
        RecipeResolver resolver = new RecipeResolver(regs);
        for (RecipeHolder<?> h : recipes) out.add(view(h, resolver, regs, level));
        YamcMcp.LOGGER.info("Read {} recipes in {} ms", out.size(), (System.nanoTime() - start) / 1_000_000);
        return List.copyOf(out);
    }

    /** The codec of a recipe value (Recipe.CODEC encodes a holder reference since 26.3). */
    @SuppressWarnings("unchecked")
    public static com.mojang.serialization.Codec<Recipe<?>> codec() {
        //? if >=26.3 {
        /*return Recipe.DIRECT_CODEC;
        *///?} else
        return Recipe.CODEC;
    }

    private static RecipeView view(RecipeHolder<?> h, RecipeResolver resolver, HolderLookup.Provider regs, @Nullable Level level) {
        Recipe<?> r = h.value();
        String type = String.valueOf(BuiltInRegistries.RECIPE_TYPE.getKey(r.getType()));
        String serializer = String.valueOf(BuiltInRegistries.RECIPE_SERIALIZER.getKey(r.getSerializer()));
        List<Optional<Ing>> slots = new ArrayList<>(); // empty: an empty cell
        int width = 0, height = 0;
        //? if >=1.21.2 {
        /*var id = Mc.id(h.id());
        String group = r.group();
        if (r instanceof ShapedRecipe sr) {
            width = sr.getWidth();
            height = sr.getHeight();
            for (var o : sr.getIngredients()) slots.add(o.map(i -> ing(i, regs)));
        } else {
            for (Ingredient i : r.placementInfo().ingredients()) slots.add(Optional.of(ing(i, regs)));
        }
        RecipeView.Cooking cooking = r instanceof AbstractCookingRecipe cr ? new RecipeView.Cooking(cr.cookingTime(), cr.experience()) : null;
        *///?} else {
        var id = h.id();
        String group = r.getGroup();
        if (r instanceof ShapedRecipe sr) {
            width = sr.getWidth();
            height = sr.getHeight();
        }
        for (Ingredient i : r.getIngredients()) slots.add(i.isEmpty() ? Optional.empty() : Optional.of(ing(i, regs)));
        RecipeView.Cooking cooking = r instanceof AbstractCookingRecipe cr ? new RecipeView.Cooking(cr.getCookingTime(), cr.getExperience()) : null;
        //?}
        Layout layout = width > 0 ? new Layout(List.copyOf(slots), width, height) : Layout.NONE;
        RecipeReader.RecipeKind kind = new RecipeReader.RecipeKind(serializer, r.getClass().getName());
        RecipeContents c = RecipeReader.ALL.stream().filter(reader -> reader.reads(kind)).findFirst().map(reader -> resolver.read(reader, type, r))
                .orElseGet(() -> fromApi(serializer, r.isSpecial(), slots.stream().flatMap(Optional::stream).toList(), result(r, regs, level)));
        return new RecipeView(id, type, Optional.of(serializer), group, c, layout, r.isSpecial(), cooking, registries -> Json.encode(codec(), r, registries));
    }

    static final String NO_MATCH = "an ingredient that no item matches, so it cannot be used";

    /** Serializers whose recipes take exactly their ingredients and make exactly their result. */
    private static final Set<String> FULLY_SHOWN = Set.of("minecraft:crafting_shaped", "minecraft:crafting_shapeless",
            "minecraft:smelting", "minecraft:blasting", "minecraft:smoking", "minecraft:campfire_cooking", "minecraft:stonecutting");

    /** What Minecraft's recipe API shows, for recipes without a reader. */
    private static RecipeContents fromApi(String serializer, boolean special, List<Ing> ingredients, ItemStack result) {
        List<RecipeView.Input> inputs = new ArrayList<>();
        for (Ing i : ingredients) inputs.add(new RecipeView.ItemInput(i, 1, 1));
        List<RecipeView.Output> outputs = result.isEmpty() ? List.of() : List.of(new RecipeView.ItemOutput(result.copyWithCount(1), result.getCount(), 1));
        // These always have ingredients. Since 1.21.2 the game shows none of them if one matches nothing.
        boolean hidden = ingredients.isEmpty() && !special && FULLY_SHOWN.contains(serializer);
        boolean matchesNothing = hidden || ingredients.stream().anyMatch(Ing::matchesNothing);
        return new RecipeContents(List.copyOf(inputs), outputs, new JsonObject(), Traits.NONE,
                apiDoubts(serializer, special, matchesNothing, !inputs.isEmpty(), !outputs.isEmpty()));
    }

    /** Why what Minecraft's recipe API shows may not be the whole recipe. */
    static Doubts apiDoubts(String serializer, boolean special, boolean matchesNothing, boolean hasInputs, boolean hasResult) {
        List<String> missing = new ArrayList<>(), unchecked = new ArrayList<>();
        if (special) missing.add("a special recipe, whose result may depend on the items used");
        if (matchesNothing) missing.add(NO_MATCH);
        if (!FULLY_SHOWN.contains(serializer)) unchecked.add("only what Minecraft's recipe API shows for " + serializer);
        if (!hasInputs) unchecked.add("no inputs could be read");
        if (!hasResult) unchecked.add("no result could be read");
        return new Doubts(missing, unchecked, List.of());
    }

    /** The result stack, or EMPTY when the recipe has none or computing it throws (some modded recipes do). */
    private static ItemStack result(Recipe<?> r, HolderLookup.Provider regs, @Nullable Level level) {
        try {
            //? if >=1.21.2 {
            /*if (level == null || r.display().isEmpty()) return ItemStack.EMPTY;
            ItemStack s = r.display().get(0).result().resolveForFirstStack(net.minecraft.world.item.crafting.display.SlotDisplayContext.fromLevel(level));
            *///?} else
            ItemStack s = r.getResultItem(regs);
            return s == null ? ItemStack.EMPTY : s;
        } catch (Exception e) {
            return ItemStack.EMPTY;
        }
    }

    static Ing ing(Ingredient i, HolderLookup.Provider regs) {
        //? if >=1.21.2 {
        /*List<Item> options = i.items().map(net.minecraft.core.Holder::value).distinct().toList();
        *///?} else
        List<Item> options = java.util.Arrays.stream(i.getItems()).filter(s -> !isEmptyTag(s)).map(ItemStack::getItem).distinct().toList();
        return new Ing(options, YamcMcp.platform().customIngredient(i), new FromGame(i, regs));
    }

    private record FromGame(Ingredient ingredient, HolderLookup.Provider regs) implements Ing.Match {
        @Override
        public boolean accepts(ItemStack stack) {
            return ingredient.test(stack);
        }

        @Override
        public List<String> tags() {
            return Recipes.tags(ingredient, regs);
        }
    }

    /** NeoForge for 1.21.1 shows a barrier with a name for a tag without items. A real barrier ingredient has no name. */
    private static boolean isEmptyTag(ItemStack s) {
        return s.isEmpty() || s.is(net.minecraft.world.item.Items.BARRIER) && s.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
    }

    /**
     * Tags in an ingredient's codec form: "#tag" strings (1.21.2+) or {"tag": ...} objects (before). Since 1.21.2 a tag is
     * encoded as its items without the registries. An ingredient that cannot be encoded has no tag information.
     */
    private static List<String> tags(Ingredient i, HolderLookup.Provider regs) {
        List<String> out = new ArrayList<>();
        collectTags(Json.encode(Ingredient.CODEC, i, regs), out);
        return out;
    }

    private static void collectTags(JsonElement j, List<String> out) {
        if (j.isJsonPrimitive() && j.getAsString().startsWith("#")) out.add(j.getAsString());
        else if (j.isJsonArray()) for (JsonElement e : (JsonArray) j) collectTags(e, out);
        else if (j.isJsonObject() && ((JsonObject) j).has("tag")) out.add("#" + ((JsonObject) j).get("tag").getAsString());
    }
}
