package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.planning.Restock;
import dev.yamc.mcp.tasks.Guard;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tops up amounts of items in the inventory from the open container, and can put extras of them back. */
final class RestockTask extends MovingTask {
    /** What to keep: an item or a tag as asked, and the items it stands for. */
    record Keep(String spec, Set<Item> items, int count) {
        boolean matches(ItemStack s) {
            return !s.isEmpty() && items.contains(s.getItem());
        }

        int count(List<Slot> slots) {
            return slots.stream().map(Slot::getItem).filter(this::matches).mapToInt(ItemStack::getCount).sum();
        }
    }

    private final List<Keep> keeps;
    private final Map<Keep, Integer> had = new HashMap<>();
    private final Map<Keep, Move> moveOf = new HashMap<>();

    RestockTask(Guard guard, List<Keep> keeps, boolean putAway) {
        super(guard);
        this.keeps = keeps;
        Map<Keep, Integer> inContainer = new HashMap<>();
        List<Restock.Want<Keep>> wants = new ArrayList<>();
        for (Keep k : keeps) {
            had.put(k, k.count(inventory()));
            inContainer.put(k, k.count(container));
            wants.add(new Restock.Want<>(k, k.count()));
        }
        List<Move> moves = new ArrayList<>();
        for (Restock.Move<Keep> m : Restock.moves(wants, had, inContainer, putAway)) {
            Move move = new Move(m.key()::matches, m.amount(), m.toContainer());
            moveOf.put(m.key(), move);
            moves.add(move);
        }
        moves(moves);
    }

    @Override
    protected boolean report(JsonObject o) {
        boolean all = true;
        JsonArray items = new JsonArray();
        for (Keep k : keeps) {
            JsonObject j = new JsonObject();
            j.addProperty("item", k.spec());
            j.addProperty("keep", k.count());
            j.addProperty("had", had.get(k));
            int now = k.count(inventory());
            j.addProperty("now", now);
            Move m = moveOf.get(k);
            if (m != null && m.moved() != m.wanted) {
                all = false;
                j.addProperty("planned_to_move", m.wanted);
            }
            if (now < k.count()) j.addProperty("short", k.count() - now);
            items.add(j);
        }
        o.add("items", items);
        if (moveOf.isEmpty()) o.addProperty("note", "Nothing had to be moved.");
        return all;
    }
}
