package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.json.Stacks;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.planning.AnvilPlanner;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Regs;
import net.minecraft.network.protocol.game.ServerboundRenameItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Combines two items in the open anvil, or renames one: puts them in, reads what it costs, and takes the result if the
 * player can pay. One step of an enchanting plan. Client thread.
 */
final class AnvilTask extends SlotTask {
    /** Ticks for the result to show after the items are in: the server works it out. */
    private static final int RESULT_TICKS = 30;

    /**
     * Which carried stack to use.
     *
     * @param enchantment an enchantment it must have (a book: stored in it), or null for any
     */
    record Pick(Item item, @Nullable ResourceLocation enchantment) {
        boolean matches(ItemStack s) {
            return s.is(item) && (enchantment == null
                    || EnchantmentHelper.getEnchantmentsForCrafting(s).keySet().stream().anyMatch(h -> h.is(enchantment)));
        }

        @Override
        public String toString() {
            return Regs.name(item) + (enchantment == null ? "" : " with " + enchantment);
        }
    }

    private final AnvilMenu anvil;
    private final Slot left, right, result;
    private final Slot fromLeft;
    private final @Nullable Slot fromRight;
    private final @Nullable String name;
    private final boolean creative = player.getAbilities().instabuild;
    private final int levelsBefore = player.experienceLevel;
    private int cost = -1;
    private @Nullable JsonObject made;
    private boolean taken;

    /** @param right what to combine it with, or null to only rename */
    AnvilTask(Guard guard, Pick left, @Nullable Pick right, @Nullable String name) {
        super(guard);
        if (!(menu instanceof AnvilMenu a)) throw new ToolException("The open screen is not an anvil. Open one first (interact use_on_block).");
        anvil = a;
        this.name = name;
        this.left = menu.getSlot(0);
        this.right = menu.getSlot(1);
        result = menu.getSlot(2);
        if (this.left.hasItem() || this.right.hasItem()) throw new ToolException("The anvil is not empty. Take the items out first (transfer_items).");
        fromLeft = find(left, null);
        fromRight = right == null ? null : find(right, fromLeft);
    }

    private Slot find(Pick pick, @Nullable Slot not) {
        return inventory().stream().filter(s -> s != not && pick.matches(s.getItem())).findFirst()
                .orElseThrow(() -> new ToolException("The player carries no " + pick + (not == null ? "" : " besides the first item") + "."));
    }

    /** What is left in the anvil goes back to the inventory when the task ends. */
    @Override
    protected List<Slot> temporarySlots() {
        return List.of(left, right);
    }

    @Override
    protected Phase begin() {
        return put(fromLeft, left, () -> fromRight == null ? rename() : put(fromRight, right, this::rename));
    }

    private Phase put(Slot from, Slot to, java.util.function.Supplier<Phase> then) {
        pickUp(from);
        if (menu.getCarried().isEmpty()) return stop("an item could not be picked up");
        return () -> {
            click(to, 0, "pickup");
            return menu.getCarried().isEmpty() ? then.get() : stop("the anvil did not take an item");
        };
    }

    private Phase rename() {
        if (name != null) {
            anvil.setItemName(name);
            Ctx.connection().send(new ServerboundRenameItemPacket(name));
        }
        return () -> await(RESULT_TICKS);
    }

    private Phase await(int ticks) {
        if (!result.hasItem()) return ticks > 0 ? () -> await(ticks - 1) : stop("the anvil makes nothing of these: they cannot be combined");
        cost = anvil.getCost();
        made = Stacks.json(result.getItem(), false, player.registryAccess());
        if (!creative && cost >= AnvilPlanner.TOO_EXPENSIVE) return stop("it would take " + cost + " levels, which the anvil refuses (Too Expensive!)");
        if (!creative && player.experienceLevel < cost) return stop("it takes " + cost + " levels, and the player has " + player.experienceLevel);
        pickUp(result);
        if (menu.getCarried().isEmpty()) return stop("the result could not be taken");
        taken = true;
        return putDownThen(this::done);
    }

    @Override
    protected boolean report(JsonObject o) {
        if (cost >= 0) o.addProperty("levels", cost);
        o.addProperty("levels_before", levelsBefore);
        o.addProperty("levels_after", player.experienceLevel);
        if (made != null) o.add(taken ? "result" : "would_make", made);
        return taken;
    }
}
