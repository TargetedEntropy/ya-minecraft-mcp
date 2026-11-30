package dev.yamc.mcp.packs;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Works out which packs put each entry in a tag, from the tag's files in load order (lowest priority first). An entry
 * is an id or another tag ("#id"). Uses no Minecraft classes.
 */
public final class TagFiles {
    private final Map<String, List<String>> addedBy = new LinkedHashMap<>();
    private final JsonArray files = new JsonArray();

    /** Applies one pack's file. */
    public void add(String pack, JsonObject file) {
        boolean replace = file.has("replace") && file.get("replace").getAsBoolean();
        JsonObject o = new JsonObject();
        o.addProperty("pack", pack);
        o.addProperty("replace", replace);
        if (replace) {
            o.addProperty("dropped", addedBy.size());
            addedBy.clear();
        }
        List<String> added = ids(file, "values");
        for (String id : added) addedBy.computeIfAbsent(id, k -> new ArrayList<>()).add(pack);
        o.addProperty("adds", added.size());
        // NeoForge only: entries to take out of what earlier packs, and this one, added.
        List<String> removed = ids(file, "remove");
        removed.forEach(addedBy::remove);
        if (!removed.isEmpty()) {
            JsonArray arr = new JsonArray();
            removed.forEach(arr::add);
            o.add("removes", arr);
        }
        files.add(o);
    }

    /** Notes a file that could not be read. */
    public void addUnreadable(String pack, String error) {
        JsonObject o = new JsonObject();
        o.addProperty("pack", pack);
        o.addProperty("error", error);
        files.add(o);
    }

    /** Values are ids, or objects with an id that may be missing (required=false). */
    private static List<String> ids(JsonObject file, String key) {
        List<String> out = new ArrayList<>();
        if (!file.has(key)) return out;
        for (JsonElement e : file.getAsJsonArray(key)) {
            String id = e.isJsonObject() ? e.getAsJsonObject().get("id").getAsString() : e.getAsString();
            boolean tag = id.startsWith("#");
            String bare = tag ? id.substring(1) : id;
            out.add((tag ? "#" : "") + (bare.contains(":") ? bare : "minecraft:" + bare));
        }
        return out;
    }

    /** The files in load order. */
    public JsonArray files() {
        return files;
    }

    /** For each entry left in the tag, the packs that add it, in load order. */
    public Map<String, List<String>> entries() {
        return addedBy;
    }
}
