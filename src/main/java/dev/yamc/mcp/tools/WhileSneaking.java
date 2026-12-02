package dev.yamc.mcp.tools;

import dev.yamc.mcp.client.Ticker;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.util.Mc;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Supplier;

/**
 * Sneaks, starts a job that sends input, and stops sneaking. The client tells the server that the player sneaks in the
 * same tick as the player starts to. The server handles everything in order, so the input counts as sneaking even if the
 * player stops right after it. Client thread.
 */
final class WhileSneaking<R> implements Ticker.Job<R> {
    /** Longest to wait for the player to sneak: normally one or two ticks. */
    private static final int START_TICKS = 20;

    private final LocalPlayer player;
    private final Supplier<Ticker.Job<R>> input;
    private final HeldKeys sneak;
    private int left = START_TICKS;
    private @Nullable Ticker.Job<R> started;

    /** @param input sends the input at once, and returns the job that waits for what it does */
    WhileSneaking(Minecraft mc, LocalPlayer player, Supplier<Ticker.Job<R>> input) {
        Ctx.requireUnpaused();
        if (Mc.screen(mc) != null) throw new ToolException("Cannot sneak while a screen is open. Use close_screen first. Nothing was sent.");
        if (player.isPassenger()) throw new ToolException("Sneaking would make the player get off what they are riding. Nothing was sent.");
        this.player = player;
        this.input = input;
        this.sneak = HeldKeys.hold(List.of(mc.options.keyShift));
    }

    @Override
    public @Nullable R step() throws Exception {
        if (started != null) return started.step();
        if (Ctx.mc().player != player) throw new ToolException("The player died or changed worlds before the input. Nothing was sent.");
        if (!player.isShiftKeyDown()) {
            if (--left <= 0) throw new ToolException("The player did not start to sneak. Nothing was sent.");
            sneak.press();
            return null;
        }
        try {
            started = input.get();
        } finally {
            sneak.close();
        }
        return null;
    }

    @Override
    public void end(boolean completed) {
        sneak.close();
        if (started != null) started.end(completed);
    }
}
