package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.building.Region;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;

/**
 * Places the blocks of a saved region that are missing, from the inventory: lowest first, each against a block that is
 * there already, walking to those out of reach. It breaks nothing and does not turn blocks. Client thread.
 */
final class BuildTask extends PhasedTask {
    static final int MAX_BLOCKS = 256;

    /** A block of the region that takes an item to place. */
    private record Wanted(BlockPos pos, Block block, Item item, String state) {}

    /** Why a block is not placed. */
    private enum Problem { IN_THE_WAY, NO_ITEM, NOTHING_TO_PLACE_AGAINST, PLAYER_IN_THE_WAY, NOT_REACHED, NOT_PLACED }

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final Level level = Ctx.level();
    private final List<Wanted> wanted = new ArrayList<>();
    private final int maxBlocks;
    /** Blocks that were tried and are not there, with why: not tried again. */
    private final Map<BlockPos, Problem> failed = new java.util.HashMap<>();
    private final Set<BlockPos> walkedTo = new HashSet<>();
    private final int noItemBlocks;
    private int placed;

    BuildTask(Guard guard, Region region, @Nullable BlockPos origin, int maxBlocks) {
        super(guard);
        this.maxBlocks = maxBlocks;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        String dimension = Regs.id(level.dimension()).toString();
        if (origin == null && !dimension.equals(region.dimension()))
            throw new ToolException("This region was saved in " + region.dimension() + ", but the player is in " + dimension + ". Give x, y and z to build it here.");
        BlockPos min = origin != null ? origin : new BlockPos(region.x(), region.y(), region.z());
        int i = 0, noItem = 0;
        for (BlockPos p : BlockPos.betweenClosed(min, min.offset(region.sizeX() - 1, region.sizeY() - 1, region.sizeZ() - 1))) {
            String state = region.state(i++);
            if (Region.isAir(state) || Region.itemsFor(state) == 0) continue;
            var id = Args.parseId(Region.id(state));
            Block block = BuiltInRegistries.BLOCK.containsKey(id) ? Regs.value(BuiltInRegistries.BLOCK, id) : null;
            Item item = block == null ? Items.AIR : block.asItem();
            if (item == Items.AIR) noItem++;
            else wanted.add(new Wanted(p.immutable(), block, item, state));
        }
        noItemBlocks = noItem;
        if (wanted.isEmpty()) throw new ToolException("This region has no blocks that can be placed from items.");
    }

    /** Also if it is another block of the same item, such as a torch on the floor where one on a wall was saved. */
    private boolean isThere(Wanted w) {
        BlockState now = level.getBlockState(w.pos);
        return now.is(w.block) || now.getBlock().asItem() == w.item;
    }

    /** Why a missing block cannot be placed now, or null if it can. */
    @Nullable
    private Problem problem(Wanted w) {
        Problem tried = failed.get(w.pos);
        if (tried != null) return tried;
        if (!level.getBlockState(w.pos).canBeReplaced()) return Problem.IN_THE_WAY;
        if (!Hands.carries(player, s -> s.is(w.item))) return Problem.NO_ITEM;
        boolean support = false;
        for (Direction d : Direction.values()) support |= !level.getBlockState(w.pos.relative(d)).canBeReplaced();
        if (!support) return Problem.NOTHING_TO_PLACE_AGAINST;
        return player.getBoundingBox().intersects(new AABB(w.pos)) ? Problem.PLAYER_IN_THE_WAY : null;
    }

    @Override
    protected Phase begin() {
        return next();
    }

    private Phase next() {
        if (placed >= maxBlocks) return done();
        Vec3 eye = player.getEyePosition();
        Wanted w = wanted.stream().filter(x -> !isThere(x) && problem(x) == null)
                .min(Comparator.<Wanted>comparingInt(x -> x.pos.getY()).thenComparingDouble(x -> eye.distanceToSqr(Vec3.atCenterOf(x.pos)))).orElse(null);
        if (w == null) return done();
        return place(w, true);
    }

    private Phase place(Wanted w, boolean mayWalk) {
        PlaceBlockTask place;
        try {
            place = new PlaceBlockTask(guard, w.pos, w.item);
        } catch (ToolException e) {
            // Out of reach, most likely: go closer once.
            if (!mayWalk || !walkedTo.add(w.pos)) return fail(w, Problem.NOT_REACHED);
            WalkTask walk;
            try {
                walk = WalkTask.toReach(guard, w.pos);
            } catch (ToolException noWay) {
                return fail(w, Problem.NOT_REACHED);
            }
            return run(walk, result -> WalkTask.playerTookOver(result) ? stop(result.get("stopped").getAsString()) : place(w, false));
        }
        return run(place, result -> {
            if (!isThere(w)) return fail(w, Problem.NOT_PLACED);
            placed++;
            return next();
        });
    }

    private Phase fail(Wanted w, Problem why) {
        failed.put(w.pos, why);
        return next();
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        o.addProperty("blocks", wanted.size());
        o.addProperty("placed", placed);
        int there = 0, turned = 0;
        Map<String, Integer> problems = new TreeMap<>(), items = new TreeMap<>();
        List<BlockPos> first = new ArrayList<>();
        for (Wanted w : wanted) {
            BlockState now = level.getBlockState(w.pos);
            if (isThere(w)) {
                there++;
                if (!BlockStateParser.serialize(now).equals(w.state)) turned++;
                continue;
            }
            Problem why = problem(w);
            // Without a problem, it is only not its turn yet: max_blocks, or the task stopped.
            if (why == null) continue;
            problems.merge(Args.name(why), 1, Integer::sum);
            if (why == Problem.NO_ITEM) items.merge(Regs.name(w.item), 1, Integer::sum);
            else if (first.size() < 8) first.add(w.pos);
        }
        o.addProperty("there_now", there);
        o.addProperty("remaining", wanted.size() - there);
        if (turned > 0) o.addProperty("other_state", turned);
        if (!problems.isEmpty()) {
            JsonObject by = new JsonObject();
            problems.forEach(by::addProperty);
            o.add("not_placed", by);
        }
        if (!items.isEmpty()) {
            JsonObject missing = new JsonObject();
            items.forEach(missing::addProperty);
            o.add("missing_items", missing);
        }
        if (!first.isEmpty()) {
            JsonArray out = new JsonArray();
            first.forEach(p -> out.add(Json.pos(p)));
            o.add("first_not_placed", out);
        }
        if (noItemBlocks > 0) o.addProperty("blocks_without_item", noItemBlocks);
        o.addProperty("input_sent", placed > 0);
        o.addProperty("confirmed", stopped == null && there == wanted.size());
        if (stopped != null) o.addProperty("stopped", stopped);
        else if (placed >= maxBlocks && there < wanted.size() && problems.isEmpty()) o.addProperty("more", "max_blocks was reached: call again.");
        return o;
    }
}
