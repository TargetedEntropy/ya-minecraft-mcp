package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.AirPocket;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.tasks.PathFinder;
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
 * dimension. If asked to, it fights the monsters that come near and eats on the way. Client thread.
 */
final class TravelTask extends PhasedTask {
    private static final int MAX_PARTS = 64;
    /** Parts in a row that do not get nearer before giving up. */
    private static final int MAX_STALLS = 2;
    /** How often stairs are dug down where no way is found, and how long each may be. */
    private static final int MAX_STAIRS = 6, STAIRS_LENGTH = 16;
    /** How many places where the way was shut are gone around before that counts as getting nowhere. */
    private static final int MAX_AVOIDED = 8;
    private static final int START_TRIES = 6;
    /** Ticks after fighting or eating before walking on: the player may be in the air. */
    private static final int AFTER_CARE_TICKS = 15;
    /** Ticks to stay out of a portal before it takes the player again. */
    private static final int OUT_OF_PORTAL_TICKS = 30;
    /** Ticks to swim out of lava before giving up, and how far a place to stand is looked for. */
    private static final int OUT_OF_LAVA_TICKS = 100, OUT_OF_LAVA_BLOCKS = 24, OUT_OF_LAVA_UP = 12, LAVA_TICKS_PER_BLOCK = 30;
    /** Ticks to run out of a cloud before giving up. */
    private static final int OUT_OF_CLOUD_TICKS = 80, RUN_TICKS = 12;
    /** How far from a cloud's edge the run out of it ends: more than the walker keeps away from it. */
    private static final double CLEAR_OF_CLOUD = 3;
    /** Ticks to swim up for when the player's head is under water. */
    private static final int SURFACE_TICKS = 200;
    /** How often the player goes back to where it had air, before the task gives up the way under water. */
    private static final int MAX_AIR_RETURNS = 3;
    /** Ticks to wait for a player in the air to land: floating down with slow falling takes long. */
    private static final int LAND_TICKS = 400;
    /** Ticks to wait for the player to stop burning after lava. */
    private static final int BURNING_TICKS = 340; // lava sets the player on fire for 15 seconds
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
    private final Care care;
    private final boolean untilNight;
    /** Monsters that could not be fought: out of reach, or behind something. */
    private final Caring caring;
    private final Vec3 start = player.position();
    private final String from = Regs.id(level.dimension()).toString();
    private WalkTask first;
    private double nearest;
    private int parts, stalls, dug, placed;
    private boolean arrived, credits;
    /** Whether the player started in the portal and found no way out of it. */
    private boolean shutIn;
    /** Running out of clouds: for how many ticks, and from where the last time. */
    /** Where walks of this trip found the way shut: the next ones go another way. */
    private final java.util.Set<BlockPos> avoid = new java.util.HashSet<>();
    /** Whether this part has waited for the player to land already. */
    private boolean landed;
    /** Stairs dug down where no way was found, and their steps. */
    private int stairs, stairSteps;
    private int ranTicks;
    /** How often the player came up from under water. */
    private int surfaced;
    /** Where the player last stood with its head out of water: back to there when the air runs low. */
    private @Nullable BlockPos lastAir;
    private int airReturns;
    /** Blocks dug out of a roof over water that the player could not swim up through. */
    private int roofsDug;
    private static final int MAX_ROOF_DIGS = 3, ROOF_SEARCH = 4, ROOF_DIG_SECONDS = 20;
    /** Swims through the water around to the nearest air, where there is no way up and no air known from before. */
    private int pocketSwims;
    private static final int MAX_POCKET_SWIMS = 3, POCKET_RADIUS = 8, POCKET_TICKS_PER_BLOCK = 20;
    private double ranBlocks;
    private @Nullable Vec3 ranFrom;

    /** @param options what the walks may do; with a portal, the way ends in it */
    TravelTask(Guard guard, BlockPos goal, double range, WalkTask.Options options, Care care) {
        this(guard, goal, range, options, care, false);
    }

    /** @param untilNight whether to stop when night falls in the Overworld, for the caller to sleep or shelter */
    TravelTask(Guard guard, BlockPos goal, double range, WalkTask.Options options, Care care, boolean untilNight) {
        super(guard);
        this.untilNight = untilNight;
        this.care = care;
        caring = new Caring(care, guard);
        guard.escaping(() -> inLava() || inFire());
        this.goal = goal;
        this.range = options.portal() != null ? 0 : range;
        this.options = options;
        if (options.portal() != null && !WalkableTerrain.isPortal(level.getBlockState(goal)))
            throw new ToolException("There is no Nether or End portal block at " + goal.toShortString() + " (it may not be loaded: go nearer first, without into_portal).");
        nearest = left();
        // Fails here if there is no way at all. From lava there is none: the player swims out of it first.
        // In the air, as after a knock: the first part waits until the player has landed. Under water it comes up first.
        first = left() <= this.range || inLava() || inFire() || player.isUnderWater() || !player.onGround() && !player.isInWater() && !player.onClimbable() ? null
                : new WalkTask(guard, goal, this.range, options);
    }

    /** Whether the player is in lava and the task may do something about it. */
    private boolean inLava() {
        return care.defend() && player.isInLava();
    }

    /** Whether the player burns where it stands and the task may do something about it: no way starts in fire. */
    private boolean inFire() {
        return care.defend() && player.isOnFire() && unsafeHere();
    }

    private double left() {
        return WalkTask.far(BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ()), goal, options.anyHeight());
    }

    private boolean gone() {
        return mc.player != player || mc.level != level;
    }

    /** Between dimensions, the player, the level and the screen change: that is what a portal is for. */
    @Override
    @Nullable
    protected String interruption() {
        return options.portal() != null && (gone() || credits()) ? guard.stopBetweenDimensions() : guard.stop();
    }

    /** Whether the credits show: the exit portal of the End opens them at once, before the player is anywhere else. */
    private boolean credits() {
        return McClient.screen(mc) instanceof WinScreen;
    }

    @Override
    protected Phase begin() {
        if (inLava() || inFire()) return outOfLava();
        return options.portal() != null && WalkableTerrain.isPortal(level.getBlockState(player.blockPosition())) ? stepOut() : part();
    }

    /**
     * The player stands in a portal already, as after arriving through it: the game only takes a player who has left
     * it. Walks two blocks out of it, any way there is one, and waits a moment.
     */
    private Phase stepOut() {
        // Only where there is a way all the way: not part of it, which may be no step at all.
        WalkTask.Options plain = new WalkTask.Options(false, java.util.List.of(), 0, false, options.portal(), false);
        BlockPos here = player.blockPosition();
        java.util.List<BlockPos> places = new java.util.ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(here.offset(-3, -1, -3), here.offset(3, 1, 3)))
            if (!WalkableTerrain.isPortal(level.getBlockState(pos)) && !WalkableTerrain.isPortal(level.getBlockState(pos.above()))) places.add(pos.immutable());
        places.sort(java.util.Comparator.comparingDouble(pos -> pos.distSqr(here)));
        for (BlockPos out : places) {
            WalkTask walk;
            try {
                walk = new WalkTask(guard, out, 0, plain);
            } catch (ToolException e) {
                continue;
            }
            first = null;
            parts++;
            return run(walk, result -> WalkTask.playerTookOver(result) ? stop(result.get("stopped").getAsString()) : wait(OUT_OF_PORTAL_TICKS, this::part));
        }
        shutIn = true;
        return part();
    }

    private Phase part() {
        return part(START_TRIES);
    }

    /** @param tries how often the walk is still tried if it cannot start: after a fight the player may be in the air */
    private Phase part(int tries) {
        if (left() <= range) return there();
        if (untilNight && level.dimension() == Level.OVERWORLD && !SleepTask.isDay(dev.yamc.mcp.util.Mc.dayTime(level)))
            return stop("night has fallen: sleep (sleep) or shelter, then call again");
        if (player.isUnderWater()) return surfacing(SURFACE_TICKS, tries);
        if (!held() && !landed) {
            landed = true; // once for each part: if it does not land in that time, the walk says why it cannot start
            return landing(LAND_TICKS, tries);
        }
        landed = false;
        WalkTask walk = first;
        first = null;
        if (walk == null) {
            try {
                walk = new WalkTask(guard, goal, range, options, avoid);
            } catch (WalkTask.NoWay e) {
                Phase down = stairsDown();
                return down != null ? down : stop("there is no way on from here: " + e.getMessage());
            } catch (ToolException e) {
                if (tries <= 1) return stop("there is no way on from here: " + e.getMessage());
                return wait(AFTER_CARE_TICKS, () -> part(tries - 1));
            }
        }
        parts++;
        WalkTask walking = walk;
        return watching(run(walk, result -> {
            if (result.has("blocks_dug")) dug += result.get("blocks_dug").getAsInt();
            if (result.has("blocks_placed")) placed += result.get("blocks_placed").getAsInt();
            if (options.portal() != null && (gone() || credits())) return arriving(0);
            if (WalkTask.playerTookOver(result)) return stop(result.get("stopped").getAsString());
            if (result.get("confirmed").getAsBoolean()) return there();
            if (left() < nearest - 1) {
                nearest = left();
                stalls = 0;
            } else if (walking.shutAt() != null && avoid.size() < MAX_AVOIDED && avoid.add(walking.shutAt())) {
                // The next way is another one: that is not a stall yet.
            } else if (++stalls >= MAX_STALLS) {
                return stop(result.has("stopped") ? result.get("stopped").getAsString() : "there is no way on from here");
            }
            if (parts >= MAX_PARTS) return stop("it is too far for one call: call again");
            return wait(LOAD_TICKS, this::part);
        }));
    }

    /** Walks on, unless there is something to do for the player first: then the walk ends, and a new part starts afterwards. */
    private Phase watching(Phase walking) {
        if (!care.any()) return walking;
        return new Phase() {
            @Override
            public Phase tick() {
                // With defend, damage does not stop the task at once: but fire and lava are not something to fight.
                // Not at the portal the way ends in: an End portal lies over lava, and takes the player in the same moment.
                boolean atPortal = options.portal() != null && left() <= 3;
                if (!gone() && !atPortal && inLava()) {
                    endPart();
                    return outOfLava();
                }
                // Fire that does not hurt, with fire resistance, is nothing to stop for.
                if (!gone() && !atPortal && care.defend() && player.isOnFire() && !player.hasEffect(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE))
                {
                    // Standing still in fire, or beside what set the player alight, is the worst there is to do: away first.
                    endPart();
                    return unsafeHere() ? outOfLava() : burning(BURNING_TICKS);
                }
                if (!gone() && care.defend() && Care.cloudAt(player) != null) {
                    endPart();
                    return outOfCloud();
                }
                if (!gone() && care.defend() && player.isUnderWater()) {
                    if (player.getAirSupply() < player.getMaxAirSupply() / 3) {
                        endPart();
                        return backToAir();
                    }
                } else if (!gone() && player.onGround()) {
                    lastAir = player.blockPosition();
                }
                Phase first = gone() ? null : lookAfter();
                if (first != null) {
                    endPart();
                    return first;
                }
                Phase next = walking.tick();
                return next == walking ? this : next;
            }
        };
    }

    /**
     * The air runs low under water, as in a flooded cave or a tunnel dug into an aquifer: back to where the player last
     * had air, and on by another way than this one.
     */
    private Phase backToAir() {
        if (avoid.size() < MAX_AVOIDED) avoid.add(player.blockPosition());
        if (lastAir == null || airReturns++ >= MAX_AIR_RETURNS) return stop("the air ran low under water, and there is no way on above it");
        WalkTask back;
        try {
            back = new WalkTask(guard, lastAir, 0);
        } catch (ToolException e) {
            return surfacing(SURFACE_TICKS, START_TRIES);
        }
        return run(back, result -> player.isUnderWater() ? surfacing(SURFACE_TICKS, START_TRIES) : wait(AFTER_CARE_TICKS, this::part));
    }

    /** Fighting or eating, if it is time to; else null. */
    @Nullable
    private Phase lookAfter() {
        return caring.due(this::run, this::stop, () -> wait(AFTER_CARE_TICKS, this::part));
    }

    /** Swims straight to the nearest place to stand that is not beside lava, up to the shore of a lake: stopping in lava is the worst there is to do. */
    private Phase outOfLava() {
        WalkableTerrain terrain = new WalkableTerrain(level);
        PathFinder finder = new PathFinder(terrain);
        BlockPos here = player.blockPosition();
        BlockPos nearest = null;
        for (BlockPos pos : BlockPos.betweenClosed(here.offset(-OUT_OF_LAVA_BLOCKS, -1, -OUT_OF_LAVA_BLOCKS), here.offset(OUT_OF_LAVA_BLOCKS, OUT_OF_LAVA_UP, OUT_OF_LAVA_BLOCKS))) {
            if (nearest != null && pos.distSqr(here) >= nearest.distSqr(here)) continue;
            PathFinder.Pos p = new PathFinder.Pos(pos.getX(), pos.getY(), pos.getZ());
            if (terrain.at(p.x(), p.y(), p.z()) == PathFinder.Cell.OPEN && finder.canStand(p) && terrain.risk(p.x(), p.y(), p.z()) == 0) nearest = pos.immutable();
        }
        if (nearest == null) return stop("the player is in lava or fire, and there is no safe place to stand near");
        parts++;
        // In a lake of it the shore is far, and the player may have sunk: swimming, it comes up on the way.
        return swimming(nearest, OUT_OF_LAVA_TICKS + LAVA_TICKS_PER_BLOCK * (int) Math.sqrt(nearest.distSqr(here)));
    }

    /**
     * Runs out of a cloud that may hurt, the shortest way: straight away from its middle, or to a side if there is no
     * ground that way. A way is not planned: each second in the cloud hurts. The next part then goes around the clouds.
     */
    private Phase outOfCloud() {
        if (Care.clouds().stream().anyMatch(c -> c.covers(goal.getX() + 0.5, options.anyHeight() ? c.y() : goal.getY(), goal.getZ() + 0.5)))
            return stop("the place to go to is in a cloud that may hurt (a dragon's breath, a lingering potion): go elsewhere until it is gone");
        parts++;
        ranFrom = player.position();
        return running(OUT_OF_CLOUD_TICKS);
    }

    private Phase running(int ticks) {
        return running(ticks, 0, 0);
    }

    /** @param yaw the way that was chosen, kept for {@code keep} more ticks: choosing anew each tick, in a jump, goes nowhere */
    private Phase running(int ticks, double yaw, int keep) {
        // On until well clear of it: a way planned from its edge goes along the edge, and it grows.
        WalkableTerrain.Cloud cloud = gone() ? null : Care.cloudNear(player, CLEAR_OF_CLOUD);
        if (cloud == null || ticks <= 0) {
            swim(false);
            player.setSprinting(false);
            if (ranFrom != null) ranBlocks += player.position().distanceTo(ranFrom);
            return cloud == null ? part() : stop(Care.IN_CLOUD + ". No way out of it was found");
        }
        if (keep <= 0) {
            double dx = player.getX() - cloud.x(), dz = player.getZ() - cloud.z();
            double out = dx * dx + dz * dz < 0.01 ? player.getYRot() : net.minecraft.util.Mth.atan2(dz, dx) * net.minecraft.util.Mth.RAD_TO_DEG - 90;
            PathFinder finder = new PathFinder(new WalkableTerrain(level));
            Double way = null;
            // Level ground first: a step up costs a jump, in the cloud.
            for (int up = 0; up <= 1 && way == null; up++)
                for (int turn : new int[]{0, 45, -45, 90, -90, 135, -135, 180})
                    if (way == null && groundAhead(finder, out + turn, up)) way = out + turn;
            // Up on a pillar there is none: with slow falling, off it is the way out, where there is ground below.
            if (way == null && player.hasEffect(net.minecraft.world.effect.MobEffects.SLOW_FALLING))
                for (int turn : new int[]{0, 45, -45, 90, -90, 135, -135, 180})
                    if (way == null && groundBelow(out + turn)) way = out + turn;
            if (way == null) {
                swim(false);
                return stop(Care.IN_CLOUD + ". There is no ground to run to");
            }
            yaw = way;
            keep = RUN_TICKS;
        }
        player.setYRot((float) yaw);
        mc.options.keyUp.setDown(true);
        mc.options.keyJump.setDown(player.horizontalCollision);
        player.setSprinting(true);
        ranTicks++;
        double kept = yaw;
        int left = keep - 1;
        return () -> running(ticks - 1, kept, left);
    }

    /** Whether there is something to stand on one and two blocks on in a direction: at most {@code up} blocks up, three down. */
    private boolean groundAhead(PathFinder finder, double yaw, int up) {
        double rad = Math.toRadians(yaw);
        for (int far = 1; far <= 2; far++) {
            BlockPos at = BlockPos.containing(player.getX() - Math.sin(rad) * far, player.getY() + 0.2, player.getZ() + Math.cos(rad) * far);
            boolean ground = false;
            for (int down = -up; down <= PathFinder.MAX_DROP && !ground; down++)
                ground = finder.canStand(new PathFinder.Pos(at.getX(), at.getY() - down, at.getZ()));
            if (!ground) return false;
        }
        return true;
    }

    /** Whether there is room to step off in a direction, and something to come down on below it, however far. */
    private boolean groundBelow(double yaw) {
        double rad = Math.toRadians(yaw);
        int bottom = dev.yamc.mcp.util.Mc.minY(level);
        for (int far = 1; far <= 3; far++) {
            BlockPos.MutableBlockPos at = BlockPos.containing(player.getX() - Math.sin(rad) * far, player.getY() + 0.2, player.getZ() + Math.cos(rad) * far).mutable();
            if (!level.getBlockState(at).isAir() || !level.getBlockState(at.above()).isAir()) return false;
            boolean ground = false;
            for (int y = at.getY() - 1; y >= bottom && !ground; y--) {
                net.minecraft.world.level.block.state.BlockState below = level.getBlockState(at.setY(y));
                if (!below.getFluidState().isEmpty() && !below.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) return false;
                ground = !below.isAir();
            }
            if (!ground) return false;
        }
        return true;
    }

    /**
     * No way was found from up here, as on a cliff, where the way down is too long to plan: digs stairs down towards the
     * goal, as a player does, and goes on from where they end. Null if the task may not dig, the goal is not below, or
     * stairs cannot start here.
     */
    @Nullable
    private Phase stairsDown() {
        boolean below = options.anyHeight() || goal.getY() < player.getY() - PathFinder.MAX_DROP;
        if (!options.dig() || !below || stairs >= MAX_STAIRS) return null;
        int dx = goal.getX() - player.getBlockX(), dz = goal.getZ() - player.getBlockZ();
        net.minecraft.core.Direction toward = Math.abs(dx) >= Math.abs(dz)
                ? (dx >= 0 ? net.minecraft.core.Direction.EAST : net.minecraft.core.Direction.WEST)
                : (dz >= 0 ? net.minecraft.core.Direction.SOUTH : net.minecraft.core.Direction.NORTH);
        TunnelTask tunnel;
        try {
            tunnel = new TunnelTask(guard, toward, TunnelTask.Slope.DOWN, STAIRS_LENGTH, options.anyHeight() ? null : goal.getY(), options.minDurability(), 0, care);
        } catch (ToolException e) {
            return null;
        }
        stairs++;
        return run(tunnel, result -> {
            int steps = result.has("steps") ? result.get("steps").getAsInt() : 0;
            stairSteps += steps;
            if (result.has("blocks_dug")) dug += result.get("blocks_dug").getAsInt();
            return steps > 0 ? wait(AFTER_CARE_TICKS, this::part)
                    : stop("there is no way on from here, and stairs down could not be dug: " + (result.has("stopped") ? result.get("stopped").getAsString() : "nothing was dug"));
        });
    }

    /** In the air, as after a knock or floating down: nothing can be planned until the player has landed. */
    private Phase landing(int ticks, int tries) {
        if (held() || ticks <= 0 || gone()) return part(tries);
        return () -> landing(ticks - 1, tries);
    }

    private boolean held() {
        return player.onGround() || player.isInWater() || player.isInLava() || player.onClimbable() || player.getAbilities().flying || player.isPassenger();
    }

    private Phase swimming(BlockPos to, int ticks) {
        boolean out = !player.isInLava() && player.onGround() && !unsafeHere();
        if (out || ticks <= 0 || gone()) {
            swim(false);
            return out ? burning(BURNING_TICKS) : stop("the player is in lava or fire, and did not get out of it");
        }
        double dx = to.getX() + 0.5 - player.getX(), dz = to.getZ() + 0.5 - player.getZ();
        if (dx * dx + dz * dz > 0.01) player.setYRot((float) (net.minecraft.util.Mth.atan2(dz, dx) * net.minecraft.util.Mth.RAD_TO_DEG) - 90);
        swim(true);
        return () -> swimming(to, ticks - 1);
    }

    /** Whether the player stands in fire or beside something that burns or hurts: no place to wait in. */
    private boolean unsafeHere() {
        BlockPos feet = BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
        return level.getBlockState(feet).getBlock() instanceof net.minecraft.world.level.block.BaseFireBlock
                || new WalkableTerrain(level).risk(feet.getX(), feet.getY(), feet.getZ()) > 0;
    }

    /** Out of the lava, the player burns on for some seconds: there is nothing better to do than to stand. */
    private Phase burning(int ticks) {
        return player.isOnFire() && ticks > 0 && !gone() ? () -> burning(ticks - 1) : wait(AFTER_CARE_TICKS, this::part);
    }

    /** The player's head is under water, as after digging down beside a lake: swims up, and goes on from the surface. */
    private Phase surfacing(int ticks, int tries) {
        if (!player.isUnderWater() || ticks <= 0 || gone()) {
            mc.options.keyJump.setDown(false);
            if (player.isUnderWater()) return outFromUnderWater(tries);
            surfaced++;
            return part(tries);
        }
        mc.options.keyJump.setDown(true);
        return () -> surfacing(ticks - 1, tries);
    }

    /**
     * The player could not swim up: a roof over the water, as in a flooded cave. Digs through the roof if it may, else
     * goes back to where it last had air.
     */
    private Phase outFromUnderWater(int tries) {
        BlockPos roof = roof();
        if (roof != null && options.dig() && roofsDug < MAX_ROOF_DIGS && MineJob.inReach(player, roof)
                && new WalkableTerrain(level).canDig(roof.getX(), roof.getY(), roof.getZ())) {
            roofsDug++;
            return run(new DigJob(roof, options.minDurability(), ROOF_DIG_SECONDS),
                    result -> result.get("confirmed").getAsBoolean() ? surfacing(SURFACE_TICKS, tries) : outFromUnderWater(tries));
        }
        if (lastAir != null && airReturns < MAX_AIR_RETURNS) return backToAir();
        java.util.List<PathFinder.Pos> way = pocketSwims < MAX_POCKET_SWIMS ? airPocket() : null;
        if (way != null) {
            pocketSwims++;
            return toPocket(way, 0, POCKET_TICKS_PER_BLOCK * (way.size() + 2), tries);
        }
        return stop("the player's head is under water, and it did not get up to the surface");
    }

    /** The way through the water around to the nearest place where the head is out of it; null if there is none near. */
    @Nullable
    private java.util.List<PathFinder.Pos> airPocket() {
        BlockPos eye = BlockPos.containing(player.getEyePosition());
        return AirPocket.way((x, y, z) -> {
            BlockPos pos = new BlockPos(x, y, z);
            if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()) return AirPocket.Cell.SOLID;
            if (level.getFluidState(pos).is(net.minecraft.tags.FluidTags.WATER)) return AirPocket.Cell.WATER;
            return level.getFluidState(pos).isEmpty() ? AirPocket.Cell.AIR : AirPocket.Cell.SOLID;
        }, new PathFinder.Pos(eye.getX(), eye.getY(), eye.getZ()), POCKET_RADIUS);
    }

    /** Swims along the way, cell by cell with the head, until the head is out of the water. */
    private Phase toPocket(java.util.List<PathFinder.Pos> way, int at, int ticks, int tries) {
        if (!player.isUnderWater() || ticks <= 0 || gone()) {
            swim(false);
            if (player.isUnderWater()) return outFromUnderWater(tries);
            surfaced++;
            return wait(AFTER_CARE_TICKS, () -> part(tries));
        }
        Vec3 eye = player.getEyePosition();
        PathFinder.Pos cell = way.get(at);
        double dx = cell.x() + 0.5 - eye.x, dy = cell.y() + 0.5 - eye.y, dz = cell.z() + 0.5 - eye.z;
        if (at < way.size() - 1 && dx * dx + dy * dy + dz * dz < 0.36) return toPocket(way, at + 1, ticks, tries);
        if (dx * dx + dz * dz > 0.04) player.setYRot((float) (net.minecraft.util.Mth.atan2(dz, dx) * net.minecraft.util.Mth.RAD_TO_DEG) - 90);
        mc.options.keyUp.setDown(dx * dx + dz * dz > 0.04);
        mc.options.keyJump.setDown(dy > -0.3 || at == way.size() - 1); // up, or held level against sinking
        return () -> toPocket(way, at, ticks - 1, tries);
    }

    /** The first block over the water above the player's head that is not water, if it is solid and near. */
    @Nullable
    private BlockPos roof() {
        BlockPos pos = BlockPos.containing(player.getEyePosition());
        for (int up = 0; up <= ROOF_SEARCH; up++, pos = pos.above()) {
            if (!level.getFluidState(pos).isEmpty()) continue;
            return level.getBlockState(pos).isAir() ? null : pos;
        }
        return null;
    }

    private void swim(boolean on) {
        mc.options.keyUp.setDown(on);
        mc.options.keyJump.setDown(on);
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
        if (gone() || credits()) return arriving(0);
        if (ticks > PORTAL_TICKS) return stop("the portal did not take the player" + (shutIn
                ? ": the player stood in it already, and has to leave it first, but there is no safe place to step out to (magma, lava or a drop "
                + "around it). Place blocks beside it (place_block), or step out and back by hand (move)" : ""));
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
        return () -> {
            swim(false);
            return false;
        };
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
        caring.report(o, stopped != null && now == player);
        if (ranTicks > 0) {
            JsonObject ran = new JsonObject();
            ran.addProperty("ticks", ranTicks);
            ran.addProperty("blocks", Json.round(ranBlocks));
            o.add("ran_out_of_cloud", ran);
        }
        if (surfaced > 0) o.addProperty("came_up_from_under_water", surfaced);
        if (airReturns > 0) o.addProperty("went_back_for_air", airReturns);
        if (roofsDug > 0) o.addProperty("dug_up_out_of_water", roofsDug);
        if (pocketSwims > 0) o.addProperty("swam_to_air", pocketSwims);
        if (stairSteps > 0) o.addProperty("stairs_dug_down", stairSteps);
        if (dug > 0) o.addProperty("blocks_dug", dug);
        if (placed > 0) o.addProperty("blocks_placed", placed);
        return o;
    }
}
