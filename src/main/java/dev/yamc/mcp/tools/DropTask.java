package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Regs;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.function.Predicate;

/**
 * Throws carried items away from the inventory, as a player with a full inventory does: whole stacks while more than a
 * stack is to go, then one at a time. Keeps a number if asked. One click per tick. Client thread.
 */
final class DropTask extends SlotTask {
    /** At most this many clicks: a stack is one, single items one each. */
    private static final int MAX_CLICKS = 200;
    /** Ticks to wait for the server to say what is left. */
    private static final int WAIT_TICKS = 20;

    private final Predicate<ItemStack> matches;
    private final String what;
    private final int before, toDrop;
    private int clicks;

    /**
     * @param keep  how many to keep
     * @param count at most this many to drop, or null for all but those kept
     */
    DropTask(Guard guard, Predicate<ItemStack> matches, String what, int keep, @Nullable Integer count) {
        super(guard);
        this.matches = matches;
        this.what = what;
        before = carried();
        if (before == 0) throw new ToolException("The player carries no " + what + ".");
        int spare = Math.max(0, before - keep);
        toDrop = count == null ? spare : Math.min(spare, count);
        if (toDrop == 0) throw new ToolException("The player carries " + before + " " + what + ", no more than the " + keep + " to keep.");
    }

    private int carried() {
        return count(inventory(), matches);
    }

    private int dropped() {
        return before - carried();
    }

    @Override
    protected Phase begin() {
        return this::next;
    }

    private Phase next() {
        int left = toDrop - dropped();
        if (left <= 0) return done();
        if (++clicks > MAX_CLICKS) return stop("too many clicks");
        // The smallest stack first when one goes whole: what is kept stays together in the fullest.
        Slot slot = inventory().stream().filter(s -> matches.test(s.getItem()))
                .min(Comparator.comparingInt((Slot s) -> s.getItem().getCount() <= left ? 0 : 1).thenComparingInt(s -> s.getItem().getCount()))
                .orElse(null);
        if (slot == null) return stop("no more " + what + " is carried");
        int count = slot.getItem().getCount(), was = carried();
        click(slot, count <= left ? 1 : 0, "throw"); // button 1: the whole stack; 0: one item
        return waitFor(was, WAIT_TICKS);
    }

    /** The client takes the items out at once; waits a little in case it does not, and goes on. */
    private Phase waitFor(int was, int ticks) {
        return carried() < was || ticks <= 0 ? next() : () -> waitFor(was, ticks - 1);
    }

    @Override
    protected boolean report(JsonObject o) {
        o.addProperty("item", what);
        o.addProperty("dropped", dropped());
        o.addProperty("still_carried", carried());
        return dropped() >= toDrop;
    }

    /** What an item argument matches: an item id, or a tag with #. Client thread. */
    static Predicate<ItemStack> matcher(String spec) {
        java.util.Set<net.minecraft.world.item.Item> items = Regs.items(spec);
        return s -> !s.isEmpty() && items.contains(s.getItem());
    }

    static String name(String spec) {
        return spec.trim().startsWith("#") ? spec.trim() : Regs.name(Ctx.item(spec));
    }
}
