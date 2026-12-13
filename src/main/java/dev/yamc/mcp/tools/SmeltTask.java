package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Mc;
import dev.yamc.mcp.util.Regs;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Smelts in the open furnace, smoker or blast furnace: takes out what is done, puts in the input and enough fuel, waits
 * until it is cooked and takes the results. Without an input it only takes what is done. Client thread.
 */
final class SmeltTask extends MovingTask {
    /** Ticks with something to cook and nothing cooking before giving up: it starts in the tick after loading. */
    private static final int IDLE_TICKS = 60;
    /** Ticks to wait after the last item was cooked, for its result to arrive. */
    private static final int RESULT_TICKS = 3;
    /** Coal's burn time: fuels that burn longer (a lava bucket, a block of coal) are only used when named. */
    private static final int COAL_TICKS = 1600;

    private enum Stage { LOADING, COOKING, TAKING_SOME, TAKING_LAST }

    private final AbstractFurnaceMenu furnace;
    private final Slot input, fuelSlot, result;
    private final @Nullable Item item;
    private final @Nullable Item fuel;
    private final int count, fuelCount;
    private final boolean wait;
    private final Map<Item, Integer> before = Inventories.counts(player.getInventory(), false);
    private final int inputBefore;
    private Stage stage = Stage.LOADING;
    private int idle;

    /**
     * @param item      what to smelt, or null to only take out what is done
     * @param fuel      the fuel to add, or null for the best that is carried
     * @param fuelCount how many of the fuel to add, or -1 for as many as the input needs
     */
    SmeltTask(Guard guard, @Nullable Item item, int count, @Nullable Item fuel, int fuelCount, boolean wait) {
        super(guard);
        if (!(menu instanceof AbstractFurnaceMenu f))
            throw new ToolException("The open screen is not a furnace, smoker or blast furnace. Open one first (interact use_on_block).");
        furnace = f;
        input = menu.getSlot(0);
        fuelSlot = menu.getSlot(1);
        result = menu.getSlot(2);
        this.item = item;
        this.wait = wait;
        inputBefore = input.getItem().getCount();
        List<Move> moves = new ArrayList<>();
        if (result.hasItem()) moves.add(takeResult());
        if (item == null) {
            this.count = this.fuelCount = 0;
            this.fuel = null;
            if (!result.hasItem() && !input.hasItem()) throw new ToolException("The furnace is empty. Give item to smelt something.");
        } else {
            int carried = SlotTask.count(inventory(), item);
            if (carried == 0) throw new ToolException("The player carries no " + Regs.name(item) + ".");
            if (input.hasItem() && !input.getItem().is(item))
                throw new ToolException("The furnace's input holds " + Regs.name(input.getItem().getItem()) + ". Take it out first (transfer_items).");
            int room = new ItemStack(item).getMaxStackSize() - inputBefore;
            if (room <= 0) throw new ToolException("The furnace's input is full. Call smelt without item to wait for it and take the results.");
            this.count = Math.min(count, Math.min(carried, room));
            moves.add(new Move(s -> s.is(item), this.count, inventory(), List.of(input)));
            this.fuel = fuelCount == 0 ? null : fuel != null ? checked(fuel) : bestFuel();
            this.fuelCount = this.fuel == null ? 0 : fuelCount > 0 ? fuelCount : fuelNeeded(this.fuel);
            if (this.fuelCount > 0) {
                Item with = this.fuel;
                moves.add(new Move(s -> s.is(with), this.fuelCount, inventory(), List.of(fuelSlot)));
            }
        }
        moves(moves);
    }

    private Move takeResult() {
        return new Move(s -> !s.isEmpty(), result.getItem().getCount(), List.of(result), inventory());
    }

    private Item checked(Item fuel) {
        if (!fuelSlot.mayPlace(new ItemStack(fuel))) throw new ToolException(Regs.name(fuel) + " is not a fuel here.");
        if (SlotTask.count(inventory(), fuel) == 0) throw new ToolException("The player carries no " + Regs.name(fuel) + ".");
        if (fuelSlot.hasItem() && !fuelSlot.getItem().is(fuel))
            throw new ToolException("The fuel slot holds " + Regs.name(fuelSlot.getItem().getItem()) + ". Use that as fuel, or take it out first.");
        return fuel;
    }

    private int burnTicks(Item fuel) {
        return Mc.burnTicks(Ctx.level(), new ItemStack(fuel));
    }

    /**
     * The carried fuel that is enough for the whole input, or else the one that cooks most of it: three sticks do not
     * cook three items. Of those, the one that burns longest, up to coal, and then what there is most of. A fuel whose
     * burn time only the server knows comes after one that is known to be enough. Not what is being smelted, nor tools,
     * buckets and the like. Null if the furnace has fuel of another kind already, which is then used.
     */
    @Nullable
    private Item bestFuel() {
        if (fuelSlot.hasItem()) return SlotTask.count(inventory(), fuelSlot.getItem().getItem()) > 0 ? fuelSlot.getItem().getItem() : null;
        return inventory().stream().map(Slot::getItem)
                .filter(s -> !s.isEmpty() && !s.is(item) && s.getMaxStackSize() > 1 && fuelSlot.mayPlace(s))
                .map(ItemStack::getItem).distinct()
                .filter(i -> burnTicks(i) <= COAL_TICKS)
                .max(Comparator.<Item>comparingInt(this::cooks).thenComparingInt(this::burnTicks).thenComparingInt(i -> SlotTask.count(inventory(), i)))
                .orElseGet(() -> {
                    if (furnace.isLit()) return null;
                    throw new ToolException("The player carries no fuel (coal, charcoal, wood, ...), and the furnace has none. Give fuel to name one.");
                });
    }

    /** How many ticks the input needs to cook. */
    private int cookTicks() {
        return (inputBefore + count) * (furnace instanceof FurnaceMenu ? 200 : 100); // smokers and blast furnaces are twice as fast
    }

    /** How much of the cooking the carried amount of a fuel does, in ticks; a little less than all of it if that is not known. */
    private int cooks(Item fuel) {
        int burn = burnTicks(fuel), needed = cookTicks();
        return burn <= 0 ? needed - 1 : Math.min(needed, burn * SlotTask.count(inventory(), fuel));
    }

    /** How many of a fuel the input needs, less what is in the fuel slot already. All that is carried if its burn time is not known. */
    private int fuelNeeded(Item fuel) {
        int carried = SlotTask.count(inventory(), fuel), burn = burnTicks(fuel);
        if (burn <= 0) return Math.min(carried, count);
        int needed = (int) Math.ceil((double) cookTicks() / burn) - (fuelSlot.getItem().is(fuel) ? fuelSlot.getItem().getCount() : 0);
        int room = fuelSlot.hasItem() ? fuelSlot.getItem().getMaxStackSize() - fuelSlot.getItem().getCount() : new ItemStack(fuel).getMaxStackSize();
        return Math.max(0, Math.min(needed, Math.min(carried, room)));
    }

    @Override
    protected Phase afterMoves() {
        return switch (stage) {
            case LOADING -> {
                stage = Stage.COOKING;
                yield wait || item == null && !input.hasItem() ? this::cooking : done();
            }
            case TAKING_SOME -> {
                stage = Stage.COOKING;
                yield this::cooking;
            }
            case COOKING, TAKING_LAST -> done();
        };
    }

    private Phase cooking() {
        if (!input.hasItem()) return lastResult(RESULT_TICKS);
        if (result.hasItem() && result.getItem().getCount() >= result.getItem().getMaxStackSize()) return take(Stage.TAKING_SOME);
        float progress = furnace.getBurnProgress(); // of the item that is cooking
        if (progress > 0) idle = 0;
        else if (++idle > IDLE_TICKS)
            return stop(!furnace.isLit() && !fuelSlot.hasItem() ? "the fuel ran out"
                    : "nothing is cooking: this cannot be smelted here, the fuel is not accepted, or the result slot holds something else");
        return this::cooking;
    }

    private Phase lastResult(int ticks) {
        if (ticks > 0) return () -> lastResult(ticks - 1);
        return result.hasItem() ? take(Stage.TAKING_LAST) : done();
    }

    private Phase take(Stage next) {
        stage = next;
        moves(List.of(takeResult()));
        return moving();
    }

    @Override
    protected boolean report(JsonObject o) {
        Map<Item, Integer> after = Inventories.counts(player.getInventory(), false);
        if (item != null) {
            o.addProperty("item", Regs.name(item));
            o.addProperty("loaded", Math.max(0, before.getOrDefault(item, 0) - after.getOrDefault(item, 0)));
            if (fuel != null) {
                o.addProperty("fuel", Regs.name(fuel));
                o.addProperty("fuel_added", Math.max(0, before.getOrDefault(fuel, 0) - after.getOrDefault(fuel, 0)));
            }
        }
        o.add("taken", CollectDropsTask.gained(before, after));
        o.addProperty("left_in_input", input.getItem().getCount());
        o.addProperty("left_in_result", result.getItem().getCount());
        o.addProperty("burning", furnace.isLit());
        boolean empty = !input.hasItem() && !result.hasItem();
        if (!empty && !wait) o.addProperty("note", "It is still cooking. Call smelt without item later to take the results.");
        if (wait) return empty;
        return item != null ? input.getItem().getCount() >= inputBefore + count : !result.hasItem();
    }
}
