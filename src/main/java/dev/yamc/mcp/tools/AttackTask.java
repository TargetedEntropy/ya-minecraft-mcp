package dev.yamc.mcp.tools;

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
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Fights one mob until it is dead: walks up to it, hits when the attack has recharged, raises a carried shield in
 * between, backs away from a creeper that is about to explode, and picks up what it dropped. Client thread.
 */
final class AttackTask extends PhasedTask {
    /** Ticks without getting closer to a target that is out of reach before giving up. */
    private static final int STUCK_TICKS = 60;
    /** How near a creeper that swells is run from: its blast hurts that far. */
    private static final double BLAST = 7;
    /** How often a way to the target is looked for when going straight at it gets no closer, and how near it has to lead. */
    private static final int MAX_WALKS = 4, WALK_RANGE = 2;
    /** Ticks after the kill before the drops are picked up: they fall, and cannot be picked up at once. */
    private static final int DROP_TICKS = 25;
    private static final int COLLECT_RADIUS = 6;
    /** A shield is raised when the target is this close. */
    private static final double SHIELD_DISTANCE = 5;

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final Level level = Ctx.level();
    private final Entity target;
    private final boolean collect;
    private final float healthBefore = player.getHealth();
    private final Map<Item, Integer> before = Inventories.counts(player.getInventory(), false);
    private @Nullable ItemUse shield;
    private boolean shieldUsable;
    private int hits, ticks;
    private double closest = Double.MAX_VALUE;
    private int walks;
    private int ticksSinceCloser;
    private boolean killed;
    private @Nullable Item weapon;
    private @Nullable JsonObject collected;

    AttackTask(Guard guard, Entity target, float minHealth, boolean collect) {
        super(guard);
        this.target = target;
        this.collect = collect;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        if (target == player) throw new ToolException("That is the player.");
        if (target instanceof Player && !dev.yamc.mcp.platform.Settings.ATTACK_PLAYERS.get()) throw new ToolException("Targeting players is off (config: tools.attackPlayers=false). Only the player can turn this on.");
        if (!target.isAlive() || !target.isAttackable()) throw new ToolException(target.getName().getString() + " cannot be attacked.");
        if (player.getHealth() <= minHealth) throw new ToolException("The player's health (" + Json.round(player.getHealth())
                + ") is already at or below min_health (" + Json.round(minHealth) + "). Eat or rest first, or lower min_health.");
    }

    /** The damage of hitting with an item, as far as the item itself adds to it. */
    private static double damage(ItemStack s) {
        double[] value = {0};
        s.forEachModifier(EquipmentSlot.MAINHAND, (attribute, modifier) -> {
            if (attribute.value() == Attributes.ATTACK_DAMAGE.value() && modifier.operation() == AttributeModifier.Operation.ADD_VALUE) value[0] += modifier.amount();
        });
        return value[0];
    }

    @Override
    @Nullable
    protected String interruption() {
        String why = super.interruption();
        return why == null && Care.cloudAt(player) != null ? Care.IN_CLOUD : why;
    }

    @Override
    protected Phase begin() {
        ItemStack best = Inventories.main(player.getInventory()).stream().max(Comparator.comparingDouble(AttackTask::damage)).orElse(ItemStack.EMPTY);
        Hands.Brought brought = new Hands.Brought.Selected();
        if (damage(best) > damage(player.getMainHandItem())) brought = Hands.bring(mc, player, s -> s == best);
        weapon = player.getMainHandItem().isEmpty() ? null : player.getMainHandItem().getItem();
        // A shield is raised with the use button, which would use what the main hand holds first.
        shieldUsable = player.getOffhandItem().is(Items.SHIELD) && player.getMainHandItem().getUseDuration(player) == 0;
        return brought instanceof Hands.Brought.Swapped ? wait(2, this::fight) : this::fight; // the server then knows the weapon
    }

    private Phase wait(int left, Phase then) {
        return left <= 0 ? then : () -> wait(left - 1, then);
    }

    private Phase fight() {
        ticks++;
        if (target instanceof LivingEntity l && l.isDeadOrDying() || target.isRemoved() && hits > 0 && !(target instanceof LivingEntity)) {
            killed = true;
            return afterKill();
        }
        if (target.isRemoved()) return stop("the target is gone: it went away or was unloaded");
        double distance = Math.sqrt(target.getBoundingBox().distanceToSqr(player.getEyePosition()));
        double reach = player.entityInteractionRange();
        player.lookAt(EntityAnchorArgument.Anchor.EYES, target.getBoundingBox().getCenter());

        // A creeper that is about to explode, the target or another that came up during the fight: away from it first.
        Creeper fuse = swelling();
        if (fuse != null && fuse != target) {
            lowerShield();
            player.lookAt(EntityAnchorArgument.Anchor.EYES, fuse.getBoundingBox().getCenter());
            mc.options.keyUp.setDown(false);
            mc.options.keyDown.setDown(safe(-1, fuse));
            mc.options.keyJump.setDown(player.isInWater());
            return this::fight;
        }
        boolean fleeing = fuse != null;
        boolean forward = !fleeing && distance > reach - 0.8 && safe(1);
        if (distance > reach && isStuck(distance)) {
            // Straight at it does not get there, as around a wall or up a slope: a way is looked for, a few times.
            String why = "could not get closer than " + Json.round(closest) + " blocks to the target";
            if (walks >= MAX_WALKS) return stop(why);
            walks++;
            releaseKeys();
            closest = Double.MAX_VALUE;
            ticksSinceCloser = 0;
            return walk(() -> new WalkTask(guard, target.blockPosition(), WALK_RANGE), result -> this::fight, noWay -> stop(why + ": " + noWay));
        }
        mc.options.keyUp.setDown(forward);
        // Not backwards into lava or off a ledge either: a room with a fight in it may have both.
        mc.options.keyDown.setDown((fleeing || distance < 1) && safe(-1));
        mc.options.keyJump.setDown(player.isInWater() || forward && player.horizontalCollision && player.onGround());

        boolean ready = player.getAttackStrengthScale(0) >= 1;
        if (shield != null && (ready || shield.tick() != null)) lowerShield();
        if (ready && distance <= reach && !player.isUsingItem() && player.hasLineOfSight(target)) {
            mc.gameMode.attack(player, target);
            Mc.swing(player, InteractionHand.MAIN_HAND);
            hits++;
        } else if (!ready && shieldUsable && shield == null && distance < SHIELD_DISTANCE && !player.isUsingItem()) {
            shield = new ItemUse(mc, player, InteractionHand.OFF_HAND, ItemUse.MAX_TICKS);
            if (shield.start(new JsonObject()) != null) { // it did not go up
                shield = null;
                shieldUsable = false;
            }
        }
        return this::fight;
    }

    private void lowerShield() {
        if (shield != null) shield.close();
        shield = null;
    }

    private boolean isStuck(double distance) {
        if (distance < closest - 0.3) {
            closest = distance;
            ticksSinceCloser = 0;
            return false;
        }
        return ++ticksSinceCloser > STUCK_TICKS;
    }

    /**
     * Whether the next block toward the target, or away from it, has ground within a short drop, and no lava or fire.
     *
     * @param way 1 for toward the target, -1 for away from it
     */
    private boolean safe(int way) {
        return safe(way, target);
    }

    /** The nearest creeper within its blast that has started to swell, or null. */
    @Nullable
    private Creeper swelling() {
        Creeper nearest = null;
        for (Creeper c : level.getEntitiesOfClass(Creeper.class, player.getBoundingBox().inflate(BLAST)))
            if (c.getSwellDir() > 0 && (nearest == null || c.distanceToSqr(player) < nearest.distanceToSqr(player))) nearest = c;
        return nearest;
    }

    private boolean safe(int way, Entity target) {
        Vec3 to = target.position().subtract(player.position()).scale(way);
        Vec3 flat = new Vec3(to.x, 0, to.z);
        if (flat.lengthSqr() < 0.01) return true;
        BlockPos ahead = BlockPos.containing(player.position().add(flat.normalize()).add(0, 0.2, 0));
        for (int down = 0; down <= 3; down++) {
            BlockPos pos = ahead.below(down);
            BlockState state = level.getBlockState(pos);
            if (state.getFluidState().is(FluidTags.LAVA) || state.getBlock() instanceof BaseFireBlock) return false;
            if (state.getFluidState().is(FluidTags.WATER) || !state.getCollisionShape(level, pos).isEmpty()) return true;
        }
        return false;
    }

    private void releaseKeys() {
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keyJump.setDown(false);
        lowerShield();
    }

    private Phase afterKill() {
        releaseKeys();
        if (!collect) return done();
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
        return () -> {
            releaseKeys();
            return false;
        };
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        o.addProperty("target", Regs.name(target.getType()));
        o.addProperty("entity_id", target.getId());
        o.addProperty("killed", killed);
        o.addProperty("hits", hits);
        if (!killed && target instanceof LivingEntity l && !target.isRemoved()) {
            o.addProperty("target_health", Json.round(l.getHealth()));
            o.addProperty("target_distance", Json.round(target.distanceTo(player)));
        }
        if (weapon != null) o.addProperty("weapon", Regs.name(weapon));
        o.addProperty("health_before", Json.round(healthBefore));
        o.addProperty("health", Json.round(player.getHealth()));
        o.add("picked_up", CollectDropsTask.gained(before, Inventories.counts(player.getInventory(), false)));
        if (collected != null && collected.get("left_nearby").getAsInt() > 0) o.addProperty("drops_left_nearby", collected.get("left_nearby").getAsInt());
        if (collected != null && collected.has("first_problem")) o.addProperty("drops_problem", collected.get("first_problem").getAsString());
        o.addProperty("ticks", ticks);
        o.addProperty("input_sent", hits > 0);
        o.addProperty("confirmed", killed);
        if (stopped != null) o.addProperty("stopped", stopped);
        return o;
    }

    /** The nearest living entity of a type within some blocks of the player. */
    static Entity nearest(net.minecraft.world.entity.EntityType<?> type, double range) {
        LocalPlayer p = Ctx.player();
        List<Entity> found = new java.util.ArrayList<>();
        for (Entity e : Ctx.level().entitiesForRendering()) if (e.getType() == type && e != p && e.isAlive() && e.distanceTo(p) <= range) found.add(e);
        return found.stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(p)))
                .orElseThrow(() -> new ToolException("There is no " + Regs.name(type) + " within " + (int) range + " blocks. See nearby_entities."));
    }
}
