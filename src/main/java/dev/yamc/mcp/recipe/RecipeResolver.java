package dev.yamc.mcp.recipe;

import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.util.Json;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Reads recipes with a {@link RecipeReader}, and turns the JSON it finds into items. */
final class RecipeResolver {
    /** The readers and recipe types whose failure was logged: there can be thousands of recipes of a type. */
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private final RegistryOps<JsonElement> ops;
    private final HolderLookup.Provider regs;

    RecipeResolver(HolderLookup.Provider regs) {
        this.regs = regs;
        ops = RegistryOps.create(JsonOps.INSTANCE, regs);
    }

    /** @param type the recipe's type, for the log */
    RecipeContents read(RecipeReader reader, String type, Recipe<?> recipe) {
        RawRecipe raw = readRaw(reader, type, recipe);
        List<RecipeView.Input> inputs = new ArrayList<>();
        for (RawRecipe.Input input : raw.inputs()) {
            switch (input) {
                case RawRecipe.FluidInput f -> inputs.add(new RecipeView.FluidInput(f.ingredient(), f.amount(), f.chance()));
                case RawRecipe.ItemInput i -> parse(Ingredient.CODEC, i.ingredient()).map(x -> Recipes.ing(x, regs)).ifPresentOrElse(ing -> {
                    inputs.add(new RecipeView.ItemInput(ing, i.amount(), i.chance()));
                    if (ing.matchesNothing()) raw.gap(RecipeContents.NO_MATCH);
                }, () -> raw.gap("an ingredient that could not be read"));
            }
        }
        List<RecipeView.Output> outputs = new ArrayList<>();
        for (RawRecipe.Output output : raw.outputs()) {
            switch (output) {
                case RawRecipe.FluidOutput f -> outputs.add(new RecipeView.FluidOutput(f.id(), f.amount(), f.chance()));
                case RawRecipe.ItemOutput i -> parse(ItemStack.CODEC, i.stack()).filter(s -> !s.isEmpty()).ifPresentOrElse(
                        stack -> outputs.add(new RecipeView.ItemOutput(stack.copyWithCount(1), i.amount(), i.chance())),
                        () -> raw.gap("a result that could not be read"));
            }
        }
        // Traits refer to inputs by index, so they are wrong if one could not be read.
        Traits traits = inputs.size() == raw.inputs().size() ? raw.traits() : Traits.NONE;
        return new RecipeContents(List.copyOf(inputs), List.copyOf(outputs), raw.requirements(), traits, raw.doubts());
    }

    private RawRecipe readRaw(RecipeReader reader, String type, Recipe<?> recipe) {
        JsonElement json = Json.encode(Recipes.codec(), recipe, regs);
        if (!json.isJsonObject()) return unreadable("the recipe could not be encoded");
        try {
            return reader.read(json.getAsJsonObject());
        } catch (RuntimeException e) { // a format this reader does not know, or a bug in it
            if (LOGGED.add(reader.getClass().getSimpleName() + " " + type))
                YamcMcp.LOGGER.warn("{} could not read a {} recipe (more of these are not logged): {}", reader.getClass().getSimpleName(), type, json, e);
            return unreadable("the recipe is in an unknown format");
        }
    }

    private static RawRecipe unreadable(String why) {
        RawRecipe raw = new RawRecipe();
        raw.gap(why);
        return raw;
    }

    private <T> Optional<T> parse(Codec<T> codec, JsonElement json) {
        try {
            return codec.parse(ops, json).result();
        } catch (RuntimeException e) { // some modded codecs throw instead
            return Optional.empty();
        }
    }
}
