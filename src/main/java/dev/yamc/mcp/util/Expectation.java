package dev.yamc.mcp.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Checks a JSON result against what was expected of it: values by path, such as {@code confirmed} or
 * {@code items.0.id}. Uses no Minecraft classes.
 */
public final class Expectation {
    private Expectation() {}

    /** The value at a path of member names and list places, separated by dots; null if there is none. */
    @Nullable
    public static JsonElement at(JsonElement root, String path) {
        JsonElement here = root;
        for (String part : path.split("\\.")) {
            if (here == null) return null;
            if (here.isJsonObject()) {
                here = here.getAsJsonObject().get(part);
            } else if (here.isJsonArray() && part.matches("\\d{1,9}")) {
                int i = Integer.parseInt(part);
                here = i < here.getAsJsonArray().size() ? here.getAsJsonArray().get(i) : null;
            } else {
                return null;
            }
        }
        return here;
    }

    /** Whether two values are the same. Numbers are the same if they are as numbers: 1 and 1.0. */
    public static boolean same(JsonElement expected, @Nullable JsonElement actual) {
        if (actual == null) return false;
        if (expected.isJsonPrimitive() && actual.isJsonPrimitive() && expected.getAsJsonPrimitive().isNumber() && actual.getAsJsonPrimitive().isNumber())
            return expected.getAsDouble() == actual.getAsDouble();
        return expected.equals(actual);
    }

    /** How a result differs from what was expected, one line for each path; empty if it does not. */
    public static List<String> differences(JsonObject expected, JsonElement result) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, JsonElement> e : expected.entrySet()) {
            JsonElement actual = at(result, e.getKey());
            if (!same(e.getValue(), actual)) out.add(e.getKey() + " should be " + e.getValue() + ", and is " + (actual == null ? "missing" : actual.toString()));
        }
        return out;
    }
}
