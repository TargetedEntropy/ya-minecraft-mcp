package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.tasks.PathFinder;
import dev.yamc.mcp.tasks.PathFinder.Cell;
import dev.yamc.mcp.tasks.PathFinder.Pos;
import dev.yamc.mcp.tasks.WalkableTerrain;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.McClient;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Goes to a place on foot: holds forward, jumps, opens doors, climbs ladders and swims at the surface. If allowed, digs
 * through blocks and places blocks to cross gaps and to get up. Stops when the player takes over. Client thread.
 */
final class WalkTask extends PhasedTask {
    /**
     * What a walk may do besides walking.
     *
     * @param dig           whether it may dig through blocks
     * @param place         the items it may place to stand on, in order of preference; empty for none
     * @param minDurability a tool with this many uses left or fewer is not dug with
     * @param partWay       whether to go as near as there is a way, if there is none all the way
     * @param portal        a portal block that the way may end in, or null
     */
    /** @param anyHeight whether only x and z of the goal count */
    record Options(boolean dig, List<Item> place, int minDurability, boolean partWay, @Nullable BlockPos portal, boolean anyHeight) {
        static final Options NONE = new Options(false, List.of(), 2, false, null, false);

        Options atAnyHeight() {
            return new Options(dig, place, minDurability, partWay, portal, true);
        }
    }

    /** The most places a search for a way looks at: more for a goal that is farther away. */
    private static final int MIN_STEPS = 4_000, MAX_STEPS = 20_000;

    /** There is no way to the goal, as far as it was looked for. */
    static final class NoWay extends ToolException {
        NoWay(String message) {
            super(message);
        }
    }
    /** Ticks without getting closer to the next step before giving up. */
    private static final int STUCK_TICKS = 40;
    /** How often blocks are dug for one step: more keep falling in. */
    private static final int MAX_DIGS = 12;
    private static final int DIG_SECONDS = 30;
    /** Ticks to get one block higher on a pillar. */
    private static final int PILLAR_TICKS = 40;
    private static final String LOOKED_AROUND = "the player looked around", PRESSED_A_KEY = "the player pressed a key";

    /** Whether a walk's result says that the player took over, so that a task it was a part of should stop too. */
    static boolean playerTookOver(JsonObject result) {
        String stopped = result.has("stopped") ? result.get("stopped").getAsString() : "";
        return stopped.equals(LOOKED_AROUND) || stopped.startsWith(PRESSED_A_KEY);
    }

    /**
     * A walk to where a block is within reach: near it, or else below or above it, as high as the player stands now.
     *
     * @throws ToolException if there is no way to either
     */
    static WalkTask toReach(Guard guard, BlockPos block) {
        return toReach(guard, block, Options.NONE);
    }

    static WalkTask toReach(Guard guard, BlockPos block, Options options) {
        try {
            return new WalkTask(guard, block, 3, options);
        } catch (ToolException e) {
            return new WalkTask(guard, new BlockPos(block.getX(), Ctx.player().blockPosition().getY(), block.getZ()), 2, options);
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
    private final Options options;
    private final WalkableTerrain terrain;
    private final PathFinder finder;
    private final BlockPos goal;
    private final double range;
    private final Vec3 start = player.position();
    private final List<Pos> path;
    /** Whether the path ends short of the goal, as near as there is a way. */
    private final boolean partWay;
    /** Where this task last made the player look, or null before it has. */
    private @Nullable View view;
    /** Whether a part of this task has the hands and the view now: digging or placing. The player is not watched then. */
    private boolean working;
    private boolean inputSent;
    private @Nullable BlockPos shutAt;
    private int dug, placed;
    /** The sneak key, while a pillar holds it. */
    private @Nullable HeldKeys sneak;
    /** Whether a leg holds the sneak key, to come to rest beside what hurts without sliding into it. */
    private @Nullable HeldKeys slow;

    WalkTask(Guard guard, BlockPos goal, double range) {
        this(guard, goal, range, Options.NONE);
    }

    WalkTask(Guard guard, BlockPos goal, double range, Options options) {
        this(guard, goal, range, options, java.util.Set.of());
    }

    /** @param avoid places the way must not go through: where an earlier walk of the same trip found it shut */
    WalkTask(Guard guard, BlockPos goal, double range, Options options, java.util.Set<BlockPos> avoid) {
        super(guard);
        this.goal = goal;
        this.range = range;
        this.options = options;
        terrain = new WalkableTerrain(level, options.portal, Care.clouds(), avoid);
        // Without any of the blocks left, the way is one that needs none.
        finder = new PathFinder(terrain, options.dig, options.place.stream().anyMatch(i -> Hands.carries(player, s -> s.is(i))));
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        if (player.isPassenger()) throw new ToolException("The player is riding something. Get off first.");
        if (player.getAbilities().flying || player.isFallFlying() || !(player.onGround() || player.isInWater() || player.onClimbable()))
            throw new ToolException("The player has to stand on the ground, be on a ladder or swim, not fly or fall.");
        if (player.isUnderWater()) throw new ToolException("The player's head is under water. Come up first.");
        BlockPos feet = feet();
        // A goal that is near and cannot be reached should not cost as much as one that is far.
        double far = far(feet, goal, options.anyHeight);
        int steps = (int) Math.min(MAX_STEPS, MIN_STEPS + 40 * far * far);
        PathFinder.Result found = finder.find(new Pos(feet.getX(), feet.getY(), feet.getZ()), new Pos(goal.getX(), goal.getY(), goal.getZ()), range, steps, options.anyHeight);
        partWay = found.path() == null && options.partWay && found.nearer() != null;
        if (found.path() == null && !partWay) throw new NoWay(found.cutOff()
                ? "It is too far or too complicated to find a way. Go there in shorter parts."
                : "There is no way there on foot: walking, jumping up one block or across a gap of one, dropping up to " + PathFinder.MAX_DROP
                + ", climbing ladders and vines and swimming at the surface"
                + (options.dig ? ", digging" : "") + (options.place.isEmpty() ? "" : ", placing blocks")
                + ". Only loaded chunks are searched. The target must be where the feet would be.");
        path = partWay ? found.nearer() : found.path();
    }

    /** How far a place is from a goal: in x and z only, if the goal's height does not count. */
    static double far(BlockPos from, BlockPos goal, boolean anyHeight) {
        return anyHeight ? Math.hypot(from.getX() - goal.getX(), from.getZ() - goal.getZ()) : Math.sqrt(from.distSqr(goal));
    }

    /** The block the player's feet are in. A little up, because the top of some blocks (farmland, paths) is below the next one. */
    private BlockPos feet() {
        return BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
    }

    private static BlockPos block(Pos p) {
        return new BlockPos(p.x(), p.y(), p.z());
    }

    private static String place(Pos p) {
        return p.x() + ", " + p.y() + ", " + p.z();
    }

    @Override
    protected Phase begin() {
        return leg(1); // the first position is where the player is
    }

    private Phase leg(int index) {
        if (index >= path.size()) return done();
        Pos from = path.get(index - 1), to = path.get(index);
        return makeWay(from, to, 0, () -> new Leg(from, to, index));
    }

    /** Also stops when the player takes over. This task holds forward and jump itself, so those say nothing. */
    @Override
    @Nullable
    protected String interruption() {
        String why = super.interruption();
        if (why != null || working) return why;
        if (view != null && View.of(player).turnedFrom(view)) return LOOKED_AROUND;
        for (KeyMapping k : new KeyMapping[]{mc.options.keyDown, mc.options.keyLeft, mc.options.keyRight, mc.options.keyShift, mc.options.keyAttack, mc.options.keyUse})
            if (k.isDown() && !(slow != null && k == mc.options.keyShift)) return PRESSED_A_KEY + " (" + k.getName().replace("key.", "") + ")";
        return null;
    }

    private void releaseKeys() {
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
        slow(false);
    }

    /** Holds the sneak key, or lets it go: as a held key, since the game may have it as one that toggles. */
    private void slow(boolean on) {
        if (on && slow == null) slow = HeldKeys.hold(List.of(mc.options.keyShift));
        else if (on) slow.press();
        else if (slow != null) {
            slow.close();
            slow = null;
        }
    }

    @Override
    protected BooleanSupplier cleanUp() {
        releaseKeys();
        if (sneak != null) sneak.close();
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        boolean here = mc.player == player && mc.level == level;
        boolean arrived = here && far(feet(), goal, options.anyHeight) <= range + 0.01;
        Pos end = path.get(path.size() - 1);
        JsonObject o = new JsonObject();
        o.addProperty("input_sent", inputSent);
        o.addProperty("confirmed", arrived);
        if (stopped != null) o.addProperty("stopped", stopped);
        else if (partWay && here && feet().equals(block(end))) {
            o.addProperty("part_way", true);
            o.addProperty("left", Json.round(Math.sqrt(feet().distSqr(goal))));
        } else if (!arrived) o.addProperty("stopped", "the player did not stay there (moved back by the server, or pushed)");
        o.add("start", Json.vec(start));
        o.add("position", Json.vec(player.position()));
        o.addProperty("path_steps", path.size() - 1);
        if (dug > 0) o.addProperty("blocks_dug", dug);
        if (placed > 0) o.addProperty("blocks_placed", placed);
        return o;
    }

    // ------------------------------------------------------------------ digging and placing

    /** The cells that have to be open to get from one position to the next beside it, from the top down. */
    private static List<Pos> body(Pos from, Pos to) {
        if (to.y() == from.y() + 1) return List.of(from.up(2), to.up(1), to);
        if (to.y() == from.y()) return List.of(to.up(1), to);
        List<Pos> cells = new java.util.ArrayList<>();
        for (int y = from.y() + 1; y >= to.y(); y--) cells.add(new Pos(to.x(), y, to.z()));
        return cells;
    }

    private static boolean beside(Pos from, Pos to) {
        return Math.abs(to.x() - from.x()) + Math.abs(to.z() - from.z()) == 1;
    }

    private Cell at(Pos p) {
        return terrain.at(p.x(), p.y(), p.z());
    }

    /** Stops because the way cannot go on through a place, and keeps the place for whoever plans the next walk. */
    private Phase shut(Pos at, String why) {
        shutAt = block(at);
        return stop(why + place(at));
    }

    /** Where the way was found shut, if that is why this walk stopped; else null. */
    @Nullable
    BlockPos shutAt() {
        return shutAt;
    }

    /** Runs a job that needs the hands and the view, and goes on with its result. */
    private Phase work(dev.yamc.mcp.client.Ticker.Job<JsonObject> job, java.util.function.Function<JsonObject, Phase> then) {
        releaseKeys();
        working = true;
        return run(job, result -> {
            working = false;
            view = View.of(player);
            return then.apply(result);
        });
    }

    /** Opens the way to the next position and gives it a floor, if the walk may; then goes on. */
    private Phase makeWay(Pos from, Pos to, int digs, Supplier<Phase> then) {
        if (beside(from, to)) {
            for (Pos cell : body(from, to)) {
                Cell now = at(cell);
                if (now.passable() || now == Cell.WATER && cell.equals(to)) continue;
                if (!options.dig || !terrain.canDig(cell.x(), cell.y(), cell.z()) || digs >= MAX_DIGS) return shut(cell, "the way changed at ");
                return work(new DigJob(block(cell), options.minDurability, DIG_SECONDS), result -> {
                    if (!result.get("confirmed").getAsBoolean()) return stop("at " + place(cell) + ": " + result.get("message").getAsString());
                    dug++;
                    return makeWay(from, to, digs + 1, then);
                });
            }
        }
        if (finder.canStand(to)) return then.get();
        boolean up = to.x() == from.x() && to.z() == from.z() && to.y() > from.y();
        Item item = options.place.stream().filter(i -> Hands.carries(player, s -> s.is(i))).findFirst().orElse(null);
        if (options.place.isEmpty()) return shut(to, "the way changed at ");
        if (item == null) return stop("there are no blocks left to place, at " + place(to));
        if (up) return new Pillar(from, to, item, then);
        PlaceBlockTask floor;
        try {
            floor = new PlaceBlockTask(guard, block(to).below(), item);
        } catch (ToolException e) {
            return stop("no block could be placed at " + place(to.up(-1)) + ": " + e.getMessage());
        }
        return work(floor, result -> {
            if (!result.get("confirmed").getAsBoolean()) return stop("no block could be placed at " + place(to.up(-1)));
            placed++;
            return makeWay(from, to, digs, then);
        });
    }

    /**
     * Going straight up on a pillar: for each block, jumps and places it under the feet. Sneaks, so that a block below
     * that opens a screen is not used instead.
     */
    private final class Pillar implements Phase {
        private final Pos to;
        private final Item item;
        private final Supplier<Phase> then;
        /** The cell that gets the next block: where the feet are. */
        private int y;
        private int ticks, centring;
        private boolean clicked;

        Pillar(Pos from, Pos to, Item item, Supplier<Phase> then) {
            this.to = to;
            this.item = item;
            this.then = then;
            y = from.y();
            working = true;
            releaseKeys();
            sneak = HeldKeys.hold(List.of(mc.options.keyShift));
        }

        private Phase end(Phase next) {
            sneak.close();
            sneak = null;
            mc.options.keyJump.setDown(false);
            mc.options.keyUp.setDown(false);
            working = false;
            view = View.of(player);
            return next;
        }

        @Override
        public Phase tick() {
            if (y >= to.y()) return end(then.get());
            // From the middle of the block: at its edge, something beside it may be in the way of the jump.
            double dx = to.x() + 0.5 - player.getX(), dz = to.z() + 0.5 - player.getZ();
            boolean offCentre = !clicked && player.onGround() && Math.hypot(dx, dz) > 0.15 && centring++ < PILLAR_TICKS;
            mc.options.keyUp.setDown(offCentre);
            if (offCentre) {
                sneak.press(); // so as not to walk off an edge
                player.setYRot((float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90);
                player.setXRot(0);
                inputSent = true;
                return this;
            }
            // Failures here keep the column for the next plan: the same pillar again fails the same way.
            if (++ticks > PILLAR_TICKS) return end(shut(new Pos(to.x(), y, to.z()), "the player could not get up on a block at "));
            sneak.press();
            if (!clicked && Hands.bring(mc, player, s -> s.is(item)) instanceof Hands.Brought.Missing) return end(stop("there are no blocks left to place"));
            player.setXRot(90);
            inputSent = true;
            BlockPos cell = new BlockPos(to.x(), y, to.z());
            if (!clicked) {
                mc.options.keyJump.setDown(player.onGround());
                // High enough for the block to fit under the feet, and the server knows it.
                if (player.getY() >= y + 1 && player.getMainHandItem().is(item)) {
                    mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atBottomCenterOf(cell), Direction.UP, cell.below(), false));
                    clicked = true;
                }
                return this;
            }
            mc.options.keyJump.setDown(false);
            if (!player.onGround()) return this;
            if (player.getY() < y + 0.9) return end(shut(new Pos(to.x(), y, to.z()), "the block under the feet did not stay, at "));
            placed++;
            y++;
            ticks = 0;
            clicked = false;
            return this;
        }
    }

    // ------------------------------------------------------------------ walking

    /** Going to the next position of the path. */
    private final class Leg implements Phase {
        private final Pos from, to;
        private final int index;
        /** Whether this is a jump across a gap. */
        private final boolean gap;
        /** How near the middle of the next position counts as there. */
        private final double near;
        /** Whether the next position is beside something that hurts: the last of the way there is walked slowly. */
        private final boolean careful;
        private double closest = Double.MAX_VALUE;
        private int ticksSinceCloser;
        private boolean openedDoor;

        Leg(Pos from, Pos to, int index) {
            this.from = from;
            this.to = to;
            this.index = index;
            gap = Math.abs(to.x() - from.x()) + Math.abs(to.z() - from.z()) == 2;
            // Before a turn, and at the end, the player has to be in the middle of the block: a third of a block off,
            // it reaches into the block beside it, which may be a berry bush, fire or lava.
            Pos next = index + 1 < path.size() ? path.get(index + 1) : null;
            boolean turns = next == null || (Integer.signum(next.x() - to.x()) != Integer.signum(to.x() - from.x())
                    || Integer.signum(next.z() - to.z()) != Integer.signum(to.z() - from.z()));
            near = turns ? 0.15 : 0.35;
            careful = terrain.risk(to.x(), to.y(), to.z()) > 0;
        }

        @Override
        public Phase tick() {
            double dx = to.x() + 0.5 - player.getX(), dy = to.y() - player.getY(), dz = to.z() + 0.5 - player.getZ();
            double flat = Math.sqrt(dx * dx + dz * dz);
            boolean swimming = player.isInWater(), climbing = player.onClimbable();
            boolean held = player.onGround() || swimming || climbing;
            // A swimmer floats lower than the block the feet are in.
            if (flat < near && Math.abs(dy) < (swimming ? 1 : 0.6) && held) {
                slow(false);
                return leg(index + 1);
            }
            if (isStuck(flat + Math.abs(dy))) return shut(to, "something is in the way at ");
            // The world may have changed since the way was found.
            if (!finder.canStand(to)) return shut(to, "the way changed at ");
            boolean doorClosed = waitForDoor();
            if (flat > 0.08) player.setYRot((float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90);
            view = View.of(player);
            // Right above the next position, the player only has to fall.
            mc.options.keyUp.setDown(!doorClosed && flat > 0.08);
            // At walking speed the player slides a quarter of a block after the key is let go.
            slow(careful && player.onGround() && flat < 0.9 && Math.abs(dy) < 0.1);
            mc.options.keyJump.setDown(!doorClosed && jumps(dy, flat, held, swimming, climbing));
            inputSent = true;
            return this;
        }

        private boolean jumps(double dy, double flat, boolean held, boolean swimming, boolean climbing) {
            if (gap) {
                // With a short run, from near the edge; what is left to go then is more than a block.
                double run = Math.hypot(player.getX() - (from.x() + 0.5), player.getZ() - (from.z() + 0.5));
                return player.onGround() && run >= 0.3 && flat > 1;
            }
            return dy > 0.6 && flat < 1.3 && held       // a step up, also out of water and off the top of a ladder
                    || climbing && dy > 0.1 && flat < 0.5  // up a ladder
                    || swimming && !player.onGround();     // staying afloat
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
            BlockPos feet = block(to);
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
