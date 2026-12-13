package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.client.EventLog;
import dev.yamc.mcp.client.GameEvent;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import dev.yamc.mcp.util.McClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Uses a bed and waits until the player wakes up. Client thread. */
final class SleepTask extends PhasedTask {
    /** How far around the player to look for a bed. */
    private static final int SEARCH = 5;
    /** Ticks to wait for the player to lie down, after the server had time to answer. */
    private static final int LIE_DOWN_TICKS = 20;
    /** Ticks to wait for the new time after waking up. */
    private static final int TIME_TICKS = 100;

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final Level level = Ctx.level();
    private final BlockPos bed;
    private final long timeBefore = Mc.dayTime(level);
    private final long seq = EventLog.latest();
    private final JsonObject result = new JsonObject();
    private boolean slept;

    /** @param bed a bed's position, or null for the nearest one within reach */
    SleepTask(Guard guard, @Nullable BlockPos bed) {
        super(guard);
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        if (player.isSleeping()) throw new ToolException("The player is already sleeping.");
        if (level.dimension() == Level.NETHER || level.dimension() == Level.END) throw new ToolException("Beds explode in this dimension.");
        Vec3 eye = player.getEyePosition();
        double reach = player.blockInteractionRange();
        if (bed != null) {
            if (!isBed(bed)) throw new ToolException("There is no bed at " + bed.toShortString() + ".");
            if (eye.distanceTo(Vec3.atCenterOf(bed)) > reach) throw new ToolException("The bed is out of reach. Go closer (go_to with range 2).");
            this.bed = bed;
        } else {
            this.bed = BlockPos.betweenClosedStream(player.blockPosition().offset(-SEARCH, -SEARCH, -SEARCH), player.blockPosition().offset(SEARCH, SEARCH, SEARCH))
                    .filter(this::isBed).filter(p -> eye.distanceTo(Vec3.atCenterOf(p)) <= reach).map(BlockPos::immutable)
                    .min(Comparator.comparingDouble(p -> eye.distanceTo(Vec3.atCenterOf(p))))
                    .orElseThrow(() -> new ToolException("There is no bed within reach. Go to one (find_blocks with #minecraft:beds, then go_to), "
                            + "or place one (place_block)."));
        }
    }

    private boolean isBed(BlockPos pos) {
        return level.getBlockState(pos).getBlock() instanceof BedBlock;
    }

    /** Stops like other tasks, but not for the screen that is shown in a bed. */
    @Override
    protected @Nullable String interruption() {
        return guard.stopWithAnyScreen();
    }

    @Override
    protected Phase begin() {
        Vec3 top = Vec3.atCenterOf(bed).add(0, 0.3, 0);
        player.lookAt(EntityAnchorArgument.Anchor.EYES, top);
        return () -> { // the next tick: the server then knows where the player looks
            Interaction.result(player, InteractionHand.MAIN_HAND,
                    mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, new BlockHitResult(top, Direction.UP, bed, false)), result);
            return lieDown(Effects.settleTicks() + LIE_DOWN_TICKS);
        };
    }

    private Phase lieDown(int ticks) {
        if (player.isSleeping()) {
            slept = true;
            return this::sleep;
        }
        return ticks <= 0 ? done() : () -> lieDown(ticks - 1);
    }

    private Phase sleep() {
        return player.isSleeping() ? this::sleep : awake(TIME_TICKS);
    }

    /**
     * Waits for the server to say that it is morning: it only tells the time about once a second, and less often when it
     * is busy. If something else woke the player, it stays night, and this gives up.
     */
    private Phase awake(int ticks) {
        return ticks <= 0 || isDay(Mc.dayTime(level)) ? done() : () -> awake(ticks - 1);
    }

    /** Whether a time of day is by day, when beds do not work. */
    private static boolean isDay(long time) {
        return Math.floorMod(time, 24000L) < 12542;
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        result.add("bed", Json.pos(bed));
        result.addProperty("slept", slept);
        result.addProperty("time_before", timeBefore);
        result.addProperty("time_after", Mc.dayTime(level));
        result.addProperty("is_day", isDay(Mc.dayTime(level)));
        if (player.isSleeping()) result.addProperty("still_sleeping", true);
        // What the game said, such as that it is not night or that monsters are near.
        List<EventLog.Event> said = EventLog.since(seq, Set.of(GameEvent.ACTIONBAR), 3, false);
        if (!said.isEmpty()) result.addProperty("game_said", said.get(said.size() - 1).data().get("text").getAsString());
        result.addProperty("input_sent", true);
        result.addProperty("confirmed", slept && !player.isSleeping() && stopped == null);
        if (stopped != null) result.addProperty("stopped", stopped);
        else if (!slept) result.addProperty("note", "The player did not lie down. Beds only work at night or in a thunderstorm, with no monsters "
                + "near, and from close by; using one still sets the respawn point.");
        result.addProperty("seq", seq);
        return result;
    }
}
