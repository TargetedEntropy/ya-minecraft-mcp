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
        return target != null ? target.position().add(0, target.getBbHeight() * 0.5, 0) : point;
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
        return super.interruption();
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
     * Whether nothing solid lies between the eyes and the target's middle or its top: its feet may stand on a block's edge,
     * and of a crystal on a pillar only the top is seen from the ground.
     */
    private boolean inView(Entity e) {
        net.minecraft.world.phys.AABB box = e.getBoundingBox();
        Vec3 middle = box.getCenter();
        return clear(middle) || clear(new Vec3(middle.x, box.maxY - 0.1, middle.z));
    }

    private boolean clear(Vec3 point) {
        return player.level().clip(new net.minecraft.world.level.ClipContext(player.getEyePosition(), point, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, player)).getType() == net.minecraft.world.phys.HitResult.Type.MISS;
    }

    private Phase draw() {
        ItemStack held = player.getMainHandItem();
        weapon = Regs.name(held.getItem());
        if (player.getProjectile(held).isEmpty()) return stop("there are no arrows left");
        // Arrows are not spent on what is behind a wall, unless the last one went over it and hit.
        if (target != null && hits == hitsWhenSeen && !inView(target))
            return stop("the target cannot be seen from here: something is in the way. Go where it is in view");
        hitsWhenSeen = hits;
        boolean crossbow = held.getItem() instanceof CrossbowItem;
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
