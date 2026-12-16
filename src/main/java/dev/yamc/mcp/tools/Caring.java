package dev.yamc.mcp.tools;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * What a long task does between its own steps when its {@link Care} asks for it: fights the nearest monster, or eats;
 * and what came of it, for the report. Client thread.
 */
final class Caring {
    /** How a task runs another job as a part of itself ({@link PhasedTask#run}). */
    interface Runner {
        PhasedTask.Phase run(dev.yamc.mcp.client.Ticker.Job<JsonObject> job, Function<JsonObject, PhasedTask.Phase> then);
    }

    private final Care care;
    private final Guard guard;
    private final LocalPlayer player = Ctx.player();
    private final Set<Integer> leftAlone = new HashSet<>();
    private final Map<String, Integer> killed = new TreeMap<>();
    private int ate;
    private boolean noFood;

    Caring(Care care, Guard guard) {
        this.care = care;
        this.guard = guard;
    }

    boolean any() {
        return care.any();
    }

    boolean defend() {
        return care.defend();
    }

    /**
     * Fighting or eating, if it is time to, and then the task's own next phase; else null.
     *
     * @param stop how the task stops, for a monster that cannot be fought
     */
    @Nullable
    PhasedTask.Phase due(Runner runner, Function<String, PhasedTask.Phase> stop, Supplier<PhasedTask.Phase> then) {
        Entity monster = care.defend() ? Care.threat(player, e -> leftAlone.contains(e.getId())) : null;
        if (monster != null) return fight(monster, runner, stop, then);
        if (care.eat() && !noFood && !player.isUsingItem() && Care.hungry(player)) return eat(runner, then);
        return null;
    }

    private PhasedTask.Phase fight(Entity monster, Runner runner, Function<String, PhasedTask.Phase> stop, Supplier<PhasedTask.Phase> then) {
        String name = Regs.name(monster.getType());
        AttackTask attack;
        try {
            attack = new AttackTask(guard, monster, care.minHealth(), false);
        } catch (ToolException e) {
            return stop.apply("a monster is near (" + name + "), and it is not fought: " + e.getMessage());
        }
        return runner.run(attack, result -> {
            if (result.get("killed").getAsBoolean()) killed.merge(name, 1, Integer::sum);
            else leftAlone.add(monster.getId());
            return then.get();
        });
    }

    private PhasedTask.Phase eat(Runner runner, Supplier<PhasedTask.Phase> then) {
        EatTask meal;
        try {
            meal = new EatTask(guard, null, EatTask.FULL);
        } catch (ToolException e) {
            noFood = true;
            return then.get();
        }
        return runner.run(meal, result -> {
            for (JsonElement e : result.getAsJsonArray("eaten")) ate += e.getAsJsonObject().get("count").getAsInt();
            if (!result.get("confirmed").getAsBoolean() && Care.hungry(player)) noFood = true;
            return then.get();
        });
    }

    /** Adds what was fought and eaten, and, if the task stopped, the monsters that are near. */
    void report(JsonObject o, boolean stopped) {
        if (!killed.isEmpty()) {
            JsonObject k = new JsonObject();
            killed.forEach(k::addProperty);
            o.add("killed", k);
        }
        if (!leftAlone.isEmpty()) o.addProperty("monsters_not_reached", leftAlone.size());
        if (ate > 0) o.addProperty("ate", ate);
        if (noFood) o.addProperty("food_note", "The player is hungry and carries no food that eat takes by itself.");
        if (stopped) {
            com.google.gson.JsonArray near = Care.monstersNear(player);
            if (!near.isEmpty()) o.add("monsters_near", near);
        }
    }
}
