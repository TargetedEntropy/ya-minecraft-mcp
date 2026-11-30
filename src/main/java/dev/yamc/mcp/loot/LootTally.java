package dev.yamc.mcp.loot;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;

/** Counts what came up over many rolls. Uses no Minecraft classes. */
public final class LootTally {
    private static final class Count {
        int rolls;
        long total;
        int min = Integer.MAX_VALUE, max;
    }

    private final Map<String, Count> byItem = new HashMap<>();
    private int rolls, empty;

    /** Adds one roll: how many of each item id came up. */
    public void add(Map<String, Integer> roll) {
        rolls++;
        if (roll.isEmpty()) empty++;
        roll.forEach((item, n) -> {
            Count c = byItem.computeIfAbsent(item, k -> new Count());
            c.rolls++;
            c.total += n;
            c.min = Math.min(c.min, n);
            c.max = Math.max(c.max, n);
        });
    }

    public int rolls() {
        return rolls;
    }

    /** Adds the results, the most likely items first. */
    public void addTo(JsonObject o) {
        o.addProperty("rolls", rolls);
        o.addProperty("empty_chance", perRoll(empty));
        JsonArray items = new JsonArray();
        byItem.entrySet().stream().sorted(Comparator.comparingInt((Map.Entry<String, Count> e) -> -e.getValue().rolls).thenComparing(Map.Entry::getKey)).forEach(e -> {
            Count c = e.getValue();
            JsonObject i = new JsonObject();
            i.addProperty("item", e.getKey());
            i.addProperty("chance", perRoll(c.rolls));
            i.addProperty("average_per_roll", perRoll(c.total));
            i.addProperty("min_when_dropped", c.min);
            i.addProperty("max_when_dropped", c.max);
            items.add(i);
        });
        o.add("items", items);
    }

    private double perRoll(long n) {
        return rolls == 0 ? 0 : Math.round(1e5 * n / rolls) / 1e5;
    }
}
