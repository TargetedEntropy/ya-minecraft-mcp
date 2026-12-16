package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.tasks.PathFinder;
import dev.yamc.mcp.tasks.WalkableTerrain;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Digs a tunnel one block wide and two high, straight ahead: level, or as stairs down or up. Before each step it looks
 * at what it would open: it stops at water, lava, a missing floor, open space and blocks that hold things, and says
 * which. Blocks that fall into the tunnel are dug again. Places torches behind it. If asked to, it fights the monsters
 * that come near and eats between blocks, then goes back to where it was and digs on. Client thread.
 */
final class TunnelTask extends PhasedTask {
    enum Slope { LEVEL, DOWN, UP }

    static final int MAX_LENGTH = 64;
    private static final int BLOCK_SECONDS = 30;
    /** How often a cell is dug again when blocks keep falling into it. */
    private static final int MAX_FALLS = 16;
    /** Ticks for a block above a dug one to fall into its place. */
    private static final int FALL_TICKS = 15;
    /** Ticks after a fight or a meal before going back: what was killed drops its things. */
    private static final int AFTER_CARE_TICKS = 15;

    /** The ways a tunnel can go. */
    enum Way {
        NORTH(Direction.NORTH), SOUTH(Direction.SOUTH), EAST(Direction.EAST), WEST(Direction.WEST);

        final Direction direction;

        Way(Direction direction) {
            this.direction = direction;
        }
    }

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final Level level = Ctx.level();
    private final WalkableTerrain terrain = new WalkableTerrain(level);
    private final Direction direction;
    private final Slope slope;
    private final int length, minDurability, torchEvery;
    private final @Nullable Integer toY;
    private final BlockPos start;
    private final Map<Item, Integer> before = Inventories.counts(player.getInventory(), false);
    private final Caring caring;
    private BlockPos feet;
    private int steps, dug, torches;

    TunnelTask(Guard guard, Direction direction, Slope slope, int length, @Nullable Integer toY, int minDurability, int torchEvery, Care care) {
        super(guard);
        caring = new Caring(care, guard);
        this.direction = direction;
        this.slope = slope;
        this.length = length;
        this.toY = toY;
        this.minDurability = minDurability;
        this.torchEvery = torchEvery;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        if (player.isPassenger() || !player.onGround() || player.isInWater()) throw new ToolException("The player has to stand on the ground.");
        start = feet = BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
        if (toY != null) {
            if (slope == Slope.LEVEL) throw new ToolException("to_y needs slope=down or up.");
            if (slope == Slope.DOWN ? toY >= feet.getY() : toY <= feet.getY())
                throw new ToolException("to_y must be " + (slope == Slope.DOWN ? "below" : "above") + " the player's feet (y " + feet.getY() + ").");
        }
    }

    @Override
    protected Phase begin() {
        return advance();
    }

    /** Where the feet are after the next step. */
    private BlockPos next() {
        BlockPos ahead = feet.relative(direction);
        return slope == Slope.DOWN ? ahead.below() : slope == Slope.UP ? ahead.above() : ahead;
    }

    /** The cells to open for the next step, from the top down: what falls from above comes down before the tunnel goes on. */
    private List<BlockPos> cells() {
        BlockPos ahead = feet.relative(direction);
        return switch (slope) {
            case LEVEL -> List.of(ahead.above(), ahead);
            case DOWN -> List.of(ahead.above(), ahead, ahead.below());
            // Room above the head to jump, then the step: the block ahead of the feet stays, as the stair.
            case UP -> List.of(feet.above(2), ahead.above(2), ahead.above());
        };
    }

    private boolean open(BlockPos pos) {
        return terrain.at(pos.getX(), pos.getY(), pos.getZ()) == PathFinder.Cell.OPEN;
    }

    private Phase advance() {
        if (steps >= length || toY != null && feet.getY() == toY) return done();
        Phase first = lookAfter();
        if (first != null) return first;
        List<BlockPos> cells = cells();
        BlockPos to = next();
        String danger = danger(cells, to);
        if (danger != null) return stop(danger);
        if (steps > 0 && cells.stream().allMatch(this::open)) return stop("there is nothing to dig ahead: open space (a cave or a room) at " + to.toShortString());
        return dig(cells, 0, 0);
    }

    /** Why the next step should not be dug, or null. */
    @Nullable
    private String danger(List<BlockPos> cells, BlockPos to) {
        for (BlockPos cell : cells) {
            BlockState state = level.getBlockState(cell);
            if (!level.isLoaded(cell)) return "the chunk ahead is not loaded";
            if (!open(cell)) {
                if (state.getDestroySpeed(level, cell) < 0) return Regs.name(state.getBlock()) + " at " + cell.toShortString() + " cannot be broken";
                if (state.hasBlockEntity()) return "there is " + Regs.name(state.getBlock()) + " at " + cell.toShortString() + ": go around it, or mine it yourself";
            }
            // Above the player's own head, what falls lands on them.
            if (cell.equals(feet.above(2)) && level.getBlockState(cell.above()).getBlock() instanceof FallingBlock)
                return Regs.name(level.getBlockState(cell.above()).getBlock()) + " above the player would fall on them";
            String fluid = fluid(cell);
            if (fluid != null) return fluid + " at " + cell.toShortString();
            for (Direction d : Direction.values()) {
                BlockPos beside = cell.relative(d);
                if (d == Direction.DOWN || cells.contains(beside)) continue; // below is the floor, which is looked at by itself
                fluid = fluid(beside);
                if (fluid != null) return fluid + " next to the tunnel, at " + beside.toShortString();
            }
        }
        PathFinder.Cell floor = terrain.at(to.getX(), to.getY() - 1, to.getZ());
        if (floor == PathFinder.Cell.OPEN) return "there is no floor ahead, at " + to.below().toShortString() + ": a drop or a cave";
        if (floor != PathFinder.Cell.FLOOR) return Regs.name(level.getBlockState(to.below()).getBlock()) + " ahead, at " + to.below().toShortString() + ", is not safe to stand on";
        return null;
    }

    @Nullable
    private String fluid(BlockPos pos) {
        FluidState fluid = level.getFluidState(pos);
        return fluid.isEmpty() ? null : fluid.is(FluidTags.LAVA) ? "lava" : "water";
    }

    /** Digs the cells of a step in order; one that something fell into is dug again. */
    private Phase dig(List<BlockPos> cells, int index, int falls) {
        if (index >= cells.size()) return walk();
        BlockPos cell = cells.get(index);
        if (open(cell)) return dig(cells, index + 1, 0);
        Phase first = lookAfter();
        if (first != null) return first;
        if (falls > MAX_FALLS) return stop("blocks keep falling into the tunnel at " + cell.toShortString());
        if (!MineJob.inReach(player, cell)) return stop("the block at " + cell.toShortString() + " is out of reach");
        boolean falling = level.getBlockState(cell.above()).getBlock() instanceof FallingBlock;
        return run(new DigJob(cell, minDurability, BLOCK_SECONDS), result -> {
            if (!result.get("confirmed").getAsBoolean()) return stop("at " + cell.toShortString() + ": " + result.get("message").getAsString());
            dug++;
            String fluid = fluid(cell);
            if (fluid != null) return stop(fluid + " came into the tunnel at " + cell.toShortString());
            // Sand or gravel above takes a moment to come down.
            return wait(falling ? FALL_TICKS : 0, () -> dig(cells, index, falls + 1));
        });
    }

    /** Fighting or eating, if it is time to, and then back to where the tunnel goes on; else null. */
    @Nullable
    private Phase lookAfter() {
        return caring.due(this::run, this::stop, () -> wait(AFTER_CARE_TICKS, this::back));
    }

    /** Back to the tunnel after a fight, which may have led the player out of it: the next step starts from there. */
    private Phase back() {
        if (BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ()).equals(feet) && player.onGround()) return advance();
        WalkTask walk;
        try {
            walk = new WalkTask(guard, feet, 0);
        } catch (ToolException e) {
            return stop("the player cannot get back into the tunnel at " + feet.toShortString() + ": " + e.getMessage());
        }
        return run(walk, result -> result.get("confirmed").getAsBoolean() ? advance()
                : stop("the player did not get back into the tunnel at " + feet.toShortString()
                        + (result.has("stopped") ? ": " + result.get("stopped").getAsString() : "")));
    }

    private Phase wait(int ticks, Phase then) {
        return ticks <= 0 ? then : () -> wait(ticks - 1, then);
    }

    private Phase walk() {
        BlockPos to = next();
        // What was dug may have opened onto something.
        String danger = danger(List.of(), to);
        if (danger != null) return stop(danger);
        WalkTask walk;
        try {
            walk = new WalkTask(guard, to, 0);
        } catch (ToolException e) {
            return stop("the player cannot walk on to " + to.toShortString() + ": " + e.getMessage());
        }
        return run(walk, result -> {
            if (!result.get("confirmed").getAsBoolean()) return stop(result.has("stopped") ? result.get("stopped").getAsString() : "the player did not get to " + to.toShortString());
            BlockPos behind = feet;
            feet = to;
            steps++;
            return torchEvery > 0 && steps % torchEvery == 0 ? torch(behind) : advance();
        });
    }

    /** Puts a torch where the player just was. Without one, or if it does not stay, the tunnel goes on. */
    private Phase torch(BlockPos pos) {
        if (!Hands.carries(player, s -> s.is(Items.TORCH))) return advance();
        PlaceBlockTask place;
        try {
            place = new PlaceBlockTask(guard, pos, Items.TORCH);
        } catch (ToolException e) {
            return advance();
        }
        return run(place, result -> {
            if (result.get("confirmed").getAsBoolean()) torches++;
            return advance();
        });
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        o.addProperty("direction", direction.getName());
        o.addProperty("steps", steps);
        o.addProperty("blocks_dug", dug);
        o.add("start", Json.pos(start));
        o.add("end", Json.pos(feet));
        if (torchEvery > 0) o.addProperty("torches_placed", torches);
        o.add("picked_up", CollectDropsTask.gained(before, Inventories.counts(player.getInventory(), false)));
        o.addProperty("input_sent", dug > 0 || steps > 0);
        boolean reached = toY != null ? feet.getY() == toY : steps >= length;
        o.addProperty("confirmed", stopped == null && reached);
        caring.report(o, stopped != null);
        if (stopped != null) o.addProperty("stopped", stopped);
        else if (toY != null && !reached) o.addProperty("note", "length was reached before to_y: call again.");
        return o;
    }
}
