package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Sails a boat to a place across water: gets into the boat the player is in or one nearby, or puts a carried one on the
 * water and gets in, then steers straight at the place, and gets out there if asked. Client thread.
 */
final class SailTask extends PhasedTask {
    /** How far a boat or water to put one on may be. */
    private static final double NEAR = 4;
    /** Ticks for a placed boat to show up, and to be in it after the click. */
    private static final int APPEAR_TICKS = 30, BOARD_TICKS = 30;
    /** Ticks without getting nearer before giving up: a boat on land hardly moves. */
    private static final int STUCK_TICKS = 80;
    /** Degrees off course within which the boat is not turned, and beyond which it is not rowed forward. */
    private static final float STRAIGHT = 4, TOO_FAR_OFF = 70;
    private static final int GET_OFF_TICKS = 20;

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final Level level = Ctx.level();
    private final double x, z, range;
    private final boolean getOff;
    private final Vec3 start = player.position();
    private double closest = Double.MAX_VALUE;
    private int ticksSinceCloser, ticks;
    private boolean placed, boarded, arrived;
    private @Nullable String boat;

    SailTask(Guard guard, double x, double z, double range, boolean getOff) {
        super(guard);
        this.x = x;
        this.z = z;
        this.range = range;
        this.getOff = getOff;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        Entity vehicle = player.getVehicle();
        if (vehicle != null && !isBoat(vehicle)) throw new ToolException("The player is riding " + Regs.name(vehicle.getType()) + ", which is not a boat. Get off first.");
        if (vehicle == null && nearestBoat() == null) {
            if (!Hands.carries(player, s -> s.is(ItemTags.BOATS))) throw new ToolException("The player is not in a boat, none is within " + (int) NEAR + " blocks, and none is carried.");
            if (waterNear() == null) throw new ToolException("There is no open water within " + (int) NEAR + " blocks to put the boat on (it needs room: water with nothing solid beside it). Go to the shore first.");
        }
    }

    /** Boats and rafts, with or without a chest: by id, since their classes changed between versions. */
    static boolean isBoat(Entity e) {
        String id = Regs.name(e.getType());
        return id.endsWith("boat") || id.endsWith("raft");
    }

    @Nullable
    private Entity nearestBoat() {
        return level.getEntities(player, player.getBoundingBox().inflate(NEAR), e -> e.isAlive() && isBoat(e) && e.getPassengers().isEmpty())
                .stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(player))).orElse(null);
    }

    /** Water with air above it and nothing solid around it: a boat is wider than a block, and is not put where it would touch the shore. */
    private boolean openWater(BlockPos pos) {
        if (!level.getFluidState(pos).is(FluidTags.WATER) || !level.getBlockState(pos.above()).isAir()) return false;
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                for (int dy = 0; dy <= 1; dy++)
                    if (!level.getBlockState(pos.offset(dx, dy, dz)).getCollisionShape(level, pos.offset(dx, dy, dz)).isEmpty()) return false;
        return true;
    }

    /** The nearest open water within reach. */
    @Nullable
    private BlockPos waterNear() {
        Vec3 eye = player.getEyePosition();
        BlockPos c = player.blockPosition();
        BlockPos best = null;
        for (BlockPos pos : BlockPos.betweenClosed(c.offset(-4, -3, -4), c.offset(4, 1, 4))) {
            if (!openWater(pos)) continue;
            Vec3 top = Vec3.atCenterOf(pos).add(0, 0.4, 0);
            if (eye.distanceTo(top) > NEAR) continue;
            if (best == null || top.distanceToSqr(eye) < Vec3.atCenterOf(best).distanceToSqr(eye)) best = pos.immutable();
        }
        return best;
    }

    @Override
    protected Phase begin() {
        if (player.getVehicle() != null) return sailing();
        Entity near = nearestBoat();
        return near != null ? board(near) : place();
    }

    private Phase place() {
        BlockPos water = waterNear();
        if (water == null) return stop("there is no water near to put the boat on");
        Hands.Brought brought = Hands.bring(mc, player, s -> s.is(ItemTags.BOATS));
        if (brought instanceof Hands.Brought.Missing) return stop("the boat is no longer carried");
        player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(water).add(0, 0.4, 0));
        // The server has to know the view and the item before the click.
        return pause(brought instanceof Hands.Brought.Swapped ? 3 : 2, () -> {
            mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
            placed = true;
            return appear(APPEAR_TICKS);
        });
    }

    private Phase appear(int left) {
        Entity near = nearestBoat();
        if (near != null) return board(near);
        return left > 0 ? () -> appear(left - 1) : stop("the boat did not appear on the water");
    }

    private Phase board(Entity vessel) {
        player.lookAt(EntityAnchorArgument.Anchor.EYES, vessel.getBoundingBox().getCenter());
        return pause(2, () -> {
            if (!vessel.isAlive()) return stop("the boat is gone");
            dev.yamc.mcp.util.Mc.interact(mc, player, vessel, InteractionHand.MAIN_HAND);
            return boarding(BOARD_TICKS);
        });
    }

    private Phase boarding(int left) {
        if (player.getVehicle() != null) {
            boarded = true;
            return sailing();
        }
        return left > 0 ? () -> boarding(left - 1) : stop("the player did not get into the boat");
    }

    private double left() {
        return Math.hypot(x - player.getX(), z - player.getZ());
    }

    private Phase sailing() {
        Entity vessel = player.getVehicle();
        if (vessel == null) return stop("the player is no longer in the boat");
        boat = Regs.name(vessel.getType());
        return this::sail;
    }

    private Phase sail() {
        Entity vessel = player.getVehicle();
        if (vessel == null) return stop("the player is no longer in the boat");
        ticks++;
        double left = left();
        if (left <= range) {
            arrived = true;
            releaseKeys();
            return getOff ? getOff() : done();
        }
        if (left < closest - 0.3) {
            closest = left;
            ticksSinceCloser = 0;
        } else if (++ticksSinceCloser > STUCK_TICKS) {
            return stop("the boat got no nearer for " + STUCK_TICKS / 20 + " seconds: land, ice or something else is in the way");
        }
        // A boat is turned with left and right, not by where the player looks.
        float wanted = (float) (Mth.atan2(z - player.getZ(), x - player.getX()) * Mth.RAD_TO_DEG) - 90;
        float off = Mth.wrapDegrees(wanted - vessel.getYRot());
        mc.options.keyLeft.setDown(off < -STRAIGHT);
        mc.options.keyRight.setDown(off > STRAIGHT);
        mc.options.keyUp.setDown(Math.abs(off) < TOO_FAR_OFF);
        return this::sail;
    }

    private Phase getOff() {
        HeldKeys sneak = HeldKeys.hold(List.of(mc.options.keyShift));
        return gettingOff(sneak, GET_OFF_TICKS);
    }

    private Phase gettingOff(HeldKeys sneak, int left) {
        if (player.getVehicle() == null || left <= 0) {
            sneak.close();
            return done();
        }
        sneak.press();
        return () -> gettingOff(sneak, left - 1);
    }

    private void releaseKeys() {
        mc.options.keyLeft.setDown(false);
        mc.options.keyRight.setDown(false);
        mc.options.keyUp.setDown(false);
    }

    @Override
    protected BooleanSupplier cleanUp() {
        releaseKeys();
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        o.addProperty("input_sent", placed || boarded || ticks > 0);
        o.addProperty("confirmed", stopped == null && arrived && (!getOff || player.getVehicle() == null));
        if (stopped != null) o.addProperty("stopped", stopped);
        if (boat != null) o.addProperty("boat", boat);
        if (placed) o.addProperty("placed_boat", true);
        o.add("start", Json.vec(start));
        o.add("position", Json.vec(player.position()));
        o.addProperty("left", Json.round(left()));
        o.addProperty("riding", player.getVehicle() != null);
        o.addProperty("ticks", ticks);
        return o;
    }
}
