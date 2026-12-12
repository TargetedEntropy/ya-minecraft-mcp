package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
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
    private final @Nullable Item item;
    private final Map<Item, Integer> before = Inventories.counts(player.getInventory(), false);
    private final List<ItemEntity> drops;
    private int unreachable;
    private @Nullable String firstProblem;

    /** @param item the only item to pick up, or null for all */
    CollectDropsTask(Guard guard, int radius, @Nullable Item item) {
        super(guard);
        this.item = item;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        drops = new ArrayList<>(Ctx.level().getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(radius), this::wanted));
    }

    private boolean wanted(ItemEntity e) {
        return e.isAlive() && (item == null || e.getItem().is(item));
    }

    @Override
    protected Phase begin() {
        return next(0);
    }

    private Phase next(int done) {
        drops.removeIf(e -> !e.isAlive());
        if (drops.isEmpty() || done >= MAX_ITEMS) return done();
        ItemEntity drop = drops.stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(player))).orElseThrow();
        drops.remove(drop);
        if (drop.distanceTo(player) < 1.2) return waitFor(drop, PICK_UP_TICKS, done);
        WalkTask walk;
        try {
            walk = new WalkTask(guard, drop.blockPosition(), 1);
        } catch (ToolException e) {
            return skip(e.getMessage(), done);
        }
        return run(walk, result -> {
            if (WalkTask.playerTookOver(result)) return stop(result.get("stopped").getAsString());
            return result.get("confirmed").getAsBoolean() ? waitFor(drop, PICK_UP_TICKS, done) : skip(result.get("stopped").getAsString(), done);
        });
    }

    private Phase skip(String why, int done) {
        unreachable++;
        if (firstProblem == null) firstProblem = why;
        return next(done + 1);
    }

    private Phase waitFor(ItemEntity drop, int ticks, int done) {
        return !drop.isAlive() || ticks <= 0 ? next(done + 1) : () -> waitFor(drop, ticks - 1, done);
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        o.add("picked_up", gained(before, Inventories.counts(player.getInventory(), false)));
        int left = (int) Ctx.level().getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(MAX_RADIUS), this::wanted).size();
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
