package dev.yamc.mcp.loot;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.SortedSet;
import java.util.TreeSet;

/** What a loot table (as JSON) can give: item entries, tag entries and nested tables. Uses no Minecraft classes. */
public record LootContents(SortedSet<String> items, SortedSet<String> tags, SortedSet<String> tables) {
    public static LootContents of(JsonElement table) {
        LootContents c = new LootContents(new TreeSet<>(), new TreeSet<>(), new TreeSet<>());
        c.walk(table);
        return c;
    }

    private void walk(JsonElement e) {
        if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) walk(x);
        } else if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            String type = text(o, "type"), name = text(o, "name");
            if (type != null && name != null) {
                switch (type) {
                    case "minecraft:item" -> items.add(name);
                    case "minecraft:tag" -> tags.add("#" + name);
                    case "minecraft:loot_table" -> tables.add(name);
                    default -> {}
                }
            }
            String value = text(o, "value");  // a nested table by id; an inline one is walked below
            if ("minecraft:loot_table".equals(type) && value != null) tables.add(value);
            for (Map.Entry<String, JsonElement> x : o.entrySet()) walk(x.getValue());
        }
    }

    private static @Nullable String text(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }
}
