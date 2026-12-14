package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.planning.Ballistics;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.function.BooleanSupplier;

/**
 * Shoots a bow or crossbow at a mob or a place: takes the weapon in the hand, draws it, aims above the target for the
 * arrow's fall and ahead of it for its movement, lets go, and watches whether the target was hit. Client thread.
 */
final class ShootTask extends PhasedTask {
    static final int MAX_SHOTS = 16, RANGE = 80;
    /** A bow is fully drawn after 20 ticks; a little longer, so that the server agrees. */
    private static final int DRAW_TICKS = 23;
    /** A crossbow is loaded after 25 ticks. */
    private static final int LOAD_TICKS = 28;
    /** Ticks after an arrow should have arrived in which a hit still counts. */
    private static final int HIT_TICKS = 12;
    /** The ticks over which the target's speed is measured. */
    private static final int SPEED_TICKS = 6;

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final @Nullable Entity target;
    /** How many shots had hit when the target was last looked for. */
    private int hitsWhenSeen;
    private final @Nullable Vec3 point;
    private final int shots;
    private final int arrowsBefore = arrows();
    private final ArrayDeque<Vec3> seen = new ArrayDeque<>();
    private final JsonObject useResult = new JsonObject();
    private @Nullable ItemUse use;
    private @Nullable String weapon;
    private int shot, hits;
    /** Where on the target to aim, from its middle: where an arrow gets to. */
    private Vec3 offset = Vec3.ZERO;
    private boolean dead;

    /** @param target the mob to shoot at, or null to shoot at the point */
    ShootTask(Guard guard, @Nullable Entity target, @Nullable Vec3 point, int shots, float minHealth) {
        super(guard);
        this.target = target;
        this.point = point;
        this.shots = shots;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        if (target == player) throw new ToolException("That is the player.");
        if (target instanceof Player && !dev.yamc.mcp.platform.Settings.ATTACK_PLAYERS.get()) throw new ToolException("Targeting players is off (config: tools.attackPlayers=false). Only the player can turn this on.");
        if (target != null && !target.isAlive()) throw new ToolException(target.getName().getString() + " is not alive.");
        if (!Hands.carries(player, ShootTask::isWeapon)) throw new ToolException("The player carries no bow or crossbow.");
        if (player.getHealth() <= minHealth) throw new ToolException("The player's health (" + Json.round(player.getHealth())
                + ") is already at or below min_health (" + Json.round(minHealth) + "). Eat or rest first, or lower min_health.");
        double distance = aimPoint().distanceTo(player.getEyePosition());
        if (distance > RANGE) throw new ToolException("The target is " + Json.round(distance) + " blocks away: more than " + RANGE + ". Go closer.");
    }

    private static boolean isWeapon(ItemStack s) {
        return s.getItem() instanceof BowItem || s.getItem() instanceof CrossbowItem;
    }

    private int arrows() {
        return Inventories.main(player.getInventory()).stream().filter(s -> s.is(ItemTags.ARROWS)).mapToInt(ItemStack::getCount).sum()
                + (player.getOffhandItem().is(ItemTags.ARROWS) ? player.getOffhandItem().getCount() : 0);
    }

    /** The middle of the target, or the point. */
    private Vec3 aimPoint() {
        return target != null ? target.position().add(0, target.getBbHeight() * 0.5, 0).add(offset) : point;
    }

    private boolean targetGone() {
        return target != null && (!target.isAlive() || target.isRemoved());
    }

    /** How far the target moves in a tick, from where it was seen in the last ticks. The game does not tell the speed of mobs. */
    private Vec3 speed() {
        if (target == null || seen.size() < 2) return Vec3.ZERO;
        return seen.getLast().subtract(seen.getFirst()).scale(1.0 / (seen.size() - 1));
    }

    private void watch() {
        if (target == null) return;
        seen.addLast(target.position());
        if (seen.size() > SPEED_TICKS) seen.removeFirst();
    }

    @Override
    @Nullable
    protected String interruption() {
        watch();
        String why = super.interruption();
        return why == null && Care.cloudAt(player) != null ? Care.IN_CLOUD : why;
    }

    /**
     * Turns the player to where the shot has to go to hit, allowing for where the target will be when it arrives.
     *
     * @return how many ticks the shot will fly, or -1 if the target is out of range
     */
    private double aim(Ballistics.Shot kind) {
        Vec3 from = player.getEyePosition().add(0, -0.1, 0), at = aimPoint(), speed = speed();
        Ballistics.Aim aim = null;
        for (int i = 0; i < 3; i++) {
            double flat = Math.hypot(at.x - from.x, at.z - from.z);
            aim = Ballistics.aim(kind, Math.max(flat, 0.1), at.y - from.y);
            if (aim == null) return -1;
            at = aimPoint().add(speed.scale(aim.ticks()));
        }
        player.setYRot((float) (Mth.atan2(at.z - from.z, at.x - from.x) * Mth.RAD_TO_DEG) - 90);
        player.setXRot((float) -aim.degreesUp());
        return aim.ticks();
    }

    @Override
    protected Phase begin() {
        return next();
    }

    private Phase next() {
        if (targetGone()) {
            dead = true;
            return done();
        }
        if (shot >= shots) return done();
        Hands.Brought brought = Hands.bring(mc, player, ShootTask::isWeapon);
        if (brought instanceof Hands.Brought.Missing) return stop("the weapon is no longer carried");
        // From the inventory, the server needs a moment to know what is in the hand.
        return wait(brought instanceof Hands.Brought.Swapped ? 3 : 1, this::draw);
    }

    private Phase wait(int ticks, Phase then) {
        return ticks <= 0 ? then : () -> wait(ticks - 1, then);
    }

    /**
     * Finds a part of the target that an arrow gets to, and aims there from now on: its middle, its top, or the top
     * edge on this side. Of a crystal on a pillar only that is reached from the ground, by an arrow that comes over the
     * pillar's edge: an arrow shot upwards arrives flatter than the eyes look.
     *
     * @return false if something solid is in the way of all of them
     */
    private boolean findWay(Entity e, Ballistics.Shot kind) {
        net.minecraft.world.phys.AABB box = e.getBoundingBox();
        double up = box.getYsize() / 2 - 0.1;
        Vec3 here = new Vec3(player.getX() - e.getX(), 0, player.getZ() - e.getZ());
        Vec3 side = here.lengthSqr() < 1e-4 ? Vec3.ZERO : here.normalize().scale(box.getXsize() / 2 - 0.1);
        for (Vec3 part : new Vec3[]{offset, Vec3.ZERO, new Vec3(0, up, 0), side.add(0, up, 0)}) {
            if (!flightClear(box.getCenter().add(part), kind)) continue;
            offset = part;
            return true;
        }
        return false;
    }

    /** Whether nothing solid lies on the way an arrow flies to a point. */
    private boolean flightClear(Vec3 at, Ballistics.Shot kind) {
        Vec3 from = player.getEyePosition().add(0, -0.1, 0);
        double flat = Math.max(Math.hypot(at.x - from.x, at.z - from.z), 0.1);
        Ballistics.Aim aim = Ballistics.aim(kind, flat, at.y - from.y);
        if (aim == null) return false;
        double dx = (at.x - from.x) / flat, dz = (at.z - from.z) / flat;
        Vec3 last = null;
        for (double[] p : Ballistics.path(kind, aim.degreesUp(), flat)) {
            Vec3 next = from.add(dx * p[0], p[1], dz * p[0]);
            if (last != null && player.level().clip(new net.minecraft.world.level.ClipContext(last, next, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, player)).getType() != net.minecraft.world.phys.HitResult.Type.MISS) return false;
            last = next;
        }
        return last != null;
    }

    private Phase draw() {
        ItemStack held = player.getMainHandItem();
        weapon = Regs.name(held.getItem());
        if (player.getProjectile(held).isEmpty()) return stop("there are no arrows left");
        boolean crossbow = held.getItem() instanceof CrossbowItem;
        // Arrows are not spent on what is behind a wall, unless the last one hit all the same.
        if (target != null && !findWay(target, crossbow ? Ballistics.Shot.CROSSBOW : Ballistics.Shot.BOW) && hits == hitsWhenSeen)
            return stop("an arrow does not get to the target from here: something is in the way. Go where it does: to the side, or farther "
                    + "away from what the target stands on (an arrow shot upwards from far away comes in flatter)");
        hitsWhenSeen = hits;
        if (crossbow && CrossbowItem.isCharged(held)) return fire();
        if (aim(crossbow ? Ballistics.Shot.CROSSBOW : Ballistics.Shot.BOW) < 0) return stop("the target is out of range");
        use = new ItemUse(mc, player, InteractionHand.MAIN_HAND, crossbow ? LOAD_TICKS : DRAW_TICKS);
        if (use.start(useResult) != null) return stop("the weapon could not be drawn");
        return () -> hold(crossbow);
    }

    private Phase hold(boolean crossbow) {
        if (targetGone()) return next();
        double flight = aim(crossbow ? Ballistics.Shot.CROSSBOW : Ballistics.Shot.BOW);
        if (flight < 0) return stop("the target is out of range");
        if (use.tick() == null) return () -> hold(crossbow);
        use = null;
        // A crossbow is only loaded now: using it again shoots.
        return crossbow ? wait(2, this::fire) : shotFlies(flight);
    }

    /** Shoots a loaded crossbow. */
    private Phase fire() {
        double flight = aim(Ballistics.Shot.CROSSBOW);
        if (flight < 0) return stop("the target is out of range");
        // In the next tick, when the server knows where the player looks.
        return () -> {
            mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
            return shotFlies(flight);
        };
    }

    private Phase shotFlies(double flight) {
        shot++;
        float health = health();
        return watchHit((int) Math.ceil(flight) + HIT_TICKS, health);
    }

    private float health() {
        return target instanceof LivingEntity l ? l.getHealth() : 0;
    }

    private Phase watchHit(int ticks, float healthBefore) {
        boolean hurt = targetGone() || target instanceof LivingEntity l && (l.getHealth() < healthBefore || l.hurtTime > 0);
        if (hurt) {
            hits++;
            return wait(target instanceof LivingEntity l ? l.hurtTime : 0, this::next); // or the same hit is seen again
        }
        return ticks > 0 ? () -> watchHit(ticks - 1, healthBefore) : next();
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> {
            if (use != null) use.close();
            return false;
        };
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        dead |= targetGone();
        if (target != null) {
            o.addProperty("target", Regs.name(target.getType()));
            o.addProperty("entity_id", target.getId());
            o.addProperty("target_dead", dead);
            if (!dead && target instanceof LivingEntity l) o.addProperty("target_health", Json.round(l.getHealth()));
            o.addProperty("hits", hits);
        }
        if (weapon != null) o.addProperty("weapon", weapon);
        o.addProperty("shots", shot);
        if (mc.player == player) {
            o.addProperty("arrows_used", arrowsBefore - arrows());
            o.addProperty("arrows_left", arrows());
            o.addProperty("health", Json.round(player.getHealth()));
        }
        o.addProperty("input_sent", shot > 0);
        o.addProperty("confirmed", stopped == null && (target == null ? shot == shots : dead || hits > 0));
        if (stopped != null) o.addProperty("stopped", stopped);
        else if (target != null && hits == 0) o.addProperty("note", "No shot was seen to hit: something may be in the way (walls are not looked at), "
                + "or the target moved. A perched ender dragon cannot be hurt by arrows.");
        return o;
    }
}
