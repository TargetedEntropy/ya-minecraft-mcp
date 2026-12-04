package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import net.minecraft.world.item.Item;

import java.util.List;

/** Moves an amount of an item between the open container and the inventory. */
final class TransferTask extends MovingTask {
    enum To { CONTAINER, INVENTORY }

    private final Move move;

    TransferTask(Guard guard, Item item, int wanted, To direction) {
        super(guard);
        move = new Move(s -> s.is(item), wanted, direction == To.CONTAINER);
        if (move.nothingToMove()) throw new ToolException("There is none of that item to move.");
        moves(List.of(move));
    }

    @Override
    protected boolean report(JsonObject o) {
        int moved = move.moved(), taken = move.taken();
        o.addProperty("wanted", move.wanted);
        o.addProperty("moved", moved);
        // A machine may use what it is given at once, so also say what left the other side.
        if (taken != moved) o.addProperty("taken_from_source", taken);
        return moved == move.wanted || taken == move.wanted;
    }
}
