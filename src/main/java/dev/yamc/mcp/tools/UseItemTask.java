package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.client.EventLog;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Uses the item in a hand like a player holding the use button: until the item is used up (food, a potion), or for a
 * number of ticks and then lets go (a bow, a shield). Client thread.
 */
final class UseItemTask extends PhasedTask {
    /** Items that take longer than this are held for as long as the player wants: a bow, a shield, a spyglass. */
    private static final int USED_UP_WITHIN_TICKS = 200;
    /** How long those are held by default: a bow is fully drawn after 20 ticks, a crossbow loaded after 25. */
    static final int DEFAULT_HELD_TICKS = 25;
    static final int MAX_TICKS = 600;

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
    private final @Nullable Integer ticks;
    private final State before = State.of(player);
    private final long seq = EventLog.latest();
    private final JsonObject result = new JsonObject();
    private @Nullable HeldKeys use;
    private int held;
    /** How it ended: the names are part of the result. */
    private String ended = "not_started";

    /** @param ticks how long to hold it, or null to hold it until it is used up (or for the default time, if it never is) */
    UseItemTask(Guard guard, InteractionHand hand, @Nullable Integer ticks) {
        super(guard);
        this.hand = hand;
        this.ticks = ticks;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        if (player.getItemInHand(hand).isEmpty())
            throw new ToolException("The " + name(hand) + " hand is empty. Select the item first (select_slot), or use hand=off.");
        if (player.isUsingItem()) throw new ToolException("The player is already using an item.");
    }

    private static String name(InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND ? "main" : "off";
    }

    @Override
    protected Phase begin() {
        Interaction.result(player, hand, mc.gameMode.useItem(player, hand), result);
        if (!player.isUsingItem()) {
            ended = "at_once"; // thrown, drunk from, or refused: the result and what changed say which
            return done();
        }
        int whole = player.getUseItemRemainingTicks();
        boolean usedUp = whole <= USED_UP_WITHIN_TICKS;
        int limit = ticks != null ? ticks : usedUp ? whole + 20 : DEFAULT_HELD_TICKS;
        // The game lets go of an item in the next tick unless the use key is down.
        use = HeldKeys.hold(List.of(mc.options.keyUse));
        return () -> hold(limit, whole);
    }

    /**
     * @param remaining the ticks the item had left in the last tick
     */
    private Phase hold(int limit, int remaining) {
        // Only the server uses an item up. When it says so, the game starts to use the next one in the same tick, as the
        // key is still down: so that is seen by the item or its time, not by the player no longer using one.
        int now = player.getUseItemRemainingTicks();
        if (!player.isUsingItem() || now > remaining || !ItemStack.matches(player.getItemInHand(hand), before.in(hand))) {
            ended = "used_up";
            return done(); // lets go in this tick, which also stops the next one
        }
        if (++held >= limit) {
            ended = "let_go";
            return done();
        }
        use.press();
        return () -> hold(limit, now);
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> {
            if (use != null) use.close();
            // Now, not when the game next looks at the key: there may be no more ticks.
            if (mc.player == player && player.isUsingItem() && mc.gameMode != null) mc.gameMode.releaseUsingItem(player);
            return false;
        };
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        State after = mc.player == player ? State.of(player) : before;
        result.addProperty("item", Regs.name(before.in(hand).getItem()));
        result.addProperty("hand", name(hand));
        result.addProperty("ended", stopped != null && !ended.equals("at_once") ? "stopped" : ended);
        result.addProperty("held_ticks", held);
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
