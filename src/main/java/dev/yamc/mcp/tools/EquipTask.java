package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Regs;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Puts carried items on: the best armour for each empty or worse slot, or one item where it belongs or in a hand. What
 * was worn goes where the new piece was. Client thread, with the player's own inventory.
 */
final class EquipTask extends SlotTask {
    /** Where an item can be put, with its slot in the inventory menu. */
    enum Where {
        HEAD(EquipmentSlot.HEAD, 5), CHEST(EquipmentSlot.CHEST, 6), LEGS(EquipmentSlot.LEGS, 7), FEET(EquipmentSlot.FEET, 8),
        OFF_HAND(EquipmentSlot.OFFHAND, 45), MAIN_HAND(EquipmentSlot.MAINHAND, -1);

        final EquipmentSlot slot;
        final int menuSlot;

        Where(EquipmentSlot slot, int menuSlot) {
            this.slot = slot;
            this.menuSlot = menuSlot;
        }

        static Where of(EquipmentSlot slot) {
            for (Where w : values()) if (w.slot == slot) return w;
            return MAIN_HAND; // a body slot of an animal: not the player's
        }
    }

    /** An item to move, from the main inventory's slot. */
    private record Move(int inventorySlot, Item item, Where to) {}

    private final List<Move> moves = new ArrayList<>();
    private int current;

    /**
     * @param item what to put on, or null for the best armour carried
     * @param to   where, or null for where the item belongs
     */
    EquipTask(Guard guard, @Nullable Item item, @Nullable Where to) {
        super(guard);
        if (menu != player.inventoryMenu) throw new ToolException("A container is open. Close it first (close_screen).");
        List<ItemStack> main = Inventories.main(player.getInventory());
        if (item == null) {
            if (to != null) throw new ToolException("Give item with slot.");
            for (EquipmentSlot slot : Inventories.ARMOR) {
                double best = armor(player.getItemBySlot(slot), slot);
                int from = -1;
                for (int i = 0; i < main.size(); i++) {
                    ItemStack s = main.get(i);
                    if (s.isEmpty() || player.getEquipmentSlotForItem(s) != slot || armor(s, slot) <= best) continue;
                    best = armor(s, slot);
                    from = i;
                }
                if (from >= 0) moves.add(new Move(from, main.get(from).getItem(), Where.of(slot)));
            }
            if (moves.isEmpty()) throw new ToolException("The player carries no armour that is better than what is worn.");
            return;
        }
        int from = -1;
        for (int i = 0; i < main.size() && from < 0; i++) if (main.get(i).is(item)) from = i;
        Where belongs = Where.of(player.getEquipmentSlotForItem(new ItemStack(item)));
        Where where = to == null ? belongs : to;
        if (player.getItemBySlot(where.slot).is(item)) throw new ToolException("The player already has " + Regs.name(item) + " there (" + Args.name(where) + ").");
        if (from < 0) throw new ToolException("The player carries no " + Regs.name(item) + " in the hotbar or inventory.");
        if (where.menuSlot >= 0 && where != Where.OFF_HAND && where != belongs)
            throw new ToolException(Regs.name(item) + " cannot be worn there (" + Args.name(where) + ")."
                    + (belongs.menuSlot >= 0 ? " It belongs in " + Args.name(belongs) + "." : ""));
        moves.add(new Move(from, item, where));
    }

    /** How much an item protects in a slot: its armour, and half its toughness. */
    private static double armor(ItemStack s, EquipmentSlot slot) {
        double[] value = {0};
        s.forEachModifier(slot, (attribute, modifier) -> {
            if (modifier.operation() != AttributeModifier.Operation.ADD_VALUE) return;
            if (attribute.value() == Attributes.ARMOR.value()) value[0] += modifier.amount();
            else if (attribute.value() == Attributes.ARMOR_TOUGHNESS.value()) value[0] += modifier.amount() / 2;
        });
        return value[0];
    }

    /** The inventory menu's slot of one of the main inventory. */
    private Slot source(int inventorySlot) {
        return menu.slots.get(inventorySlot < 9 ? 36 + inventorySlot : inventorySlot);
    }

    @Override
    protected Phase begin() {
        return next();
    }

    private Phase next() {
        if (current >= moves.size()) return done();
        Move m = moves.get(current++);
        if (m.to == Where.MAIN_HAND)
            return Hands.bring(Ctx.mc(), player, s -> s.is(m.item)) instanceof Hands.Brought.Missing ? stop("the item is no longer carried") : this::next;
        Slot from = source(m.inventorySlot);
        if (!from.getItem().is(m.item)) return stop("the item is no longer where it was");
        pickUp(from);
        return () -> putOn(m);
    }

    /** Puts down what is held where it goes, which picks up what was there. */
    private Phase putOn(Move m) {
        if (!menu.getCarried().is(m.item)) return stop("the item could not be picked up");
        Slot to = menu.slots.get(m.to.menuSlot);
        click(to, 0, "pickup");
        if (!to.getItem().is(m.item)) return stop("the slot did not take the item");
        return putDownThen(this::next);
    }

    @Override
    protected boolean report(JsonObject o) {
        JsonArray equipped = new JsonArray();
        boolean all = true;
        for (Move m : moves) {
            boolean there = player.getItemBySlot(m.to.slot).is(m.item);
            all &= there;
            JsonObject e = new JsonObject();
            e.addProperty("item", Regs.name(m.item));
            e.addProperty("slot", Args.name(m.to));
            e.addProperty("equipped", there);
            equipped.add(e);
        }
        o.add("items", equipped);
        o.addProperty("armor_points", player.getArmorValue());
        return all;
    }
}
