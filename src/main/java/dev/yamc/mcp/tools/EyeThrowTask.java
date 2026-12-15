package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.planning.Triangulation;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.McClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.EyeOfEnder;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.function.BooleanSupplier;

/**
 * Throws an eye of ender and watches where it flies: that is the direction to the nearest stronghold. With the throw
 * before it, from another place in the same world, it works out where the two directions cross. Picks the eye up
 * again if it did not break. Client thread.
 */
final class EyeThrowTask extends PhasedTask {
    /** Ticks for the thrown eye to show up, and the most it is watched: it flies for 4 seconds. */
    private static final int APPEAR_TICKS = 20, FLIGHT_TICKS = 140;
    /** Ticks for the eye to drop as an item when its flight is over. */
    private static final int DROP_TICKS = 15;
    /** An eye flies 12 blocks towards a stronghold that is farther away than that; less means it is right there. */
    private static final double FULL_FLIGHT = 11;
    /** Two throws nearer than this, or whose directions differ by fewer degrees, do not give a place. */
    private static final double MIN_APART = 16, MIN_ANGLE = 2;
    private static final int COLLECT_RADIUS = 16;

    /** A throw whose direction is known, and the world it was in: not kept alive by this once the player has left it. */
    private record Thrown(java.lang.ref.WeakReference<Level> level, Triangulation.Ray ray) {}

    /** The last throws, oldest first, to work out the place with the next. Client thread. */
    private static final java.util.List<Thrown> THROWS = new java.util.ArrayList<>();
    private static final int KEPT_THROWS = 6;

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final Level level = Ctx.level();
    private final boolean collect;
    private final int eyesBefore = eyes();
    private final JsonObject result = new JsonObject();
    private @Nullable Vec3 from, to;
    private boolean thrown, dropped;

    EyeThrowTask(Guard guard, boolean collect) {
        super(guard);
        this.collect = collect;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        if (eyesBefore == 0) throw new ToolException("The player carries no minecraft:ender_eye.");
    }

    private int eyes() {
        return dev.yamc.mcp.util.Inventories.counts(player.getInventory(), false).getOrDefault(Items.ENDER_EYE, 0);
    }

    @Override
    protected Phase begin() {
        Hands.Brought brought = Hands.bring(mc, player, s -> s.is(Items.ENDER_EYE));
        if (brought instanceof Hands.Brought.Missing) return stop("the eye is no longer carried");
        player.setXRot(-30); // up, not at a block: on an end portal frame the eye would be put in
        return wait(brought instanceof Hands.Brought.Swapped ? 3 : 1, this::use);
    }

    private Phase wait(int ticks, Phase then) {
        return ticks <= 0 ? then : () -> wait(ticks - 1, then);
    }

    private Phase use() {
        ItemStack held = player.getMainHandItem();
        if (!held.is(Items.ENDER_EYE)) return stop("the eye is no longer in the hand");
        Interaction.result(player, InteractionHand.MAIN_HAND, mc.gameMode.useItem(player, InteractionHand.MAIN_HAND), result);
        return () -> appear(APPEAR_TICKS);
    }

    @Nullable
    private EyeOfEnder nearestEye() {
        return level.getEntitiesOfClass(EyeOfEnder.class, player.getBoundingBox().inflate(6), e -> e.isAlive())
                .stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(player))).orElse(null);
    }

    private Phase appear(int ticks) {
        EyeOfEnder eye = nearestEye();
        if (eye != null) {
            thrown = true;
            from = eye.position();
            return () -> fly(eye, FLIGHT_TICKS);
        }
        return ticks > 0 ? () -> appear(ticks - 1) : done(); // nothing was thrown: the game found no stronghold
    }

    private Phase fly(EyeOfEnder eye, int ticks) {
        if (eye.isAlive() && ticks > 0) {
            to = eye.position();
            return () -> fly(eye, ticks - 1);
        }
        if (to == null) to = from;
        Vec3 end = to;
        return () -> drop(end, DROP_TICKS);
    }

    /** Whether the eye dropped as an item where its flight ended; if not, it broke. */
    private Phase drop(Vec3 end, int ticks) {
        boolean lies = !level.getEntitiesOfClass(ItemEntity.class, new net.minecraft.world.phys.AABB(end, end).inflate(3),
                e -> e.isAlive() && e.getItem().is(Items.ENDER_EYE)).isEmpty();
        if (!lies) return ticks > 0 ? () -> drop(end, ticks - 1) : remember();
        dropped = true;
        if (!collect) return remember();
        try {
            return run(new CollectDropsTask(guard, COLLECT_RADIUS, Items.ENDER_EYE),
                    r -> WalkTask.playerTookOver(r) ? stop(r.get("stopped").getAsString()) : remember());
        } catch (ToolException e) {
            return remember();
        }
    }

    private Triangulation.Ray ray() {
        return new Triangulation.Ray(from.x, from.z, to.x - from.x, to.z - from.z);
    }

    private double flown() {
        return Math.hypot(to.x - from.x, to.z - from.z);
    }

    private Phase remember() {
        return done();
    }

    /**
     * The earlier throws in this world, without this one, which is kept for the next: also one that stopped while the
     * eye flew, since its direction is known. The last few are kept, so that a throw repeated in one place still has the
     * one from far away to cross.
     */
    private java.util.List<Triangulation.Ray> earlierThrows() {
        THROWS.removeIf(t -> t.level.get() != level);
        java.util.List<Triangulation.Ray> rays = THROWS.stream().map(Thrown::ray).toList();
        THROWS.add(new Thrown(new java.lang.ref.WeakReference<>(level), ray()));
        if (THROWS.size() > KEPT_THROWS) THROWS.remove(0);
        return rays;
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        result.addProperty("thrown", thrown);
        result.addProperty("input_sent", true);
        result.addProperty("confirmed", stopped == null && thrown);
        if (stopped != null) result.addProperty("stopped", stopped);
        if (mc.player == player) result.addProperty("eyes_left", eyes());
        if (!thrown) {
            if (stopped == null) result.addProperty("note", "Nothing was thrown: the game finds no stronghold from here. Eyes only work in "
                    + "the Overworld, and some worlds (flat ones) have no strongholds.");
            return result;
        }
        if (to == null) return result;
        result.add("from", Json.vec(from));
        result.add("flew_to", Json.vec(to));
        result.addProperty("broke", !dropped);
        double flown = flown();
        if (flown < 1) {
            result.addProperty("stronghold_here", true);
            result.addProperty("went", to.y < from.y ? "down" : "up");
            result.addProperty("note", "The eye went straight " + (to.y < from.y ? "down" : "up") + ": the stronghold is right here, below. Dig down (tunnel).");
            return result;
        }
        Triangulation.Ray ray = ray();
        result.addProperty("yaw", Json.round(ray.yaw()));
        result.addProperty("compass", dev.yamc.mcp.util.Bearing.of(to.x - from.x, to.z - from.z).direction());
        JsonObject direction = new JsonObject();
        direction.addProperty("x", Json.round((to.x - from.x) / flown));
        direction.addProperty("z", Json.round((to.z - from.z) / flown));
        result.add("direction", direction);
        if (flown < FULL_FLIGHT) {
            result.addProperty("stronghold_near", true);
            result.addProperty("note", "The eye stopped after " + Json.round(flown) + " blocks: the stronghold is about there, below flew_to.");
            return result;
        }
        java.util.List<Triangulation.Ray> before = earlierThrows();
        if (before.isEmpty()) {
            result.addProperty("note", "This is the direction only. Go a few hundred blocks that way and throw again, a little to the side "
                    + "of the line: the second throw gives the place.");
            return result;
        }
        // Of the earlier throws, the one whose direction crosses this one at the widest angle: that is the most exact.
        Triangulation.Fix fix = null;
        double apart = 0;
        for (Triangulation.Ray earlier : before) {
            double far = Math.hypot(ray.x() - earlier.x(), ray.z() - earlier.z());
            apart = Math.max(apart, far);
            Triangulation.Fix f = far < MIN_APART ? null : Triangulation.cross(earlier, ray);
            if (f != null && (fix == null || f.angle() > fix.angle())) fix = f;
        }
        if (fix == null || fix.angle() < MIN_ANGLE) {
            result.addProperty("note", "With the throws before this one, no place can be worked out: the farthest was " + Json.round(apart)
                    + " blocks away and their directions " + (fix == null ? "do not cross" : "differ by only " + Json.round(fix.angle()) + " degrees")
                    + ". Throw again from farther to the side of the line.");
            return result;
        }
        JsonObject estimate = new JsonObject();
        estimate.addProperty("x", Math.round(fix.x()));
        estimate.addProperty("z", Math.round(fix.z()));
        estimate.addProperty("distance", Math.round(fix.far()));
        estimate.addProperty("angle_between_throws", Json.round(fix.angle()));
        result.add("stronghold_estimate", estimate);
        result.addProperty("note", "The estimate is where this throw's direction crosses that of an earlier throw; the smaller the angle between them, "
                + "the less exact. Go there and throw again: near the stronghold the eye goes down.");
        return result;
    }
}
