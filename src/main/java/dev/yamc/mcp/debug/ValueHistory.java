package dev.yamc.mcp.debug;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.yamc.mcp.util.Change;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/** The values of something over game ticks: the first ones, and every change after that. Uses no Minecraft classes. */
public final class ValueHistory {
    private final int maxChanges;
    private final JsonArray changes = new JsonArray();
    private @Nullable Map<String, String> first, last;
    private long firstTick, lastTick;
    private int samples;
    private long missed;
    private int dropped;

    public ValueHistory(int maxChanges) {
        this.maxChanges = maxChanges;
    }

    /** Adds the values at a tick. A tick that was already added is ignored. */
    public void add(long tick, Map<String, String> values) {
        if (first == null) {
            first = values;
            firstTick = tick;
        } else {
            if (tick <= lastTick) return;
            missed += tick - lastTick - 1;
            record(tick - firstTick, last, values);
        }
        samples++;
        last = values;
        lastTick = tick;
    }

    private void record(long tick, Map<String, String> before, Map<String, String> after) {
        for (Change<String> change : Change.between(before, after, String::equals)) {
            if (changes.size() >= maxChanges) {
                dropped++;
                continue;
            }
            JsonObject c = new JsonObject();
            c.addProperty("tick", tick);
            c.addProperty("value", change.name());
            if (change.before() != null) c.addProperty("from", change.before());
            if (change.after() != null) c.addProperty("to", change.after());
            changes.add(c);
        }
    }

    /** Ticks from the first sample to the last. */
    public long ticks() {
        return lastTick - firstTick;
    }

    public JsonObject json() {
        JsonObject o = new JsonObject();
        o.addProperty("ticks", ticks());
        o.addProperty("samples", samples);
        if (missed > 0) o.addProperty("missed_ticks", missed);
        JsonObject start = new JsonObject();
        if (first != null) first.forEach(start::addProperty);
        o.add("start", start);
        o.add("changes", changes);
        if (dropped > 0) o.addProperty("changes_not_shown", dropped);
        return o;
    }

    /** The plain values inside a JSON value, by path (a.b[0].c), keeping the paths that pass. */
    public static Map<String, String> flatten(String path, JsonElement json, Predicate<String> keep) {
        Map<String, String> out = new TreeMap<>();
        flatten(path, json, keep, out);
        return out;
    }

    private static void flatten(String path, JsonElement e, Predicate<String> keep, Map<String, String> out) {
        if (e.isJsonObject()) {
            for (Map.Entry<String, JsonElement> x : e.getAsJsonObject().entrySet())
                flatten(path.isEmpty() ? x.getKey() : path + "." + x.getKey(), x.getValue(), keep, out);
        } else if (e.isJsonArray()) {
            for (int i = 0; i < e.getAsJsonArray().size(); i++) flatten(path + "[" + i + "]", e.getAsJsonArray().get(i), keep, out);
        } else if (keep.test(path)) {
            out.put(path, e.isJsonPrimitive() ? e.getAsString() : "null");
        }
    }
}
