package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * Moves an amount of an item between the open container and the inventory by picking stacks up and putting them down.
 * Not by shift-clicking, which in many menus moves things elsewhere.
 */
final class TransferTask extends SlotTask {
    enum To { CONTAINER, INVENTORY }

    private final Item item;
    private final int wanted;
    private final List<Slot> from, to;
    private final int fromBefore, toBefore;
    /** How many were put down. Counted here, because a machine may use them at once. */
    private int placed;

    TransferTask(Guard guard, Item item, int wanted, To direction) {
        super(guard);
        this.item = item;
        this.wanted = wanted;
        if (menu == player.inventoryMenu) throw new ToolException("No container is open. Open one first, e.g. with interact use_on_block.");
        List<Slot> container = menu.slots.stream().filter(s -> !(s.container instanceof Inventory) && !(s instanceof ResultSlot)).toList();
        if (container.isEmpty()) throw new ToolException("The open screen has no container slots.");
        from = direction == To.CONTAINER ? inventory() : container;
        to = direction == To.CONTAINER ? container : inventory();
        fromBefore = count(from, item);
        toBefore = count(to, item);
        if (fromBefore == 0) throw new ToolException("There is none of that item to move.");
    }

    @Override
    protected Phase begin() {
        return this::take;
    }

    private Phase take() {
        int left = wanted - placed;
        if (left <= 0) return done();
        for (Slot s : from) {
            ItemStack in = s.getItem();
            // What is left over could not be put back into an output slot, so one is only taken from if all of it is wanted.
            if (!in.is(item) || !s.mayPickup(player) || !s.mayPlace(in) && in.getCount() > left) continue;
            if (destination(to, in) == null) return stop("there is no more room");
            pickUp(s);
            return menu.getCarried().is(item) ? this::place : stop("the item could not be picked up");
        }
        return stop(count(from, item) == 0 ? "there are no more" : "the rest cannot be taken out, or not in part");
    }

    /** Puts down what is held, as much as is wanted. */
    private Phase place() {
        ItemStack held = menu.getCarried();
        if (held.isEmpty()) return take();
        if (!held.is(item)) return stop("the cursor holds something else");
        int left = wanted - placed;
        if (left <= 0) return putDownThen(this::take);
        Slot dest = destination(to, held);
        if (dest == null) return stop("there is no more room");
        int before = held.getCount();
        click(dest, before <= left ? 0 : 1, "pickup"); // all of it, or one at a time
        int put = before - menu.getCarried().getCount();
        if (put <= 0) return stop("a slot did not take the item");
        placed += put;
        return this::place;
    }

    @Override
    protected boolean report(JsonObject o) {
        int moved = count(to, item) - toBefore, taken = fromBefore - count(from, item);
        o.addProperty("wanted", wanted);
        o.addProperty("moved", moved);
        // A machine may use what it is given at once, so also say what left the other side.
        if (taken != moved) o.addProperty("taken_from_source", taken);
        return moved == wanted || taken == wanted;
    }
}
