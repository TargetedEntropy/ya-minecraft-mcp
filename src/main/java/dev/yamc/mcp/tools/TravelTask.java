package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.tasks.WalkableTerrain;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.WinScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.function.BooleanSupplier;

/**
 * Goes to a place that may be far away, in parts: each as far as there is a way in the chunks that are loaded, then on
 * from there. It can end by walking into a portal, and then waits until the player has arrived in the other
 * dimension. Client thread.
 */
final class TravelTask extends PhasedTask {
    private static final int MAX_PARTS = 64;
    /** Parts in a row that do not get nearer before giving up. */
    private static final int MAX_STALLS = 2;
    /** Ticks for chunks to load between parts. */
    private static final int LOAD_TICKS = 10;
    /** Ticks to stand in a portal before giving up: a Nether portal takes 4 seconds. */
    private static final int PORTAL_TICKS = 200;
    /** Ticks for the other dimension to load, and then to be sure that the player stays. */
    private static final int ARRIVAL_TICKS = 400, SETTLE_TICKS = 20;

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final Level level = Ctx.level();
    private final BlockPos goal;
    private final double range;
    private final WalkTask.Options options;
    private final Vec3 start = player.position();
    private final String from = Regs.id(level.dimension()).toString();
    private WalkTask first;
    private double nearest;
    private int parts, stalls, dug, placed;
    private boolean arrived, credits;

    /** @param options what the walks may do; with a portal, the way ends in it */
    TravelTask(Guard guard, BlockPos goal, double range, WalkTask.Options options) {
        super(guard);
        this.goal = goal;
        this.range = options.portal() != null ? 0 : range;
        this.options = options;
        if (options.portal() != null && !WalkableTerrain.isPortal(level.getBlockState(goal)))
            throw new ToolException("There is no Nether or End portal block at " + goal.toShortString() + " (it may not be loaded: go nearer first, without into_portal).");
        nearest = left();
        first = left() <= this.range ? null : new WalkTask(guard, goal, this.range, options); // fails here if there is no way at all
    }

    private double left() {
        return Math.sqrt(BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ()).distSqr(goal));
    }

    private boolean gone() {
        return mc.player != player || mc.level != level;
    }

    /** Between dimensions, the player, the level and the screen change: that is what a portal is for. */
    @Override
    @Nullable
    protected String interruption() {
        return options.portal() != null && gone() ? guard.stopBetweenDimensions() : guard.stop();
    }

    @Override
    protected Phase begin() {
        return part();
    }

    private Phase part() {
        if (left() <= range) return there();
        WalkTask walk = first;
        first = null;
        if (walk == null) {
            try {
                walk = new WalkTask(guard, goal, range, options);
            } catch (ToolException e) {
                return stop("there is no way on from here: " + e.getMessage());
            }
        }
        parts++;
        return run(walk, result -> {
            if (result.has("blocks_dug")) dug += result.get("blocks_dug").getAsInt();
            if (result.has("blocks_placed")) placed += result.get("blocks_placed").getAsInt();
            if (options.portal() != null && gone()) return arriving(0);
            if (WalkTask.playerTookOver(result)) return stop(result.get("stopped").getAsString());
            if (result.get("confirmed").getAsBoolean()) return there();
            if (left() < nearest - 1) {
                nearest = left();
                stalls = 0;
            } else if (++stalls >= MAX_STALLS) {
                return stop(result.has("stopped") ? result.get("stopped").getAsString() : "there is no way on from here");
            }
            if (parts >= MAX_PARTS) return stop("it is too far for one call: call again");
            return wait(LOAD_TICKS, this::part);
        });
    }

    private Phase wait(int ticks, Phase then) {
        return ticks <= 0 ? then : () -> wait(ticks - 1, then);
    }

    private Phase there() {
        arrived = true;
        return options.portal() != null ? inPortal(0) : done();
    }

    /** Stands in the portal until it takes the player. */
    private Phase inPortal(int ticks) {
        if (gone()) return arriving(0);
        if (ticks > PORTAL_TICKS) return stop("the portal did not take the player");
        return () -> inPortal(ticks + 1);
    }

    /** Waits until the other dimension is there and its loading screen is gone. */
    private Phase arriving(int ticks) {
        if (mc.player == null || mc.level == null) return stop("the player left the world");
        if (McClient.screen(mc) instanceof WinScreen) {
            credits = true;
            return done();
        }
        if (McClient.screen(mc) == null && ticks >= SETTLE_TICKS) return done();
        if (ticks > ARRIVAL_TICKS) return stop("the other dimension did not load in time");
        return () -> arriving(ticks + 1);
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        LocalPlayer now = mc.player;
        String dimension = mc.level == null ? null : Regs.id(mc.level.dimension()).toString();
        boolean changed = dimension != null && !dimension.equals(from);
        o.addProperty("input_sent", parts > 0);
        o.addProperty("confirmed", stopped == null && (options.portal() != null ? changed : arrived));
        if (stopped != null) o.addProperty("stopped", stopped);
        o.add("start", Json.vec(start));
        if (now != null) o.add("position", Json.vec(now.position()));
        if (dimension != null) o.addProperty("dimension", dimension);
        if (options.portal() != null) {
            o.addProperty("dimension_before", from);
            o.addProperty("changed_dimension", changed);
            if (credits) o.addProperty("note", "The credits are showing: close_screen to go on.");
        } else if (now == player && !arrived) {
            o.addProperty("left", Json.round(left()));
        }
        o.addProperty("parts", parts);
        if (dug > 0) o.addProperty("blocks_dug", dug);
        if (placed > 0) o.addProperty("blocks_placed", placed);
        return o;
    }
}
