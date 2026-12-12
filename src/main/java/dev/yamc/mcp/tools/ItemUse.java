package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * One use of the item in a hand, like a player holding the use button: until the item is used up (food, a potion), or for
 * a number of ticks and then letting go (a bow, a shield). Call {@link #start}, then {@link #tick} once a tick until it
 * returns how it ended, and {@link #close} whatever happens. Client thread.
 */
final class ItemUse implements AutoCloseable {
    /** Items that take longer than this are held for as long as the player wants: a bow, a shield, a spyglass. */
    private static final int USED_UP_WITHIN_TICKS = 200;
    /** How long those are held by default: a bow is fully drawn after 20 ticks, a crossbow loaded after 25. */
    static final int DEFAULT_HELD_TICKS = 25;
    static final int MAX_TICKS = 600;

    /** How a use ended. */
    enum End {
        /** Thrown, drunk from, or refused: the result and what changed say which. */
        AT_ONCE,
        USED_UP,
        LET_GO
    }

    private final Minecraft mc;
    private final LocalPlayer player;
    private final InteractionHand hand;
    private final @Nullable Integer ticks;
    private final ItemStack stack;
    private @Nullable HeldKeys use;
    private int limit, remaining, held;

    /** @param ticks how long to hold it, or null to hold it until it is used up (or for the default time, if it never is) */
    ItemUse(Minecraft mc, LocalPlayer player, InteractionHand hand, @Nullable Integer ticks) {
        this.mc = mc;
        this.player = player;
        this.hand = hand;
        this.ticks = ticks;
        this.stack = player.getItemInHand(hand).copy();
    }

    /**
     * Starts to use the item.
     *
     * @param result gets the game's answer
     * @return {@link End#AT_ONCE} if that was all, or null if the item is now held: then call {@link #tick}
     */
    @Nullable
    End start(JsonObject result) {
        Interaction.result(player, hand, mc.gameMode.useItem(player, hand), result);
        if (!player.isUsingItem()) return End.AT_ONCE;
        remaining = player.getUseItemRemainingTicks();
        limit = ticks != null ? ticks : remaining <= USED_UP_WITHIN_TICKS ? remaining + 20 : DEFAULT_HELD_TICKS;
        // The game lets go of an item in the next tick unless the use key is down.
        use = HeldKeys.hold(List.of(mc.options.keyUse));
        return null;
    }

    /** How the use ended, or null if it goes on. It has then already let go. */
    @Nullable
    End tick() {
        // Only the server uses an item up. When it says so, the game starts to use the next one in the same tick, as the
        // key is still down: so that is seen by the item or its time, not by the player no longer using one.
        int now = player.getUseItemRemainingTicks();
        boolean usedUp = !player.isUsingItem() || now > remaining || !ItemStack.matches(player.getItemInHand(hand), stack);
        remaining = now;
        if (!usedUp && ++held < limit) {
            use.press();
            return null;
        }
        close(); // in this tick, which also stops the next one
        return usedUp ? End.USED_UP : End.LET_GO;
    }

    int heldTicks() {
        return held;
    }

    /** Lets go. Can be called more than once. */
    @Override
    public void close() {
        if (use == null) return;
        use.close();
        use = null;
        // Now, not when the game next looks at the key: there may be no more ticks.
        if (mc.player == player && player.isUsingItem() && mc.gameMode != null) mc.gameMode.releaseUsingItem(player);
    }
}
