package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;

/** Walks to items lying nearby, nearest first, and picks them up. Client thread. */
final class CollectDropsTask extends PhasedTask {
    static final int MAX_RADIUS = 16;
    private static final int MAX_ITEMS = 48;
    /** Ticks to wait next to an item: one that was just dropped cannot be picked up at once. */
    private static final int PICK_UP_TICKS = 45;

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final net.minecraft.world.level.Level level = Ctx.level();
    private final @Nullable Item item;
    private final Map<Item, Integer> before = Inventories.counts(player.getInventory(), false);
    private final int radius;
    private final WalkTask.Options options;
    /** Items there was no way to walk to, or that were not picked up in time. */
    private final Set<ItemEntity> givenUp = new HashSet<>();
    private int unreachable;
    private @Nullable String firstProblem;

    /** @param item the only item to pick up, or null for all */
    CollectDropsTask(Guard guard, int radius, @Nullable Item item) {
        this(guard, radius, item, false);
    }

    /** @param dig whether to dig to items that lie where there is no way to walk, such as under what was mined */
    CollectDropsTask(Guard guard, int radius, @Nullable Item item, boolean dig) {
        super(guard);
        this.radius = radius;
        this.item = item;
        this.options = dig ? new WalkTask.Options(true, List.of(), 2, false, null, false) : WalkTask.Options.NONE;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
    }

    private boolean wanted(ItemEntity e) {
        return e.isAlive() && (item == null || e.getItem().is(item));
    }

    /** The items lying within the radius now: some drop later than others. */
    private List<ItemEntity> lying(int around) {
        return level.getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(around), this::wanted);
    }

    @Override
    protected Phase begin() {
        return next(0);
    }

    private Phase next(int done) {
        if (done >= MAX_ITEMS) return done();
        ItemEntity drop = lying(radius).stream().filter(e -> !givenUp.contains(e)).min(Comparator.comparingDouble(e -> e.distanceToSqr(player))).orElse(null);
        if (drop == null) return done();
        if (drop.distanceTo(player) < 1.2) return waitFor(drop, PICK_UP_TICKS, done);
        return walk(() -> walkTo(drop),
                result -> result.get("confirmed").getAsBoolean() ? waitFor(drop, PICK_UP_TICKS, done) : skip(drop, result.get("stopped").getAsString(), done),
                why -> skip(drop, why, done));
    }

    /**
     * A walk to where the item lies, or else next to it. Next to it can be a block above it, in a hole, from where it is
     * not picked up: so that is only the second choice.
     */
    private WalkTask walkTo(ItemEntity drop) {
        BlockPos at = drop.blockPosition();
        // Not into a place beside something that hurts, if next to it will do.
        if (new dev.yamc.mcp.tasks.WalkableTerrain(level).risk(at.getX(), at.getY(), at.getZ()) > 0) return new WalkTask(guard, at, 1, options);
        try {
            return new WalkTask(guard, drop.blockPosition(), 0, options);
        } catch (WalkTask.NoWay e) {
            return new WalkTask(guard, drop.blockPosition(), 1, options);
        }
    }

    private Phase wait(int ticks, Phase then) {
        return ticks <= 0 ? then : () -> wait(ticks - 1, then);
    }

    private Phase skip(ItemEntity drop, String why, int done) {
        givenUp.add(drop);
        unreachable++;
        if (firstProblem == null) firstProblem = why;
        return next(done + 1);
    }

    private Phase waitFor(ItemEntity drop, int ticks, int done) {
        if (!drop.isAlive()) return next(done + 1);
        if (ticks > 0) return () -> waitFor(drop, ticks - 1, done);
        givenUp.add(drop); // the inventory may be full
        return next(done + 1);
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        o.add("picked_up", gained(before, Inventories.counts(player.getInventory(), false)));
        int left = mc.player == player ? lying(radius).size() : 0; // not after leaving the world
        o.addProperty("left_nearby", left);
        if (unreachable > 0) {
            o.addProperty("not_reached", unreachable);
            o.addProperty("first_problem", firstProblem);
        }
        o.addProperty("input_sent", true);
        o.addProperty("confirmed", stopped == null && unreachable == 0 && left == 0);
        if (stopped != null) o.addProperty("stopped", stopped);
        else if (left > 0 && unreachable == 0) o.addProperty("note", "Some items were not picked up: the inventory may be full, or they are farther away.");
        return o;
    }

    /** What the player carries more of now, by item id. */
    static JsonArray gained(Map<Item, Integer> before, Map<Item, Integer> after) {
        Map<String, Integer> more = new TreeMap<>();
        after.forEach((i, count) -> {
            int delta = count - before.getOrDefault(i, 0);
            if (delta > 0) more.put(Regs.name(i), delta);
        });
        JsonArray out = new JsonArray();
        more.forEach((id, count) -> {
            JsonObject e = new JsonObject();
            e.addProperty("item", id);
            e.addProperty("count", count);
            out.add(e);
        });
        return out;
    }
}
