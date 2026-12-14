package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * What a long task does for the player on the way, if asked to: fight the monsters that come near, and eat.
 *
 * @param defend    whether to fight monsters that are near
 * @param eat       whether to eat when hungry
 * @param minHealth with defend: the health at or below which the task stops instead of fighting on
 */
record Care(boolean defend, boolean eat, float minHealth) {
    static final Care NONE = new Care(false, false, 0);
    /** A monster this near is fought; one that far, if the player was just hit: it may be shooting. */
    private static final double NEAR = 8, FAR = 16;
    private static final double MAX_HEIGHT = 5;
    /** How near a mob is that may just have hit the player. */
    private static final double BESIDE = 5;
    /** Food at or below which the player eats: below 18, health does not come back. */
    static final int HUNGRY = 14;
    /** Food below which health does not come back: a hurt player eats then already. */
    private static final int HEALS_FROM = 18;

    static boolean hungry(LocalPlayer player) {
        int food = player.getFoodData().getFoodLevel();
        return food <= HUNGRY || food < HEALS_FROM && player.getHealth() < player.getMaxHealth() - 2;
    }
    /** Fight only when they attack: hitting one makes all of them angry. */
    private static final Set<String> ONLY_IF_ANGRY = Set.of("minecraft:enderman", "minecraft:zombified_piglin", "minecraft:piglin");
    /** Not fought with a sword on the way. */
    private static final Set<String> NEVER = Set.of("minecraft:ender_dragon", "minecraft:wither");

    boolean any() {
        return defend || eat;
    }

    /** Whether this is a monster that would attack the player. */
    private static boolean hostile(Entity e) {
        if (!(e instanceof LivingEntity l) || !l.isAlive() || e.getType().getCategory() != MobCategory.MONSTER) return false;
        String type = Regs.name(e.getType());
        return !NEVER.contains(type) && (!ONLY_IF_ANGRY.contains(type) || e instanceof Mob m && m.isAggressive());
    }

    private static Iterable<Entity> entities() {
        return Ctx.level().entitiesForRendering();
    }

    /** The nearest monster to fight now, or null. */
    @Nullable
    static Entity threat(LocalPlayer player, Predicate<Entity> skip) {
        double range = player.hurtTime > 0 ? FAR : NEAR;
        Entity nearest = null;
        for (Entity e : entities()) {
            if (!hostile(e) || skip.test(e) || e.distanceTo(player) > range || Math.abs(e.getY() - player.getY()) > MAX_HEIGHT) continue;
            // One that only fights when angry may be angry at something else (an enderman at the dragon whose breath hurt
            // it): hitting it would turn it, and its neighbours, on the player. Only when the player was just hit, by one this near.
            if (ONLY_IF_ANGRY.contains(Regs.name(e.getType())) && (player.hurtTime <= 0 || e.distanceTo(player) > BESIDE)) continue;
            if (!player.hasLineOfSight(e)) continue;
            if (nearest == null || e.distanceToSqr(player) < nearest.distanceToSqr(player)) nearest = e;
        }
        return nearest;
    }

    /** The clouds that may hurt, as they are now. Whose they are is not known here: every cloud counts. */
    static java.util.List<dev.yamc.mcp.tasks.WalkableTerrain.Cloud> clouds() {
        java.util.List<dev.yamc.mcp.tasks.WalkableTerrain.Cloud> out = new java.util.ArrayList<>();
        for (Entity e : entities())
            if (e instanceof net.minecraft.world.entity.AreaEffectCloud c && c.isAlive())
                out.add(new dev.yamc.mcp.tasks.WalkableTerrain.Cloud(c.getX(), c.getY(), c.getZ(), c.getRadius()));
        return out;
    }

    /** The cloud the player stands in, or null. */
    @Nullable
    static dev.yamc.mcp.tasks.WalkableTerrain.Cloud cloudAt(LocalPlayer player) {
        for (dev.yamc.mcp.tasks.WalkableTerrain.Cloud c : clouds()) if (c.covers(player.getX(), player.getY(), player.getZ())) return c;
        return null;
    }

    /** The cloud the player stands in or within a distance of, or null. */
    @Nullable
    static dev.yamc.mcp.tasks.WalkableTerrain.Cloud cloudNear(LocalPlayer player, double margin) {
        for (dev.yamc.mcp.tasks.WalkableTerrain.Cloud c : clouds()) if (c.near(player.getX(), player.getY(), player.getZ(), margin)) return c;
        return null;
    }

    static final String IN_CLOUD = "the player stands in a cloud that may hurt (a dragon's breath, a lingering potion): go out of it first";

    /** The kinds of monsters within sixteen blocks, with how many, nearest kind first: for a task that stopped. */
    static JsonArray monstersNear(LocalPlayer player) {
        TreeMap<String, double[]> kinds = new TreeMap<>(); // count, nearest
        for (Entity e : entities()) {
            double d = e.distanceTo(player);
            if (!hostile(e) || d > FAR) continue;
            double[] k = kinds.computeIfAbsent(Regs.name(e.getType()), x -> new double[]{0, Double.MAX_VALUE});
            k[0]++;
            k[1] = Math.min(k[1], d);
        }
        JsonArray out = new JsonArray();
        kinds.entrySet().stream().sorted(Comparator.comparingDouble(k -> k.getValue()[1])).forEach(k -> {
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            o.addProperty("type", k.getKey());
            o.addProperty("count", (int) k.getValue()[0]);
            o.addProperty("nearest", Math.round(k.getValue()[1] * 10) / 10.0);
            out.add(o);
        });
        return out;
    }
}
