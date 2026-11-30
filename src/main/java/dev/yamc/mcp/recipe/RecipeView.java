package dev.yamc.mcp.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.yamc.mcp.planning.Need;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Everything the recipe tools read from one recipe, extracted once by {@link Recipes} so the tools
 * never touch the recipe API (which changed completely in Minecraft 1.21.2).
 *
 * @param inputs       what one craft takes
 * @param outputs      what one craft makes; empty when it is not known
 * @param requirements what it needs besides its inputs (heat, energy, duration, ...)
 * @param coverage     how much of the recipe inputs and outputs are; what decides whether it can be planned with
 * @param gaps         why coverage is not COMPLETE, to be shown; empty when it is
 * @param slots        shaped: the width x height grid, row by row, with nothing in empty cells; otherwise no cells
 * @param width        0 for shapeless and non-crafting recipes
 * @param special      as Minecraft says, to be shown; see coverage for what it means
 * @param recipe       the recipe itself, for its codec JSON
 */
public record RecipeView(ResourceLocation id, String type, String serializer, String group, List<Input> inputs,
                         List<Output> outputs, JsonObject requirements, Coverage coverage, List<String> gaps,
                         List<Optional<Ing>> slots, int width, int height, boolean special, @Nullable Cooking cooking, Recipe<?> recipe) {
    public enum Coverage {
        /** Everything the recipe takes and makes. */
        COMPLETE,
        /** What Minecraft's recipe API shows of a recipe it may not show all of. Can be planned with, with a warning. */
        UNVERIFIED,
        /** Something is known to be left out, or to depend on the items used. Not to be planned with. */
        PARTIAL;

        /** Of a recipe read through Minecraft's recipe API. */
        static Coverage ofApi(boolean special, boolean matchesNothing, List<String> gaps) {
            return special || matchesNothing ? PARTIAL : gaps.isEmpty() ? COMPLETE : UNVERIFIED;
        }

        /** Of a recipe read by a {@link RecipeReader}, which reports everything it leaves out. */
        static Coverage ofReader(List<String> gaps) {
            return gaps.isEmpty() ? COMPLETE : PARTIAL;
        }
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
        return width > 0;
    }

    public List<ItemInput> itemInputs() {
        return inputs.stream().filter(ItemInput.class::isInstance).map(ItemInput.class::cast).toList();
    }

    public List<ItemOutput> itemOutputs() {
        return outputs.stream().filter(ItemOutput.class::isInstance).map(ItemOutput.class::cast).toList();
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
        if (coverage == Coverage.PARTIAL) return Optional.of(new Blocker(Blocker.Reason.NOT_FULLY_READ, gaps));
        if (inputs.stream().anyMatch(FluidInput.class::isInstance)) return Optional.of(new Blocker(Blocker.Reason.NEEDS_FLUIDS));
        if (inputs.isEmpty()) return Optional.of(new Blocker(Blocker.Reason.NO_INPUTS));
        if (result().isEmpty()) return Optional.of(new Blocker(Blocker.Reason.NOTHING_CERTAIN));
        return Optional.empty();
    }

    /** Why the recipe cannot be used to make one of its outputs, if it cannot. */
    public Optional<Blocker> blockerFor(Item item) {
        return blocker().or(() -> certainYield(item) > 0 ? Optional.empty() : Optional.of(new Blocker(Blocker.Reason.ONLY_BY_CHANCE)));
    }
}
