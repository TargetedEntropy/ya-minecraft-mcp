package dev.yamc.mcp.tools;

import dev.yamc.mcp.util.McClient;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import dev.yamc.mcp.client.EventLog;
import dev.yamc.mcp.client.Ticker;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/** One interaction of the player, with its target already found: so what is watched is what is used. Client thread. */
sealed interface Interaction {

    /** Does it, adding what is known at once. */
    void send(Minecraft mc, LocalPlayer p, JsonObject o);

    /** Whether it is meant to be done with a screen open. */
    default boolean usesScreen() {
        return false;
    }

    /** Adds what it might change besides the player, by name. */
    default void watch(Minecraft mc, Map<String, Object> state) {}

    record UseItem(InteractionHand hand) implements Interaction {
        @Override
        public void send(Minecraft mc, LocalPlayer p, JsonObject o) {
            result(p, hand, mc.gameMode.useItem(p, hand), o);
        }
    }

    record UseOnBlock(BlockHitResult hit, InteractionHand hand) implements Interaction {
        @Override
        public void send(Minecraft mc, LocalPlayer p, JsonObject o) {
            result(p, hand, mc.gameMode.useItemOn(p, hand, hit), o);
            o.add("pos", Json.pos(hit.getBlockPos()));
            o.addProperty("face", hit.getDirection().getName());
        }

        /** The block, and the one a block would be placed in. */
        @Override
        public void watch(Minecraft mc, Map<String, Object> state) {
            for (BlockPos pos : new BlockPos[]{hit.getBlockPos(), hit.getBlockPos().relative(hit.getDirection())})
                state.put("block " + pos.toShortString(), mc.level.getBlockState(pos));
        }
    }

    record Attack(Entity target) implements Interaction {
        @Override
        public void send(Minecraft mc, LocalPlayer p, JsonObject o) {
            mc.gameMode.attack(p, target);
            Mc.swing(p, InteractionHand.MAIN_HAND);
            describe(target, p, o);
        }

        @Override
        public void watch(Minecraft mc, Map<String, Object> state) {
            watchEntity(target, state);
        }
    }

    record UseOnEntity(Entity target, InteractionHand hand) implements Interaction {
        @Override
        public void send(Minecraft mc, LocalPlayer p, JsonObject o) {
            result(p, hand, Mc.interact(mc, p, target, hand), o);
            describe(target, p, o);
        }

        @Override
        public void watch(Minecraft mc, Map<String, Object> state) {
            watchEntity(target, state);
        }
    }

    record Drop(boolean stack) implements Interaction {
        @Override
        public void send(Minecraft mc, LocalPlayer p, JsonObject o) {
            if (Mc.dropSelected(mc, p, stack)) Mc.swing(p, InteractionHand.MAIN_HAND);
        }
    }

    record SwapHands() implements Interaction {
        @Override
        public void send(Minecraft mc, LocalPlayer p, JsonObject o) {
            KeyMapping.click(InputConstants.getKey(mc.options.keySwapOffhand.saveString()));
        }
    }

    record Respawn() implements Interaction {
        @Override
        public void send(Minecraft mc, LocalPlayer p, JsonObject o) {
            if (!p.isDeadOrDying()) throw new ToolException("Player is not dead.");
            p.respawn();
            McClient.setScreen(mc, null);
        }

        /** The death screen. */
        @Override
        public boolean usesScreen() {
            return true;
        }
    }

    // ------------------------------------------------------------------

    /** Does what the arguments say, and reports what it changed. */
    static Ticker.Job<JsonObject> start(Args a) {
        Minecraft mc = Ctx.mc();
        LocalPlayer p = Ctx.player();
        String action = a.reqStr("action");
        Interaction interaction = from(a.reqChoice("action", Action.class), a, mc, p);
        boolean sneak = a.bool("sneak", false);
        // A screen that is open: respawn needs its screen; sneaking cannot start with one open; anything else warns of it.
        if (sneak && interaction.usesScreen()) throw new ToolException("sneak does not apply to " + action + ".");
        if (sneak && McClient.screen(mc) != null) throw new ToolException("Cannot sneak while a screen is open. Use close_screen first. Nothing was sent.");
        Supplier<Ticker.Job<JsonObject>> input = () -> Effects.observe(() -> state(mc, interaction), () -> {
            JsonObject o = new JsonObject();
            o.addProperty("action", action);
            if (sneak) o.addProperty("sneaking", true);
            if (!interaction.usesScreen()) warnOfScreen(mc, o);
            interaction.send(mc, p, o);
            o.addProperty("seq", EventLog.latest());
            return o;
        }, Effects.Watch.WORLD);
        return sneak ? new WhileSneaking<>(mc, p, input) : input.get();
    }

    private static void warnOfScreen(Minecraft mc, JsonObject o) {
        var screen = McClient.screen(mc);
        if (screen == null) return;
        o.addProperty("screen_open", screen.getClass().getName());
        o.addProperty("warning", "This screen was already open. A player could not do this with it open, so it may not work as expected, "
                + "and if the same screen opens again, no change is seen. Use close_screen first.");
    }

    /** The interact tool's actions. */
    enum Action { USE_ITEM, USE_ON_BLOCK, ATTACK, INTERACT_ENTITY, DROP, DROP_STACK, SWAP_HANDS, RESPAWN }

    private static Interaction from(Action action, Args a, Minecraft mc, LocalPlayer p) {
        InteractionHand hand = "off".equals(a.str("hand", "main")) ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        return switch (action) {
            case USE_ITEM -> new UseItem(hand);
            case USE_ON_BLOCK -> new UseOnBlock(blockHit(a, mc, p), hand);
            case ATTACK -> new Attack(entity(a, mc));
            case INTERACT_ENTITY -> new UseOnEntity(entity(a, mc), hand);
            case DROP -> new Drop(false);
            case DROP_STACK -> new Drop(true);
            case SWAP_HANDS -> new SwapHands();
            case RESPAWN -> new Respawn();
        };
    }

    private static BlockHitResult blockHit(Args a, Minecraft mc, LocalPlayer p) {
        if (a.has("x")) {
            BlockPos pos = Ctx.reqPos(a);
            Direction face = a.has("face") ? Direction.byName(a.str("face", "up")) : faceToward(p, pos);
            if (face == null) throw new ToolException("Bad face");
            Vec3 loc = Vec3.atCenterOf(pos).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
            return new BlockHitResult(loc, face, pos, false);
        }
        if (mc.hitResult instanceof BlockHitResult bh && bh.getType() == HitResult.Type.BLOCK) return bh;
        throw new ToolException("No block given and the crosshair is not on a block.");
    }

    private static Entity entity(Args a, Minecraft mc) {
        if (a.has("entity_id")) return Ctx.entity(a.reqInt("entity_id"));
        if (mc.hitResult instanceof EntityHitResult eh) return eh.getEntity();
        throw new ToolException("No entity_id given and the crosshair is not on an entity.");
    }

    /** The face of a block that is turned most toward the player. */
    static Direction faceToward(LocalPlayer p, BlockPos pos) {
        Vec3 d = p.getEyePosition().subtract(Vec3.atCenterOf(pos));
        return Mc.nearestDirection(d.x, d.y, d.z);
    }

    private static Map<String, Object> state(Minecraft mc, Interaction interaction) {
        Map<String, Object> s = new HashMap<>();
        var screen = McClient.screen(mc);
        if (screen != null) s.put("screen", screen.getClass().getName());
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) return s;
        s.put("main_hand", p.getMainHandItem().copy());
        s.put("off_hand", p.getOffhandItem().copy());
        s.put("alive", !p.isDeadOrDying());
        s.put("using_item", p.isUsingItem());
        if (p.getVehicle() != null) s.put("vehicle", p.getVehicle().getId());
        interaction.watch(mc, s);
        return s;
    }

    private static void watchEntity(Entity target, Map<String, Object> state) {
        state.put("target_present", !target.isRemoved());
        if (target instanceof LivingEntity l) state.put("target_health", l.getHealth());
    }

    /** Swings the arm if the result says so, and adds its name. */
    static void result(LocalPlayer p, InteractionHand hand, InteractionResult result, JsonObject o) {
        if (Mc.swings(result)) Mc.swing(p, hand);
        o.addProperty("result", Mc.name(result));
    }

    private static void describe(Entity target, LocalPlayer p, JsonObject o) {
        o.addProperty("target", target.getName().getString());
        o.addProperty("distance", Json.round(target.distanceTo(p)));
    }
}
