package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.gear.Gear;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Breaks a block, or all the blocks of its kind that touch it (a vein of ore, a tree's logs): walks to those out of
 * reach, takes the best carried tool for each, and picks up what dropped. Client thread.
 */
final class MineTask extends PhasedTask {
    static final int MAX_BLOCKS = 128;
    /** How far from the first block a vein is followed. */
    private static final int SPREAD = 16;
    private static final int BLOCK_SECONDS = 30;
    private static final int COLLECT_RADIUS = 8;
    /** Ticks for the last drops to land before they are picked up. */
    private static final int DROP_TICKS = 10;

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final Level level = Ctx.level();
    private final Block kind;
    private final int minDurability;
    private final boolean collect;
    private final Set<BlockPos> todo = new LinkedHashSet<>();
    private final Set<BlockPos> walkedTo = new HashSet<>();
    private final List<BlockPos> notReached = new ArrayList<>();
    private final Map<Item, Integer> before = Inventories.counts(player.getInventory(), false);
    private final int wanted;
    private final boolean veinCut;
    private int mined;
    private @Nullable Item tool;
    private @Nullable JsonObject collected;

    MineTask(Guard guard, BlockPos start, boolean vein, int maxBlocks, int minDurability, boolean collect) {
        super(guard);
        this.minDurability = minDurability;
        this.collect = collect;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        BlockState state = level.getBlockState(start);
        if (state.isAir()) throw new ToolException("The block at " + start.toShortString() + " is air.");
        if (state.getDestroySpeed(level, start) < 0) throw new ToolException(Regs.name(state.getBlock()) + " cannot be broken.");
        kind = state.getBlock();
        boolean cut = false;
        if (vein) {
            // Blocks of the same kind that touch, also at corners, as ore and a tree's logs do.
            ArrayDeque<BlockPos> open = new ArrayDeque<>(List.of(start));
            Set<BlockPos> seen = new HashSet<>(open);
            while (!open.isEmpty()) {
                if (todo.size() >= maxBlocks) {
                    cut = true;
                    break;
                }
                BlockPos at = open.poll();
                todo.add(at);
                for (BlockPos next : BlockPos.betweenClosed(at.offset(-1, -1, -1), at.offset(1, 1, 1))) {
                    if (Math.max(Math.max(Math.abs(next.getX() - start.getX()), Math.abs(next.getY() - start.getY())), Math.abs(next.getZ() - start.getZ())) > SPREAD) continue;
                    if (level.getBlockState(next).is(kind) && seen.add(next.immutable())) open.add(next.immutable());
                }
            }
        } else {
            todo.add(start);
        }
        wanted = todo.size();
        veinCut = cut;
    }

    @Override
    protected Phase begin() {
        return next();
    }

    private Phase next() {
        todo.removeIf(p -> !level.getBlockState(p).is(kind)); // something else broke it
        if (todo.isEmpty()) return finish();
        Vec3 eye = player.getEyePosition();
        BlockPos pos = todo.stream().min(Comparator.comparingDouble(p -> eye.distanceToSqr(Vec3.atCenterOf(p)))).orElseThrow();
        if (MineJob.inReach(player, pos)) return takeTool(pos);
        if (!walkedTo.add(pos)) return giveUp(pos);
        WalkTask walk;
        try {
            walk = new WalkTask(guard, pos, 3);
        } catch (ToolException e) {
            return giveUp(pos);
        }
        return run(walk, result -> WalkTask.playerTookOver(result) ? stop(result.get("stopped").getAsString()) : next());
    }

    private Phase giveUp(BlockPos pos) {
        todo.remove(pos);
        notReached.add(pos);
        return next();
    }

    /** Takes the best carried tool for the block in the hand, unless the hand is as good. */
    private Phase takeTool(BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        boolean needsTool = state.requiresCorrectToolForDrops();
        List<Gear.Candidate<ItemStack>> ranked = Gear.rank(Inventories.main(player.getInventory()).stream().filter(s -> !s.isEmpty())
                .map(s -> new Gear.Candidate<>(s, s.isCorrectToolForDrops(state), s.getDestroySpeed(state), SurvivalTools.level(s, Enchantments.EFFICIENCY)))
                .toList(), needsTool);
        if (needsTool && (ranked.isEmpty() || !ranked.get(0).correctForDrops()))
            return stop("nothing carried gets the drops of " + Regs.name(kind) + ": it needs the right tool (see gear_check)");
        List<ItemStack> usable = ranked.stream().filter(c -> c.correctForDrops() || !needsTool).map(Gear.Candidate::item).filter(this::lasts).toList();
        if (!ranked.isEmpty() && usable.isEmpty()) return stop("the tools for " + Regs.name(kind) + " are about to break (min_durability " + minDurability + ")");
        if (usable.isEmpty()) return breakBlock(pos); // a hand is as good as anything carried
        ItemStack best = usable.get(0);
        tool = best.getItem();
        Hands.Brought brought = Hands.bring(mc, player, s -> s == best);
        if (brought instanceof Hands.Brought.Missing) return stop("the tool could not be taken in the hand");
        // From the inventory, the server needs a moment to know what is in the hand.
        return brought instanceof Hands.Brought.Swapped ? wait(2, () -> breakBlock(pos)) : breakBlock(pos);
    }

    private boolean lasts(ItemStack s) {
        return !s.isDamageableItem() || minDurability == 0 || s.getMaxDamage() - s.getDamageValue() > minDurability;
    }

    private Phase wait(int ticks, Phase then) {
        return ticks <= 0 ? then : () -> wait(ticks - 1, then);
    }

    private Phase breakBlock(BlockPos pos) {
        MineJob job;
        try {
            job = new MineJob(pos, BLOCK_SECONDS);
        } catch (ToolException e) {
            return giveUp(pos);
        }
        return run(job, result -> {
            if (!result.get("confirmed").getAsBoolean()) return stop("at " + pos.toShortString() + ": " + result.get("message").getAsString());
            mined++;
            todo.remove(pos);
            return next();
        });
    }

    private Phase finish() {
        if (!collect || mined == 0) return done();
        return wait(DROP_TICKS, () -> {
            try {
                return run(new CollectDropsTask(guard, COLLECT_RADIUS, null), result -> {
                    collected = result;
                    return WalkTask.playerTookOver(result) ? stop(result.get("stopped").getAsString()) : done();
                });
            } catch (ToolException e) {
                return done();
            }
        });
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        o.addProperty("block", Regs.name(kind));
        o.addProperty("blocks", wanted);
        o.addProperty("mined", mined);
        if (veinCut) o.addProperty("more", "The vein has more blocks than max_blocks: call again.");
        if (tool != null) o.addProperty("tool", Regs.name(tool));
        if (!notReached.isEmpty()) {
            JsonArray out = new JsonArray();
            notReached.stream().limit(8).forEach(p -> out.add(Json.pos(p)));
            o.add("not_reached", out);
            o.addProperty("not_reached_count", notReached.size());
        }
        o.add("picked_up", CollectDropsTask.gained(before, Inventories.counts(player.getInventory(), false)));
        if (collected != null && collected.get("left_nearby").getAsInt() > 0) o.addProperty("drops_left_nearby", collected.get("left_nearby").getAsInt());
        o.addProperty("input_sent", true);
        o.addProperty("confirmed", stopped == null && mined == wanted);
        if (stopped != null) o.addProperty("stopped", stopped);
        else if (!notReached.isEmpty()) o.addProperty("note", "Some blocks are out of reach and there is no way to walk closer: they may be too high "
                + "(build up with place_block) or behind something.");
        return o;
    }
}
