package dev.yamc.mcp.tools;

import dev.yamc.mcp.client.Ticker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ToggleKeyMapping;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Holds keys down until it is closed. Keys that the player has set to toggle (such as sneak) are held too, and are then
 * put back as they were: pressing those again would switch them off, and releasing them does nothing. Client thread.
 */
final class HeldKeys implements AutoCloseable {
    /** Everything that holds keys now, by key: a key is only released by the last one that holds it. */
    private static final Map<KeyMapping, Hold> HOLDS = new IdentityHashMap<>();

    private static final class Hold {
        final boolean wasDown;
        int holders;

        Hold(boolean wasDown) {
            this.wasDown = wasDown;
        }
    }

    private final List<KeyMapping> keys;
    private boolean closed;

    private HeldKeys(List<KeyMapping> keys) {
        this.keys = keys;
    }

    static HeldKeys hold(List<KeyMapping> keys) {
        for (KeyMapping k : keys) HOLDS.computeIfAbsent(k, x -> new Hold(x.isDown)).holders++;
        HeldKeys held = new HeldKeys(keys);
        held.press();
        return held;
    }

    /**
     * A job that holds the keys for some ticks, pressing them again each tick, and lets go when it ends however it ends.
     * It stops early if the player is gone (left the world).
     *
     * @param result made on the last tick
     */
    static <R> Ticker.Job<R> forTicks(List<KeyMapping> keys, int ticks, Supplier<R> result) {
        HeldKeys held = hold(keys);
        return new Ticker.Job<>() {
            int left = ticks;

            @Override
            public R step() {
                if (--left > 0 && Minecraft.getInstance().player != null) {
                    held.press();
                    return null;
                }
                return result.get();
            }

            @Override
            public void end(boolean completed) {
                held.close();
            }
        };
    }

    /** Presses the keys again, in case something released them (such as a screen that opened). Call it every tick. */
    void press() {
        for (KeyMapping k : keys) {
            if (k instanceof ToggleKeyMapping) k.isDown = true;
            else k.setDown(true); // mods can override this
        }
    }

    /** Can be called more than once. */
    @Override
    public void close() {
        if (closed) return;
        closed = true;
        for (KeyMapping k : keys) {
            Hold hold = HOLDS.get(k);
            if (--hold.holders > 0) continue;
            HOLDS.remove(k);
            if (k instanceof ToggleKeyMapping toggle) putBack(toggle, hold.wasDown);
            else k.setDown(false);
        }
    }

    /** Releasing a key that is set to toggle does nothing, so it is set as it was. */
    private static void putBack(ToggleKeyMapping key, boolean wasDown) {
        key.isDown = wasDown;
        //? if >=1.21.9 {
        /*// Forgets that a screen released it while it was held, or closing the screen would set it again.
        key.shouldRestoreStateOnScreenClosed();
        *///?}
    }
}
