package dev.yamc.mcp.loot;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Looks through a loot table, and everything it refers to, for functions that search the world: each roll could hold up
 * the server for a long time. Uses no Minecraft classes. It cannot know what functions added by mods do.
 */
public final class LootSafety {
    private LootSafety() {}

    /** What a loot table's JSON can refer to by id, and that can have functions. Not predicates, which have none. */
    public enum Kind { TABLE, ITEM_MODIFIER }

    /** Fields that hold item functions: each one a function, an id (since 26.3 also without "reference"), or a list of those. */
    private static final Set<String> FUNCTION_FIELDS = Set.of("functions", "modifier", "on_pass", "on_fail");

    private static final String MAP = "exploration_map";

    public record Ref(Kind kind, String id) {
        @Override
        public String toString() {
            return kind.name().toLowerCase(Locale.ROOT).replace('_', ' ') + " " + id;
        }
    }

    @FunctionalInterface
    public interface Source {
        /** The JSON of what is referred to, or null if it cannot be read. */
        @Nullable
        JsonElement get(Ref ref);
    }

    /** Why a table must not be rolled many times, or null if nothing was found. */
    @Nullable
    public static String problem(String table, Source source) {
        Set<Ref> seen = new HashSet<>();
        Deque<Ref> todo = new ArrayDeque<>(Set.of(new Ref(Kind.TABLE, table)));
        while (!todo.isEmpty()) {
            Ref ref = todo.pop();
            if (!seen.add(ref)) continue;
            JsonElement json = source.get(ref);
            if (json == null) return ref + " could not be checked";
            if (json.isJsonPrimitive()) return ref + " could not be read: " + json.getAsString(); // an encoding error
            if (searchesWorld(json)) return ref + " makes treasure maps";
            references(json, todo);
        }
        return null;
    }

    private static boolean searchesWorld(JsonElement e) {
        if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) if (searchesWorld(x)) return true;
        } else if (e.isJsonObject()) {
            // Functions are named by "function", and since 26.3 by "type".
            if (named(e.getAsJsonObject(), "function", MAP) || named(e.getAsJsonObject(), "type", MAP)) return true;
            for (Map.Entry<String, JsonElement> x : e.getAsJsonObject().entrySet()) if (searchesWorld(x.getValue())) return true;
        }
        return false;
    }

    /** Adds what is referred to anywhere in the JSON. */
    public static void references(JsonElement e, Collection<Ref> out) {
        if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) references(x, out);
        } else if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            // A nested table is an id, or the table itself, which is searched below with everything else.
            if (named(o, "type", "loot_table")) add(o, Kind.TABLE, out, "value", "name");
            if (named(o, "function", "reference")) add(o, Kind.ITEM_MODIFIER, out, "name");
            for (Map.Entry<String, JsonElement> x : o.entrySet()) {
                if (FUNCTION_FIELDS.contains(x.getKey())) functionIds(x.getValue(), out);
                references(x.getValue(), out);
            }
        }
    }

    /** A tag (#id) is added as it is. The source cannot find it, so it counts as something that could not be checked. */
    private static void functionIds(JsonElement e, Collection<Ref> out) {
        if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) functionIds(x, out);
        } else if (e.isJsonPrimitive()) {
            out.add(new Ref(Kind.ITEM_MODIFIER, withNamespace(e.getAsString())));
        }
    }

    private static String withNamespace(String id) {
        return id.contains(":") ? id : "minecraft:" + id;
    }

    private static void add(JsonObject o, Kind kind, Collection<Ref> out, String... keys) {
        for (String key : keys) {
            if (!o.has(key) || !o.get(key).isJsonPrimitive()) continue;
            out.add(new Ref(kind, withNamespace(o.get(key).getAsString())));
            return;
        }
    }

    private static boolean named(JsonObject o, String key, String name) {
        if (!o.has(key) || !o.get(key).isJsonPrimitive()) return false;
        String value = o.get(key).getAsString();
        return value.equals(name) || value.equals("minecraft:" + name);
    }
}
