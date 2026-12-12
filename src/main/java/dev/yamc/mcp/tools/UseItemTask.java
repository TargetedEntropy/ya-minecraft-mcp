package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.client.EventLog;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.function.BooleanSupplier;

/**
 * Uses the item in a hand like a player holding the use button: until the item is used up (food, a potion), or for a
 * number of ticks and then lets go (a bow, a shield). Client thread.
 */
final class UseItemTask extends PhasedTask {
    /** What using an item may change. Stacks are copies. */
    private record State(ItemStack main, ItemStack off, int food, float health, int effects) {
        static State of(LocalPlayer p) {
            return new State(p.getMainHandItem().copy(), p.getOffhandItem().copy(), p.getFoodData().getFoodLevel(),
                    p.getHealth(), p.getActiveEffects().size());
        }

        boolean sameAs(State o) {
            return ItemStack.matches(main, o.main) && ItemStack.matches(off, o.off) && food == o.food && health == o.health && effects == o.effects;
        }

        ItemStack in(InteractionHand hand) {
            return hand == InteractionHand.MAIN_HAND ? main : off;
        }
    }

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final InteractionHand hand;
    private final State before = State.of(player);
    private final long seq = EventLog.latest();
    private final JsonObject result = new JsonObject();
    private final ItemUse use;
    /** How it ended, or null if it did not: its names are part of the result. */
    private @Nullable ItemUse.End ended;

    /** @param ticks how long to hold it, or null to hold it until it is used up (or for the default time, if it never is) */
    UseItemTask(Guard guard, InteractionHand hand, @Nullable Integer ticks) {
        super(guard);
        this.hand = hand;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        if (player.getItemInHand(hand).isEmpty())
            throw new ToolException("The " + name(hand) + " hand is empty. Select the item first (select_slot), or use hand=off.");
        if (player.isUsingItem()) throw new ToolException("The player is already using an item.");
        use = new ItemUse(mc, player, hand, ticks);
    }

    private static String name(InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND ? "main" : "off";
    }

    @Override
    protected Phase begin() {
        ended = use.start(result);
        return ended != null ? done() : this::hold;
    }

    private Phase hold() {
        ended = use.tick();
        return ended != null ? done() : this::hold;
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> {
            use.close();
            return false;
        };
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        State after = mc.player == player ? State.of(player) : before;
        result.addProperty("item", Regs.name(before.in(hand).getItem()));
        result.addProperty("hand", name(hand));
        result.addProperty("ended", ended == null ? "stopped" : Args.name(ended));
        result.addProperty("held_ticks", use.heldTicks());
        result.addProperty("count_before", before.in(hand).getCount());
        result.addProperty("count_after", after.in(hand).is(before.in(hand).getItem()) ? after.in(hand).getCount() : 0);
        if (!after.in(hand).is(before.in(hand).getItem()) && !after.in(hand).isEmpty())
            result.addProperty("now_holding", Regs.name(after.in(hand).getItem()));
        if (after.food != before.food) {
            result.addProperty("food_before", before.food);
            result.addProperty("food_after", after.food);
        }
        result.addProperty("health", Math.round(after.health * 10) / 10.0);
        result.addProperty("input_sent", true);
        result.addProperty("confirmed", !after.sameAs(before));
        if (after.sameAs(before)) result.addProperty("note", "Nothing about the hands, hunger, health or effects changed. That is normal for "
                + "a shield or a spyglass; food is refused when the player is not hungry.");
        if (stopped != null) result.addProperty("stopped", stopped);
        result.addProperty("seq", seq);
        return result;
    }
}
