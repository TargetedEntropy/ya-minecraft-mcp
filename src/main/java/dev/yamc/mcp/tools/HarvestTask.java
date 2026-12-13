package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CaveVines;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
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
 * Harvests the crops nearby that are ready: breaks them (or picks berries), picks up what dropped, and plants the same
 * crop again where it stood. Walks to those out of reach. Client thread.
 */
final class HarvestTask extends PhasedTask {
    static final int MAX_RADIUS = 16, MAX_CROPS = 256;
    private static final int UP = 4;
    private static final int BREAK_SECONDS = 10;
    /** Ticks for the server to answer a click, and for the last drops to land. */
    private static final int CLICK_TICKS = 5, DROP_TICKS = 10;

    /** A crop that was ready when the task started. */
    private record Crop(BlockPos pos, Block block) {
        /** Picked by using it, and it stays: berries. */
        boolean picked() {
            return block instanceof SweetBerryBushBlock || block instanceof CaveVines;
        }

        /** What to plant where it stood, or null: only crops that grow on the ground from their own seed. */
        @Nullable
        Item seed() {
            if (!(block instanceof CropBlock || block instanceof NetherWartBlock)) return null;
            Item seed = block.asItem();
            return seed == Items.AIR ? null : seed;
        }
    }

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final Level level = Ctx.level();
    private final boolean replant;
    private final int radius;
    private final List<Crop> todo = new ArrayList<>();
    private final List<Crop> toPlant = new ArrayList<>();
    private final Set<BlockPos> walkedTo = new HashSet<>();
    private final List<BlockPos> notReached = new ArrayList<>();
    private final Map<String, Integer> harvested = new TreeMap<>();
    private final Map<Item, Integer> before = Inventories.counts(player.getInventory(), false);
    private final int found;
    private final boolean more;
    private int replanted, notReplanted;
    private @Nullable String plantProblem;
    private @Nullable JsonObject collected;

    /** @param only the only crop block to harvest, or null for all */
    HarvestTask(Guard guard, int radius, @Nullable Block only, int max, boolean replant) {
        super(guard);
        this.radius = radius;
        this.replant = replant;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        BlockPos c = player.blockPosition();
        List<Crop> ready = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(c.offset(-radius, -UP, -radius), c.offset(radius, UP, radius))) {
            if (!level.isLoaded(pos)) continue;
            BlockState state = level.getBlockState(pos);
            if (only != null && !state.is(only)) continue;
            ExploreTools.Growth growth = ExploreTools.growth(state);
            if (growth != null && growth.ready()) ready.add(new Crop(pos.immutable(), state.getBlock()));
        }
        if (ready.isEmpty()) throw new ToolException("No crop within " + radius + " blocks is ready to harvest" + (only == null ? "" : " (of " + Regs.name(only) + ")") + ". See crop_check.");
        ready.sort(Comparator.comparingDouble(crop -> crop.pos.distSqr(c)));
        found = Math.min(ready.size(), max);
        more = ready.size() > max;
        todo.addAll(ready.subList(0, found));
    }

    @Override
    protected Phase begin() {
        return next();
    }

    private boolean stillReady(Crop crop) {
        BlockState state = level.getBlockState(crop.pos);
        ExploreTools.Growth growth = state.is(crop.block) ? ExploreTools.growth(state) : null;
        return growth != null && growth.ready();
    }

    @Nullable
    private Crop nearest(List<Crop> crops) {
        Vec3 eye = player.getEyePosition();
        return crops.stream().min(Comparator.comparingDouble(crop -> eye.distanceToSqr(Vec3.atCenterOf(crop.pos)))).orElse(null);
    }

    /** Goes within reach of a position, then goes on; or gives up on it if there is no way. */
    private Phase reach(BlockPos pos, Phase then, Phase giveUp) {
        if (!walkedTo.add(pos)) return giveUp;
        return walk(() -> WalkTask.toReach(guard, pos), result -> then, why -> giveUp);
    }

    private Phase next() {
        todo.removeIf(crop -> !stillReady(crop));
        Crop crop = nearest(todo);
        if (crop == null) return collect();
        if (!MineJob.inReach(player, crop.pos)) return reach(crop.pos, this::next, () -> {
            todo.remove(crop);
            notReached.add(crop.pos);
            return next();
        });
        return crop.picked() ? pick(crop) : breakIt(crop);
    }

    private void count(Crop crop) {
        todo.remove(crop);
        harvested.merge(Regs.name(crop.block), 1, Integer::sum);
    }

    private Phase breakIt(Crop crop) {
        MineJob job;
        try {
            job = new MineJob(crop.pos, BREAK_SECONDS);
        } catch (ToolException e) {
            todo.remove(crop);
            notReached.add(crop.pos);
            return next();
        }
        return run(job, result -> {
            if (!result.get("confirmed").getAsBoolean()) return stop("at " + crop.pos.toShortString() + ": " + result.get("message").getAsString());
            count(crop);
            if (replant && crop.seed() != null) toPlant.add(crop);
            return next();
        });
    }

    /** Looks at the bush, and uses it in the next tick, when the server knows the view. */
    private Phase pick(Crop crop) {
        player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(crop.pos));
        return () -> {
            mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(crop.pos), Interaction.faceToward(player, crop.pos), crop.pos, false));
            Mc.swing(player, InteractionHand.MAIN_HAND);
            return wait(CLICK_TICKS, () -> {
                if (stillReady(crop)) return stop("at " + crop.pos.toShortString() + ": the berries were not picked");
                count(crop);
                return next();
            });
        };
    }

    private Phase wait(int ticks, Phase then) {
        return ticks <= 0 ? then : () -> wait(ticks - 1, then);
    }

    /** Picks up what dropped: the seeds to plant may be among it. */
    private Phase collect() {
        if (harvested.isEmpty()) return done();
        return wait(DROP_TICKS, () -> {
            try {
                return run(new CollectDropsTask(guard, radius, null), result -> {
                    collected = result;
                    return WalkTask.playerTookOver(result) ? stop(result.get("stopped").getAsString()) : startPlanting();
                });
            } catch (ToolException e) {
                return startPlanting();
            }
        });
    }

    private Phase startPlanting() {
        walkedTo.clear();
        return plant();
    }

    private Phase plant() {
        toPlant.removeIf(crop -> level.getBlockState(crop.pos).is(crop.block)); // planted
        Crop crop = nearest(toPlant);
        if (crop == null) return done();
        toPlant.remove(crop);
        Item seed = crop.seed();
        if (!level.getBlockState(crop.pos).canBeReplaced()) return notPlanted("something else is there now");
        if (!Hands.carries(player, s -> s.is(seed))) return notPlanted("no " + Regs.name(seed) + " is carried");
        if (!canPlantFromHere(crop.pos)) return reach(crop.pos, () -> place(crop, seed), () -> notPlanted("there is no way to walk to " + crop.pos.toShortString()));
        return place(crop, seed);
    }

    /** Whether the ground under a crop is within reach: a seed is placed against it, which is farther than the crop was. */
    private boolean canPlantFromHere(BlockPos pos) {
        return player.getEyePosition().distanceTo(Vec3.atBottomCenterOf(pos)) <= player.blockInteractionRange() - 0.1;
    }

    private Phase place(Crop crop, Item seed) {
        PlaceBlockTask place;
        try {
            place = new PlaceBlockTask(guard, crop.pos, seed);
        } catch (ToolException e) {
            return notPlanted(e.getMessage());
        }
        return run(place, result -> {
            if (!result.get("confirmed").getAsBoolean()) return notPlanted(result.has("stopped") ? result.get("stopped").getAsString() : "the ground may have changed");
            replanted++;
            return plant();
        });
    }

    private Phase notPlanted(String why) {
        notReplanted++;
        if (plantProblem == null) plantProblem = why;
        return plant();
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        o.addProperty("ready", found);
        if (more) o.addProperty("more", "More crops are ready than max: call again.");
        JsonObject by = new JsonObject();
        harvested.forEach(by::addProperty);
        o.add("harvested", by);
        int total = harvested.values().stream().mapToInt(Integer::intValue).sum();
        o.addProperty("harvested_count", total);
        if (replant) {
            o.addProperty("replanted", replanted);
            int left = notReplanted + toPlant.size();
            if (left > 0) {
                o.addProperty("not_replanted", left);
                if (plantProblem != null) o.addProperty("replant_problem", plantProblem);
            }
        }
        if (!notReached.isEmpty()) {
            JsonArray out = new JsonArray();
            notReached.stream().limit(8).forEach(p -> out.add(Json.pos(p)));
            o.add("not_reached", out);
            o.addProperty("not_reached_count", notReached.size());
        }
        o.add("picked_up", CollectDropsTask.gained(before, Inventories.counts(player.getInventory(), false)));
        if (collected != null && collected.get("left_nearby").getAsInt() > 0) o.addProperty("drops_left_nearby", collected.get("left_nearby").getAsInt());
        o.addProperty("input_sent", true);
        o.addProperty("confirmed", stopped == null && total == found && notReplanted == 0 && toPlant.isEmpty());
        if (stopped != null) o.addProperty("stopped", stopped);
        return o;
    }
}
