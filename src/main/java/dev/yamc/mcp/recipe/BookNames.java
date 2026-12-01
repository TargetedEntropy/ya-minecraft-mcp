package dev.yamc.mcp.recipe;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Names for recipe book entries, which have neither a recipe id nor a recipe type. Uses no Minecraft classes. */
final class BookNames {
    private BookNames() {}

    /** Short, and an id's hash only has digits, so that searches for words do not match the ids themselves. */
    static final String NAMESPACE = "rb";

    private static final BigInteger HASHES = BigInteger.TEN.pow(15);

    private static final Map<String, Map<String, String>> TYPES = Map.of(
            "minecraft:crafting_shaped", Map.of("minecraft:crafting_table", "minecraft:crafting"),
            "minecraft:crafting_shapeless", Map.of("minecraft:crafting_table", "minecraft:crafting"),
            "minecraft:furnace", Map.of("minecraft:furnace", "minecraft:smelting", "minecraft:blast_furnace", "minecraft:blasting",
                    "minecraft:smoker", "minecraft:smoking", "minecraft:campfire", "minecraft:campfire_cooking"),
            "minecraft:stonecutter", Map.of("minecraft:stonecutter", "minecraft:stonecutting"),
            "minecraft:smithing", Map.of("minecraft:smithing_table", "minecraft:smithing"));

    /** The recipe type of an entry, or nothing if it is not a vanilla one. Mods can use the vanilla displays for other types. */
    static Optional<String> type(String display, String station) {
        return Optional.ofNullable(TYPES.getOrDefault(display, Map.of()).get(station));
    }

    /**
     * The path of an entry's id. Made from what the recipe is, because the game's number for an entry can mean another
     * recipe after the server's data changes.
     *
     * @param name    what it makes, or something else that does not change
     * @param display the whole display
     */
    static String path(String name, JsonElement display) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(sorted(display).toString().getBytes(StandardCharsets.UTF_8));
            return name + "/" + new BigInteger(1, hash).mod(HASHES);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every Java has SHA-256
        }
    }

    /** With the keys of objects in order, which is not part of what they mean. */
    private static JsonElement sorted(JsonElement json) {
        if (json.isJsonArray()) {
            JsonArray out = new JsonArray();
            for (JsonElement e : json.getAsJsonArray()) out.add(sorted(e));
            return out;
        }
        if (!json.isJsonObject()) return json;
        Map<String, JsonElement> entries = new TreeMap<>(json.getAsJsonObject().asMap());
        JsonObject out = new JsonObject();
        entries.forEach((key, value) -> out.add(key, sorted(value)));
        return out;
    }
}
