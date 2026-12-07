package dev.yamc.mcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/** Typed accessor over the JSON arguments of a tools/call request. */
public final class Args {
    private final JsonObject obj;

    public Args(JsonObject obj) {
        this.obj = obj == null ? new JsonObject() : obj;
    }

    public JsonObject raw() {
        return obj;
    }

    public boolean has(String key) {
        return obj.has(key) && !obj.get(key).isJsonNull();
    }

    /** Whether an argument has something in it: not blank text or an empty list, which clients can send for none. */
    public boolean hasValue(String key) {
        return has(key) && (obj.get(key).isJsonArray() ? !obj.getAsJsonArray(key).isEmpty() : !str(key, "").isBlank());
    }

    public String str(String key, String def) {
        if (!has(key)) return def;
        JsonElement e = obj.get(key);
        return e.isJsonPrimitive() ? e.getAsString() : e.toString();
    }

    /** The enum constant named (case-insensitively) by this argument, or {@code def} when it is absent. */
    public <E extends Enum<E>> E choice(String key, E def) {
        return has(key) ? named(key, def.getDeclaringClass()) : def;
    }

    /** The enum constant named by a required argument. */
    public <E extends Enum<E>> E reqChoice(String key, Class<E> type) {
        reqStr(key);
        return named(key, type);
    }

    /** The enum constant named by this argument, or null when it is absent. */
    @Nullable
    public <E extends Enum<E>> E optChoice(String key, Class<E> type) {
        return has(key) ? named(key, type) : null;
    }

    /** The enum constants named by a list argument (or comma-separated text); empty when it is absent. */
    public <E extends Enum<E>> EnumSet<E> choiceSet(String key, Class<E> type) {
        EnumSet<E> out = EnumSet.noneOf(type);
        for (String v : strList(key)) out.add(named(key, v, type));
        return out;
    }

    private <E extends Enum<E>> E named(String key, Class<E> type) {
        return named(key, str(key, ""), type);
    }

    private static <E extends Enum<E>> E named(String key, String value, Class<E> type) {
        String v = value.trim();
        for (E e : type.getEnumConstants()) if (e.name().equalsIgnoreCase(v)) return e;
        throw new ToolException("Unknown " + key + " '" + v + "': use one of " + String.join(", ", choices(type)) + ".");
    }

    /** An enum's constants as argument values: their names in lower case. */
    public static List<String> choices(Class<? extends Enum<?>> type) {
        return Arrays.stream(type.getEnumConstants()).map(Args::name).toList();
    }

    /** An enum constant as an argument value, and as tools report it: its name in lower case. */
    public static String name(Enum<?> e) {
        return e.name().toLowerCase(Locale.ROOT);
    }

    public String reqStr(String key) {
        String v = str(key, null);
        if (v == null || v.isBlank()) throw new ToolException("Missing required argument '" + key + "'");
        return v;
    }

    public int integer(String key, int def) {
        if (!has(key)) return def;
        try {
            return obj.get(key).getAsInt();
        } catch (Exception e) {
            try {
                return (int) Double.parseDouble(obj.get(key).getAsString());
            } catch (Exception e2) {
                throw new ToolException("Argument '" + key + "' must be an integer");
            }
        }
    }

    public int integer(String key, int def, int min, int max) {
        return Math.max(min, Math.min(max, integer(key, def)));
    }

    public int reqInt(String key) {
        if (!has(key)) throw new ToolException("Missing required argument '" + key + "'");
        return integer(key, 0);
    }

    public double reqDbl(String key) {
        if (!has(key)) throw new ToolException("Missing required argument '" + key + "'");
        return dbl(key, 0);
    }

    public double dbl(String key, double def) {
        if (!has(key)) return def;
        try {
            return obj.get(key).getAsDouble();
        } catch (Exception e) {
            throw new ToolException("Argument '" + key + "' must be a number");
        }
    }

    public boolean bool(String key, boolean def) {
        if (!has(key)) return def;
        JsonElement e = obj.get(key);
        if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) return Boolean.parseBoolean(e.getAsString());
        return e.getAsBoolean();
    }

    public List<String> strList(String key) {
        List<String> out = new ArrayList<>();
        if (!has(key)) return out;
        JsonElement e = obj.get(key);
        if (e.isJsonArray()) {
            for (JsonElement x : (JsonArray) e) out.add(x.getAsString());
        } else {
            for (String s : e.getAsString().split(",")) if (!s.isBlank()) out.add(s.trim());
        }
        return out;
    }

    /** Parses a resource location, defaulting the namespace to minecraft. Leading '#' is stripped. */
    public ResourceLocation id(String key) {
        String s = str(key, null);
        return s == null ? null : parseId(s);
    }

    public ResourceLocation reqId(String key) {
        return parseId(reqStr(key));
    }

    public static ResourceLocation parseId(String s) {
        s = s.trim();
        if (s.startsWith("#")) s = s.substring(1);
        ResourceLocation rl = ResourceLocation.tryParse(s);
        if (rl == null) throw new ToolException("Invalid resource location: '" + s + "'");
        return rl;
    }
}
