package dev.yamc.mcp.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.yamc.mcp.planning.Need;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Everything the recipe tools read from one recipe, extracted once by {@link Recipes} or {@link RecipeBook} so the tools
 * never touch the recipe API (which changed completely in Minecraft 1.21.2).
 *
 * @param id         for a recipe book entry, one made by {@link BookNames}
 * @param serializer unknown for a recipe book entry
 * @param layout     {@link Layout#NONE} for shapeless and non-crafting recipes
 * @param special    as Minecraft says, to be shown; see the doubts for what it means
 * @param raw        the recipe's codec JSON, or that of its display in the recipe book
 */
public record RecipeView(ResourceLocation id, String type, Optional<String> serializer, String group, RecipeContents contents,
                         Layout layout, boolean special, @Nullable Cooking cooking, Raw raw) {
    /** Encoded each time it is needed: that takes a lot more memory than the recipe. */
    public interface Raw {
        JsonElement encode(HolderLookup.Provider regs);
    }

    public List<Input> inputs() {
        return contents.inputs();
    }

    public List<Output> outputs() {
        return contents.outputs();
    }

    public JsonObject requirements() {
        return contents.requirements();
    }

    public Traits traits() {
        return contents.traits();
    }

    public Doubts doubts() {
        return contents.doubts();
    }

    public List<Optional<Ing>> slots() {
        return layout.slots();
    }

    public int width() {
        return layout.width();
    }

    public int height() {
        return layout.height();
    }

    public record Cooking(int ticks, float experience) {}

    public sealed interface Input {
        long amount();

        /** How likely it is used up, 0 to 1; 0 for something that only has to be present. */
        double chance();

        default boolean kept() {
            return chance() == 0;
        }
    }

    public record ItemInput(Ing items, long amount, double chance) implements Input {}

    /** @param ingredient the fluid ingredient's JSON */
    public record FluidInput(JsonElement ingredient, long amount, double chance) implements Input {}

    public sealed interface Output {
        long amount();

        /** How likely it is made, 0 to 1. */
        double chance();

        default boolean guaranteed() {
            return chance() == 1;
        }
    }

    /** @param item a stack of 1 */
    public record ItemOutput(ItemStack item, long amount, double chance) implements Output {}

    public record FluidOutput(String id, long amount, double chance) implements Output {}

    public boolean shaped() {
        return width() > 0;
    }

    public List<ItemInput> itemInputs() {
        return inputs().stream().filter(ItemInput.class::isInstance).map(ItemInput.class::cast).toList();
    }

    public List<ItemOutput> itemOutputs() {
        return outputs().stream().filter(ItemOutput.class::isInstance).map(ItemOutput.class::cast).toList();
    }

    /** The item inputs, to plan with. */
    public List<Need<Item>> needs() {
        record Key(Set<Item> options, @Nullable Integer custom) {}
        return itemInputs().stream().map(in -> new Need<>(
                new Key(Set.copyOf(in.items().options()), in.items().custom() == null ? null : in.items().custom().identity()),
                in.items().options(), in.amount(), in.kept())).toList();
    }

    /** How many of an item each craft is sure to make. */
    public long certainYield(Item item) {
        return itemOutputs().stream().filter(o -> o.guaranteed() && o.item().is(item)).mapToLong(Output::amount).sum();
    }

    /** The first item this is sure to make, with its amount, or EMPTY. */
    public ItemStack result() {
        for (ItemOutput o : itemOutputs()) if (o.guaranteed()) return o.item().copyWithCount((int) Math.min(Integer.MAX_VALUE, o.amount()));
        return ItemStack.EMPTY;
    }

    /** Why the recipe cannot be used to work out what to craft, if it cannot. */
    public Optional<Blocker> blocker() {
        if (!doubts().canBePlannedWith()) return Optional.of(new Blocker(Blocker.Reason.NOT_FULLY_READ, doubts().possiblyIncomplete()));
        if (inputs().stream().anyMatch(FluidInput.class::isInstance)) return Optional.of(new Blocker(Blocker.Reason.NEEDS_FLUIDS));
        if (inputs().isEmpty()) return Optional.of(new Blocker(Blocker.Reason.NO_INPUTS));
        if (result().isEmpty()) return Optional.of(new Blocker(Blocker.Reason.NOTHING_CERTAIN));
        return Optional.empty();
    }

    /** Why the recipe cannot be used to make one of its outputs, if it cannot. */
    public Optional<Blocker> blockerFor(Item item) {
        return blocker().or(() -> certainYield(item) > 0 ? Optional.empty() : Optional.of(new Blocker(Blocker.Reason.ONLY_BY_CHANCE)));
    }
}
