package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

import java.util.function.BooleanSupplier;

/**
 * Waits until the player's health has come back to a level, as a hurt player does in a safe place: eats when the food is
 * too low for health to come back, and stops if the player is hurt again or a monster comes near. Client thread.
 */
final class HealTask extends PhasedTask {
    /** Food below which health does not come back by itself. */
    static final int HEALS_FROM = 18;
    /** Ticks between looks at the health: it comes back half a heart at a time, every four seconds at most. */
    private static final int LOOK_TICKS = 10;

    private final LocalPlayer player = Ctx.player();
    private final float target;
    private final boolean watchMonsters;
    private final float healthBefore = player.getHealth();
    private int ate;
    private @Nullable String monster;

    /**
     * @param target        the health to wait for
     * @param watchMonsters whether a monster coming near stops the wait
     */
    HealTask(Guard guard, float target, boolean watchMonsters) {
        super(guard);
        this.target = Math.min(target, player.getMaxHealth());
        this.watchMonsters = watchMonsters;
        if (player.getHealth() >= this.target)
            throw new ToolException("The player's health is " + round(player.getHealth()) + ", at or above " + round(this.target) + " already.");
        if (cannotHeal() && !hasFood())
            throw new ToolException("Health does not come back with food at " + food() + " (below " + HEALS_FROM + "), and the player carries no food to eat.");
    }

    private int food() {
        return player.getFoodData().getFoodLevel();
    }

    private boolean cannotHeal() {
        return food() < HEALS_FROM && !Ctx.level().getDifficulty().equals(net.minecraft.world.Difficulty.PEACEFUL);
    }

    private boolean hasFood() {
        try {
            new EatTask(guard, null, EatTask.FULL);
            return true;
        } catch (ToolException e) {
            return false;
        }
    }

    private static double round(float f) {
        return Math.round(f * 10) / 10.0;
    }

    @Override
    protected Phase begin() {
        return this::look;
    }

    private Phase look() {
        if (player.getHealth() >= target) return done();
        if (watchMonsters) {
            Entity near = Care.threat(player, e -> false);
            if (near != null) {
                monster = dev.yamc.mcp.util.Regs.name(near.getType());
                return stop("a monster came near: " + monster + ", " + Math.round(near.distanceTo(player)) + " blocks away");
            }
        }
        if (cannotHeal()) {
            EatTask eat;
            try {
                eat = new EatTask(guard, null, EatTask.FULL);
            } catch (ToolException e) {
                return stop("health does not come back with food at " + food() + ", and " + e.getMessage().toLowerCase());
            }
            return run(eat, result -> {
                if (!result.get("confirmed").getAsBoolean()) return stop("eating did not work: " + (result.has("stopped") ? result.get("stopped").getAsString() : "nothing was eaten"));
                ate++;
                return this::look;
            });
        }
        return pause(LOOK_TICKS, this::look);
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        o.addProperty("health_before", round(healthBefore));
        o.addProperty("health", round(player.getHealth()));
        o.addProperty("target", round(target));
        o.addProperty("food", food());
        o.addProperty("times_eaten", ate);
        o.addProperty("input_sent", ate > 0);
        o.addProperty("confirmed", player.getHealth() >= target);
        if (stopped != null) {
            o.addProperty("stopped", stopped);
            o.add("monsters_near", Care.monstersNear(player));
        }
        return o;
    }
}
