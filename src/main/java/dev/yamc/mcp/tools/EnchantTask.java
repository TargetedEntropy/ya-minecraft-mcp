package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.json.Stacks;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Regs;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Enchants at the open enchanting table: puts in the item and lapis lazuli, waits for the table's three options, picks
 * one, and takes the item back. Client thread.
 */
final class EnchantTask extends MovingTask {
    /** Ticks for the options to arrive after the item is in, and for the item to come back enchanted. */
    private static final int OPTION_TICKS = 40, RESULT_TICKS = 40;

    private final EnchantmentMenu table;
    private final Slot itemSlot, lapisSlot;
    private final @Nullable Integer wanted;
    private final boolean creative = player.getAbilities().instabuild;
    private final int levelsBefore = player.experienceLevel;
    private final ItemStack before;
    private boolean loaded;
    private int option;
    private @Nullable JsonArray options;
    private @Nullable JsonObject enchanted;

    /**
     * @param item   what to enchant, from the inventory; or null for what is in the table
     * @param option which of the three options, 1 to 3; or null for the highest that the player can pay for
     */
    EnchantTask(Guard guard, @Nullable Item item, @Nullable Integer option) {
        super(guard);
        if (!(menu instanceof EnchantmentMenu t)) throw new ToolException("The open screen is not an enchanting table. Open one first (interact use_on_block).");
        table = t;
        wanted = option;
        itemSlot = menu.getSlot(0);
        lapisSlot = menu.getSlot(1);
        List<Move> moves = new ArrayList<>();
        if (item != null) {
            if (itemSlot.hasItem()) throw new ToolException("The table holds " + Regs.name(itemSlot.getItem().getItem()) + ". Take it out first, or call enchant without item.");
            if (SlotTask.count(inventory(), item) == 0) throw new ToolException("The player carries no " + Regs.name(item) + ".");
            moves.add(new Move(s -> s.is(item) && !s.isEnchanted(), 1, inventory(), List.of(itemSlot)));
            before = new ItemStack(item);
        } else {
            if (!itemSlot.hasItem()) throw new ToolException("The table is empty. Give item.");
            before = itemSlot.getItem().copy();
        }
        int lapis = Math.min((option == null ? 3 : option) - lapisSlot.getItem().getCount(), SlotTask.count(inventory(), Items.LAPIS_LAZULI));
        if (lapis > 0) moves.add(new Move(s -> s.is(Items.LAPIS_LAZULI), lapis, inventory(), List.of(lapisSlot)));
        moves(moves);
    }

    /** What is in the table goes back to the inventory when the task ends, however it ends. */
    @Override
    protected List<Slot> temporarySlots() {
        return List.of(itemSlot, lapisSlot);
    }

    @Override
    protected Phase afterMoves() {
        if (loaded) return done();
        loaded = true;
        if (!itemSlot.hasItem()) return stop("the item could not be put in the table");
        return () -> choose(OPTION_TICKS);
    }

    private boolean canPay(int index) {
        int cost = table.costs[index];
        return cost > 0 && (creative || player.experienceLevel >= cost && lapisSlot.getItem().getCount() >= index + 1);
    }

    /** Waits for the options, which the server works out, and picks one. */
    private Phase choose(int ticks) {
        boolean arrived = table.costs[0] > 0 || table.costs[1] > 0 || table.costs[2] > 0;
        if (!arrived) return ticks > 0 ? () -> choose(ticks - 1) : stop("the table offers nothing for this item: it cannot be enchanted here, or already is");
        options = options();
        if (wanted != null) {
            if (!canPay(wanted - 1)) return stop("the player cannot pay for option " + wanted + ": it takes " + table.costs[wanted - 1]
                    + " levels (the player has " + player.experienceLevel + ") and " + wanted + " lapis lazuli");
            option = wanted;
        } else {
            for (int i = 2; i >= 0 && option == 0; i--) if (canPay(i)) option = i + 1;
            if (option == 0) return stop("the player cannot pay for any option: see options (levels: " + player.experienceLevel
                    + ", lapis lazuli in the table: " + lapisSlot.getItem().getCount() + ")");
        }
        if (table.clickMenuButton(player, option - 1)) Ctx.mc().gameMode.handleInventoryButtonClick(menu.containerId, option - 1);
        return () -> result(RESULT_TICKS);
    }

    private JsonArray options() {
        JsonArray out = new JsonArray();
        var registry = Regs.registryOrThrow(player.registryAccess(), Registries.ENCHANTMENT);
        for (int i = 0; i < 3; i++) {
            JsonObject o = new JsonObject();
            o.addProperty("option", i + 1);
            o.addProperty("levels_needed", table.costs[i]);
            o.addProperty("levels_taken", i + 1);
            if (table.enchantClue[i] >= 0) {
                Regs.holder(registry, table.enchantClue[i]).ifPresent(h -> o.addProperty("shows", h.getRegisteredName()));
                o.addProperty("shows_level", table.levelClue[i]);
            }
            out.add(o);
        }
        return out;
    }

    private Phase result(int ticks) {
        ItemStack now = itemSlot.getItem();
        if (!now.isEmpty() && (now.isEnchanted() || !now.is(before.getItem()))) { // a book becomes an enchanted book
            enchanted = Stacks.json(now, false, player.registryAccess());
            return done();
        }
        return ticks > 0 ? () -> result(ticks - 1) : stop("the table did not enchant the item");
    }

    @Override
    protected boolean report(JsonObject o) {
        o.addProperty("item", Regs.name(before.getItem()));
        if (options != null) o.add("options", options);
        if (option > 0) o.addProperty("option", option);
        o.addProperty("levels_before", levelsBefore);
        o.addProperty("levels_after", player.experienceLevel);
        if (enchanted != null) o.add("result", enchanted);
        return enchanted != null && !itemSlot.hasItem();
    }
}
