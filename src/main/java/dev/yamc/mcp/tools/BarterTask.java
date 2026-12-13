package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Mc;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Barters with a piglin: walks near it, drops gold ingots in front of it, waits while it takes them one by one and
 * throws something back, and picks that up. Client thread.
 */
final class BarterTask extends PhasedTask {
    static final int RANGE = 16;
    /** How near the piglin the gold is dropped from: near enough for it to see, far enough not to pick it up again. */
    private static final double NEAR = 5;
    private static final int APPROACHES = 4;
    /** How far the player goes back from where it dropped the gold. */
    private static final double BACK = 3;
    /** Ticks with no gold lying there and none in the piglin's hand before it is over: a piglin looks at an ingot for 6 seconds. */
    private static final int QUIET_TICKS = 40;
    /** Ticks for the piglin to take the first ingot before giving up. */
    private static final int IGNORED_TICKS = 200;
    private static final int COLLECT_RADIUS = 8;

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final Piglin piglin;
    private final int count;
    private final boolean collect;
    private final Map<Item, Integer> before = Inventories.counts(player.getInventory(), false);
    private int dropped;
    private boolean taken;
    private @Nullable JsonObject collected;

    /** @param target the piglin, or null for the nearest grown one */
    BarterTask(Guard guard, @Nullable Entity target, int count, boolean collect) {
        super(guard);
        this.collect = collect;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        if (target != null && !(target instanceof Piglin)) throw new ToolException("That is " + Regs.name(target.getType()) + ", not a piglin. Only piglins barter (not brutes).");
        piglin = target != null ? (Piglin) target : Ctx.level().getEntitiesOfClass(Piglin.class, player.getBoundingBox().inflate(RANGE), p -> p.isAlive() && !p.isBaby())
                .stream().min(Comparator.comparingDouble(p -> p.distanceToSqr(player)))
                .orElseThrow(() -> new ToolException("There is no grown piglin within " + RANGE + " blocks."));
        if (piglin.isBaby()) throw new ToolException("Baby piglins do not barter: they keep the gold.");
        int carried = before.getOrDefault(Items.GOLD_INGOT, 0);
        if (carried == 0) throw new ToolException("The player carries no minecraft:gold_ingot.");
        this.count = Math.min(count, carried);
    }

    @Override
    protected Phase begin() {
        return approach(0);
    }

    /** Goes near the piglin, again if it walked on meanwhile. */
    private Phase approach(int tries) {
        if (player.distanceTo(piglin) <= NEAR) return hold();
        if (tries >= APPROACHES) return stop("the piglin keeps walking away");
        return walk(() -> new WalkTask(guard, piglin.blockPosition(), NEAR - 2), result -> approach(tries + 1),
                why -> stop("there is no way to walk to the piglin: " + why));
    }

    /** Takes the gold in the hand and looks at the piglin, so that it lands between the two. */
    private Phase hold() {
        Hands.Brought brought = Hands.bring(mc, player, s -> s.is(Items.GOLD_INGOT));
        if (brought instanceof Hands.Brought.Missing) return stop("the gold is no longer carried");
        // Level, at its head: thrown down at its feet from near by, the gold would land where the player picks it up again.
        player.lookAt(EntityAnchorArgument.Anchor.EYES, piglin.getEyePosition());
        // The server has to know the item and the view first.
        return wait(brought instanceof Hands.Brought.Swapped ? 3 : 1, this::drop);
    }

    private Phase wait(int ticks, Phase then) {
        return ticks <= 0 ? then : () -> wait(ticks - 1, then);
    }

    private Phase drop() {
        if (dropped >= count) return stepBack();
        if (!player.getMainHandItem().is(Items.GOLD_INGOT)) return hold(); // the stack ran out: take the next
        if (!Mc.dropSelected(mc, player, false)) return stop("the gold could not be dropped");
        Mc.swing(player, InteractionHand.MAIN_HAND);
        dropped++;
        return this::drop;
    }

    /**
     * Goes a few blocks away from the gold, the way that leads away from the piglin: a player who stays where the gold
     * landed picks it up again. Stays if there is no way.
     */
    private Phase stepBack() {
        Vec3 away = player.position().subtract(piglin.position()).multiply(1, 0, 1);
        if (away.lengthSqr() < 0.01) return () -> watch(0, 0);
        Vec3 to = player.position().add(away.normalize().scale(BACK));
        return walk(() -> new WalkTask(guard, BlockPos.containing(to), 1), result -> watch(0, 0), why -> watch(0, 0));
    }

    private int goldLying() {
        return Ctx.level().getEntitiesOfClass(ItemEntity.class, piglin.getBoundingBox().inflate(COLLECT_RADIUS), e -> e.isAlive() && e.getItem().is(Items.GOLD_INGOT))
                .stream().mapToInt(e -> e.getItem().getCount()).sum();
    }

    private Phase watch(int quiet, int ignored) {
        if (!piglin.isAlive()) return stop("the piglin is gone");
        boolean looking = piglin.getOffhandItem().is(Items.GOLD_INGOT);
        taken |= looking;
        if (looking || goldLying() > 0) {
            if (!taken && ignored > IGNORED_TICKS) return stop("the piglin does not take the gold: it may not see it, or be busy fighting");
            return () -> watch(0, ignored + 1);
        }
        if (quiet < QUIET_TICKS) return () -> watch(quiet + 1, ignored);
        if (!collect) return done();
        try {
            return run(new CollectDropsTask(guard, COLLECT_RADIUS, null), result -> {
                collected = result;
                return WalkTask.playerTookOver(result) ? stop(result.get("stopped").getAsString()) : done();
            });
        } catch (ToolException e) {
            return done();
        }
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        int lying = mc.player == player && piglin.isAlive() ? goldLying() : 0;
        o.addProperty("piglin", piglin.getId());
        o.addProperty("dropped", dropped);
        if (lying > 0) o.addProperty("gold_left_lying", lying);
        int goldNow = Inventories.counts(player.getInventory(), false).getOrDefault(Items.GOLD_INGOT, 0);
        int back = goldNow - (before.getOrDefault(Items.GOLD_INGOT, 0) - dropped);
        if (back > 0) o.addProperty("gold_picked_up_again", back);
        o.add("picked_up", CollectDropsTask.gained(before, Inventories.counts(player.getInventory(), false)));
        if (collected != null && collected.get("left_nearby").getAsInt() > 0) o.addProperty("drops_left_nearby", collected.get("left_nearby").getAsInt());
        o.addProperty("input_sent", dropped > 0);
        o.addProperty("confirmed", stopped == null && dropped == count && taken && lying == 0);
        if (stopped != null) o.addProperty("stopped", stopped);
        else if (!taken) o.addProperty("note", "The gold is gone, but the piglin was not seen holding it: something else may have taken it.");
        return o;
    }
}
