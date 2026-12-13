package dev.yamc.mcp.tools;

import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.function.Predicate;

/**
 * Moves amounts of items between the open container and the inventory, one after another, by picking stacks up and
 * putting them down. Not by shift-clicking, which in many menus moves things elsewhere.
 */
abstract class MovingTask extends SlotTask {
    /** An amount of matching items to move one way. Counts what it put down, because a machine may use them at once. */
    protected final class Move {
        final Predicate<ItemStack> matches;
        final int wanted;
        final List<Slot> from, to;
        private final int fromBefore, toBefore;
        private int placed;

        Move(Predicate<ItemStack> matches, int wanted, boolean toContainer) {
            this(matches, wanted, toContainer ? inventory() : container, toContainer ? container : inventory());
        }

        /** Between certain slots, such as into a furnace's fuel slot. */
        Move(Predicate<ItemStack> matches, int wanted, List<Slot> from, List<Slot> to) {
            this.matches = matches;
            this.wanted = wanted;
            this.from = from;
            this.to = to;
            fromBefore = count(from);
            toBefore = count(to);
        }

        int count(List<Slot> slots) {
            return SlotTask.count(slots, matches);
        }

        boolean nothingToMove() {
            return fromBefore == 0;
        }

        /** How many arrived. */
        int moved() {
            return count(to) - toBefore;
        }

        /** How many left where they came from. */
        int taken() {
            return fromBefore - count(from);
        }
    }

    /** The open container's own slots. */
    protected final List<Slot> container;
    private List<Move> moves = List.of();
    private int current;

    MovingTask(Guard guard) {
        super(guard);
        if (menu == player.inventoryMenu) throw new ToolException("No container is open. Open one first, e.g. with interact use_on_block.");
        container = menu.slots.stream().filter(s -> !(s.container instanceof Inventory) && !(s instanceof ResultSlot)).toList();
        if (container.isEmpty()) throw new ToolException("The open screen has no container slots.");
    }

    /** Sets what to move, in order. */
    protected final void moves(List<Move> moves) {
        this.moves = List.copyOf(moves);
        current = 0;
    }

    @Override
    protected final Phase begin() {
        return this::take;
    }

    /** What to do when everything was moved: by default, the task is done. It can set more {@link #moves} and return {@link #moving}. */
    protected Phase afterMoves() {
        return done();
    }

    /** The phase that makes the moves that were set. */
    protected final Phase moving() {
        return this::take;
    }

    private Phase take() {
        if (current >= moves.size()) return afterMoves();
        Move m = moves.get(current);
        int left = m.wanted - m.placed;
        if (left <= 0) {
            current++;
            return this::take;
        }
        for (Slot s : m.from) {
            ItemStack in = s.getItem();
            // What is left over could not be put back into an output slot, so one is only taken from if all of it is wanted.
            if (in.isEmpty() || !m.matches.test(in) || !s.mayPickup(player) || !s.mayPlace(in) && in.getCount() > left) continue;
            if (destination(m.to, in) == null) return stop("there is no more room");
            pickUp(s);
            return m.matches.test(menu.getCarried()) ? () -> place(m) : stop("the item could not be picked up");
        }
        return stop(m.count(m.from) == 0 ? "there are no more" : "the rest cannot be taken out, or not in part");
    }

    /** Puts down what is held, as much as is wanted. */
    private Phase place(Move m) {
        ItemStack held = menu.getCarried();
        if (held.isEmpty()) return take();
        if (!m.matches.test(held)) return stop("the cursor holds something else");
        int left = m.wanted - m.placed;
        if (left <= 0) return putDownThen(this::take);
        Slot dest = destination(m.to, held);
        if (dest == null) return stop("there is no more room");
        int before = held.getCount();
        click(dest, before <= left ? 0 : 1, "pickup"); // all of it, or one at a time
        int put = before - menu.getCarried().getCount();
        if (put <= 0) return stop("a slot did not take the item");
        m.placed += put;
        return () -> place(m);
    }
}
