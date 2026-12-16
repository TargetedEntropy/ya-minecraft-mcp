package dev.yamc.mcp.tools;

import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import com.google.gson.JsonObject;
import dev.yamc.mcp.json.Stacks;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Clearing;
import dev.yamc.mcp.tasks.Guard;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.BooleanSupplier;

/**
 * A task that moves items between the slots of the open menu, with at most one click per tick. When it ends, it puts down
 * what it holds and empties its {@link #temporarySlots}. Client thread.
 */
abstract class SlotTask extends PhasedTask {
    /** Where what is held should be put down. */
    private sealed interface Held {
        record Origin(Slot slot) implements Held {}

        /** Anywhere in the inventory. */
        record Store() implements Held {}
    }

    protected final LocalPlayer player = Ctx.player();
    protected final AbstractContainerMenu menu = player.containerMenu;
    private Held held = new Held.Store();

    SlotTask(Guard guard) {
        super(guard);
        putDownLeftOver();
    }

    /**
     * Puts down what an earlier task or click left on the cursor, as a player does before anything else: nothing shows it
     * while no screen is open, and every later inventory task would refuse to start.
     */
    private void putDownLeftOver() {
        for (int i = 0; i < 4 && !menu.getCarried().isEmpty(); i++) {
            int before = menu.getCarried().getCount();
            if (!putDown() || menu.getCarried().getCount() == before) break;
        }
        ItemStack left = menu.getCarried();
        if (!left.isEmpty())
            throw new ToolException("The cursor is holding " + left.getCount() + " " + Regs.name(left.getItem())
                    + " and there is no room for it in the inventory. Make room, or put it down with container_click.");
    }

    /** Slots the task fills for a while, to be emptied into the inventory when it ends. */
    protected List<Slot> temporarySlots() {
        return List.of();
    }

    /** Adds the result, read after the server had time to answer, and returns whether the task did what was asked. */
    protected abstract boolean report(JsonObject o);

    @Override
    protected final BooleanSupplier cleanUp() {
        Clearing clearing = clearing();
        return () -> guard.sameMenu() && clearing.click();
    }

    @Override
    protected final JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        o.addProperty("input_sent", true);
        o.addProperty("confirmed", guard.sameMenu() && report(o));
        if (stopped != null) o.addProperty("stopped", stopped);
        if (!guard.sameMenu()) o.addProperty("note", "The menu is not open any more, so the result could not be checked. Look at the inventory.");
        else if (!menu.getCarried().isEmpty()) o.add("still_held", Stacks.json(menu.getCarried(), false, player.registryAccess()));
        return o;
    }

    /** Puts down what is held and empties the {@link #temporarySlots}. */
    protected final Clearing clearing() {
        return new Clearing(4 * (1 + temporarySlots().size()), () -> menu.getCarried().getCount(), this::putDown, this::pickUpTemporary);
    }

    private boolean pickUpTemporary() {
        for (Slot s : temporarySlots()) {
            if (!s.hasItem() || destination(inventory(), s.getItem()) == null) continue;
            held = new Held.Store();
            click(s, 0, "pickup");
            if (!menu.getCarried().isEmpty()) return true; // or else try the next one
        }
        return false;
    }

    // ------------------------------------------------------------------ clicks

    protected final void click(Slot slot, int button, String type) {
        McClient.containerClick(Ctx.mc(), player, menu.containerId, slot.index, button, type);
    }

    /** Picks up a slot's whole stack; what is left of it goes back there. */
    protected final void pickUp(Slot slot) {
        held = new Held.Origin(slot);
        click(slot, 0, "pickup");
    }

    /** Puts down what is held where it belongs, or else anywhere in the inventory. Returns false if there is no room. */
    private boolean putDown() {
        ItemStack stack = menu.getCarried();
        Slot to = held instanceof Held.Origin o && hasRoom(o.slot, stack) ? o.slot : destination(inventory(), stack);
        if (to == null) return false;
        click(to, 0, "pickup");
        return true;
    }

    /** Puts down all of what is held, then goes on. */
    protected final Phase putDownThen(Phase next) {
        return () -> {
            int before = menu.getCarried().getCount();
            if (before == 0) return next;
            if (!putDown() || menu.getCarried().getCount() == before) return stop("what was held could not be put back");
            return menu.getCarried().isEmpty() ? next : putDownThen(next);
        };
    }

    // ------------------------------------------------------------------ slots

    /** The hotbar and main inventory, without armor and offhand. */
    protected final List<Slot> inventory() {
        return menu.slots.stream().filter(s -> s.container instanceof Inventory && s.getContainerSlot() < 36).toList();
    }

    private static boolean hasRoom(Slot s, ItemStack stack) {
        if (s instanceof ResultSlot || !s.mayPlace(stack)) return false;
        ItemStack in = s.getItem();
        return in.isEmpty() || ItemStack.isSameItemSameComponents(in, stack) && in.getCount() < Math.min(in.getMaxStackSize(), s.getMaxStackSize(stack));
    }

    /** A slot with room for some of a stack, if possible one that already holds the same. */
    @Nullable
    protected static Slot destination(List<Slot> slots, ItemStack stack) {
        Slot empty = null;
        for (Slot s : slots) {
            if (!hasRoom(s, stack)) continue;
            if (s.hasItem()) return s;
            if (empty == null) empty = s;
        }
        return empty;
    }

    protected static int count(List<Slot> slots, Item item) {
        return count(slots, s -> s.is(item));
    }

    /** How many items in these slots match. */
    protected static int count(List<Slot> slots, Predicate<ItemStack> matches) {
        return slots.stream().map(Slot::getItem).filter(matches).mapToInt(ItemStack::getCount).sum();
    }
}
