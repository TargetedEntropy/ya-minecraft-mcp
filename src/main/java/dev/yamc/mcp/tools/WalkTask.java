package dev.yamc.mcp.tools;

import dev.yamc.mcp.util.McClient;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.tasks.PathFinder;
import dev.yamc.mcp.tasks.PathFinder.Pos;
import dev.yamc.mcp.tasks.WalkableTerrain;
import dev.yamc.mcp.util.Json;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.BooleanSupplier;

/** Walks to a place: holds forward, jumps and opens doors. Stops when the player takes over. Client thread. */
final class WalkTask extends PhasedTask {
    private static final int MAX_STEPS = 20_000;
    /** Ticks without getting closer to the next step before giving up. */
    private static final int STUCK_TICKS = 40;
    private static final String LOOKED_AROUND = "the player looked around", PRESSED_A_KEY = "the player pressed a key";

    /** Whether a walk's result says that the player took over, so that a task it was a part of should stop too. */
    static boolean playerTookOver(JsonObject result) {
        String stopped = result.has("stopped") ? result.get("stopped").getAsString() : "";
        return stopped.equals(LOOKED_AROUND) || stopped.equals(PRESSED_A_KEY);
    }

    /**
     * A walk to where a block is within reach: near it, or else below or above it, as high as the player stands now.
     *
     * @throws ToolException if there is no way to either
     */
    static WalkTask toReach(Guard guard, BlockPos block) {
        try {
            return new WalkTask(guard, block, 3);
        } catch (ToolException e) {
            return new WalkTask(guard, new BlockPos(block.getX(), Ctx.player().blockPosition().getY(), block.getZ()), 2);
        }
    }

    /** Where the player looks. */
    private record View(float yaw, float pitch) {
        private static final float TURNED_DEGREES = 1;

        static View of(LocalPlayer p) {
            return new View(p.getYRot(), p.getXRot());
        }

        boolean turnedFrom(View other) {
            return Math.abs(Mth.wrapDegrees(yaw - other.yaw)) > TURNED_DEGREES || Math.abs(pitch - other.pitch) > TURNED_DEGREES;
        }
    }

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final Level level = Ctx.level();
    private final PathFinder finder = new PathFinder(new WalkableTerrain(level));
    private final BlockPos goal;
    private final double range;
    private final Vec3 start = player.position();
    private final List<Pos> path;
    /** Where this task last made the player look, or null before it has. */
    private @Nullable View view;
    private boolean inputSent;

    WalkTask(Guard guard, BlockPos goal, double range) {
        super(guard);
        this.goal = goal;
        this.range = range;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        if (player.isPassenger()) throw new ToolException("The player is riding something. Get off first.");
        if (player.getAbilities().flying || player.isFallFlying() || player.isSwimming() || player.isInWater() || !player.onGround())
            throw new ToolException("The player has to stand on the ground, not fly, fall or swim.");
        BlockPos feet = feet();
        PathFinder.Result found = finder.find(new Pos(feet.getX(), feet.getY(), feet.getZ()), new Pos(goal.getX(), goal.getY(), goal.getZ()), range, MAX_STEPS);
        if (found.path() == null) throw new ToolException(found.cutOff()
                ? "It is too far or too complicated to find a way. Go there in shorter parts."
                : "There is no way to walk there without digging, placing blocks, swimming, climbing, jumping across gaps or falling more than "
                + PathFinder.MAX_DROP + " blocks. Only loaded chunks are searched. The target must be where the feet would be.");
        path = found.path();
    }

    /** The block the player's feet are in. A little up, because the top of some blocks (farmland, paths) is below the next one. */
    private BlockPos feet() {
        return BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
    }

    @Override
    protected Phase begin() {
        return leg(1); // the first position is where the player is
    }

    private Phase leg(int index) {
        return index < path.size() ? new Leg(index) : done();
    }

    /** Also stops when the player takes over. This task holds forward and jump itself, so those say nothing. */
    @Override
    @Nullable
    protected String interruption() {
        String why = super.interruption();
        if (why != null) return why;
        if (view != null && View.of(player).turnedFrom(view)) return LOOKED_AROUND;
        for (KeyMapping k : new KeyMapping[]{mc.options.keyDown, mc.options.keyLeft, mc.options.keyRight, mc.options.keyShift, mc.options.keyAttack, mc.options.keyUse})
            if (k.isDown()) return PRESSED_A_KEY;
        return null;
    }

    @Override
    protected BooleanSupplier cleanUp() {
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        boolean arrived = mc.player == player && mc.level == level && Math.sqrt(feet().distSqr(goal)) <= range + 0.01;
        JsonObject o = new JsonObject();
        o.addProperty("input_sent", inputSent);
        o.addProperty("confirmed", arrived);
        if (stopped != null) o.addProperty("stopped", stopped);
        else if (!arrived) o.addProperty("stopped", "the player did not stay there (moved back by the server, or pushed)");
        o.add("start", Json.vec(start));
        o.add("position", Json.vec(player.position()));
        o.addProperty("path_steps", path.size() - 1);
        return o;
    }

    /** Walking to the next position of the path. */
    private final class Leg implements Phase {
        private final int index;
        private final Pos to;
        private double closest = Double.MAX_VALUE;
        private int ticksSinceCloser;
        private boolean openedDoor;

        Leg(int index) {
            this.index = index;
            to = path.get(index);
        }

        @Override
        public Phase tick() {
            double dx = to.x() + 0.5 - player.getX(), dy = to.y() - player.getY(), dz = to.z() + 0.5 - player.getZ();
            double flat = Math.sqrt(dx * dx + dz * dz);
            if (flat < 0.35 && Math.abs(dy) < 0.6 && player.onGround()) return leg(index + 1);
            if (isStuck(flat + Math.abs(dy))) return stop("something is in the way at " + place());
            // The world may have changed since the way was found.
            if (!finder.canStand(to)) return stop("the way changed at " + place());
            boolean doorClosed = waitForDoor();
            if (flat > 0.1) player.setYRot((float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90);
            view = View.of(player);
            // Right above the next position, the player only has to fall.
            mc.options.keyUp.setDown(!doorClosed && flat > 0.1);
            mc.options.keyJump.setDown(!doorClosed && dy > 0.6 && flat < 1.3 && player.onGround());
            inputSent = true;
            return this;
        }

        private String place() {
            return to.x() + ", " + to.y() + ", " + to.z();
        }

        private boolean isStuck(double distance) {
            if (distance < closest - 0.05) {
                closest = distance;
                ticksSinceCloser = 0;
                return false;
            }
            return ++ticksSinceCloser > STUCK_TICKS;
        }

        /** Opens a closed door or gate that is in the way, once. Returns whether there is still one. */
        private boolean waitForDoor() {
            BlockPos feet = new BlockPos(to.x(), to.y(), to.z());
            for (BlockPos pos : new BlockPos[]{feet, feet.above()}) {
                if (!WalkableTerrain.isClosedDoor(level.getBlockState(pos))) continue;
                if (!openedDoor) { // the halves of a door open together
                    openedDoor = true;
                    mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND,
                            new BlockHitResult(Vec3.atCenterOf(pos), Interaction.faceToward(player, pos), pos, false));
                }
                return true;
            }
            return false;
        }
    }
}
