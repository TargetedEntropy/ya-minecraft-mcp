package dev.yamc.mcp.building;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The block states of a box, written as in commands (minecraft:oak_log[axis=y]), in x, then z, then y order. A palette
 * keeps it small. Uses no Minecraft classes.
 */
public record Region(String dimension, int x, int y, int z, int sizeX, int sizeY, int sizeZ, List<String> palette, int[] blocks) {
    private static final int FORMAT = 1;

    public Region {
        if (sizeX < 1 || sizeY < 1 || sizeZ < 1 || blocks.length != (long) sizeX * sizeY * sizeZ)
            throw new IllegalArgumentException("wrong number of blocks");
        for (int b : blocks) if (b < 0 || b >= palette.size()) throw new IllegalArgumentException("block not in the palette");
    }

    /** Collects the states of a region, in order. */
    public static final class Builder {
        private final Map<String, Integer> palette = new LinkedHashMap<>();
        private final int[] blocks;
        private int next;

        public Builder(int volume) {
            blocks = new int[volume];
        }

        public void add(String state) {
            blocks[next++] = palette.computeIfAbsent(state, k -> palette.size());
        }

        public Region build(String dimension, int x, int y, int z, int sizeX, int sizeY, int sizeZ) {
            return new Region(dimension, x, y, z, sizeX, sizeY, sizeZ, new ArrayList<>(palette.keySet()), blocks);
        }
    }

    public String state(int index) {
        return palette.get(blocks[index]);
    }

    /** The id in a block state: minecraft:oak_log of minecraft:oak_log[axis=y]. */
    public static String id(String state) {
        int i = state.indexOf('[');
        return i < 0 ? state : state.substring(0, i);
    }

    /** A property's value in a block state, or null if it does not have it. */
    @Nullable
    public static String property(String state, String name) {
        int i = state.indexOf('[');
        if (i < 0) return null;
        for (String p : state.substring(i + 1, state.length() - 1).split(","))
            if (p.startsWith(name + "=")) return p.substring(name.length() + 1);
        return null;
    }

    public static boolean isAir(String state) {
        String id = id(state);
        return id.equals("minecraft:air") || id.equals("minecraft:cave_air") || id.equals("minecraft:void_air");
    }

    public enum Difference { MISSING, WRONG, EXTRA }

    /** How a block differs from the saved one, or null if it does not. All kinds of air are the same. */
    @Nullable
    public static Difference difference(String saved, String now, boolean idsOnly) {
        if (isAir(saved)) return isAir(now) ? null : Difference.EXTRA;
        if (isAir(now)) return Difference.MISSING;
        return (idsOnly ? id(saved).equals(id(now)) : saved.equals(now)) ? null : Difference.WRONG;
    }

    /** How many of its item it takes to place a block: 0 for the half of a door, tall plant or bed that comes with the other. */
    public static int itemsFor(String state) {
        if ("upper".equals(property(state, "half")) || "head".equals(property(state, "part"))) return 0;
        if ("double".equals(property(state, "type"))) return 2; // slabs
        for (String count : new String[]{"candles", "pickles", "eggs", "layers", "flower_amount", "segment_amount"}) {
            String n = property(state, count);
            if (n != null) return Integer.parseInt(n);
        }
        return 1;
    }

    public JsonObject json() {
        JsonObject o = new JsonObject();
        o.addProperty("format", FORMAT);
        o.addProperty("dimension", dimension);
        o.add("min", ints(x, y, z));
        o.add("size", ints(sizeX, sizeY, sizeZ));
        JsonArray p = new JsonArray();
        palette.forEach(p::add);
        o.add("palette", p);
        o.add("blocks", ints(blocks));
        return o;
    }

    /** Throws a RuntimeException if this is not a region. */
    public static Region read(JsonObject o) {
        if (o.get("format").getAsInt() != FORMAT) throw new IllegalArgumentException("unknown format " + o.get("format"));
        JsonArray min = o.getAsJsonArray("min"), size = o.getAsJsonArray("size"), b = o.getAsJsonArray("blocks");
        List<String> palette = new ArrayList<>();
        o.getAsJsonArray("palette").forEach(e -> palette.add(e.getAsString()));
        int[] blocks = new int[b.size()];
        for (int i = 0; i < blocks.length; i++) blocks[i] = b.get(i).getAsInt();
        return new Region(o.get("dimension").getAsString(), min.get(0).getAsInt(), min.get(1).getAsInt(), min.get(2).getAsInt(),
                size.get(0).getAsInt(), size.get(1).getAsInt(), size.get(2).getAsInt(), palette, blocks);
    }

    private static JsonArray ints(int... values) {
        JsonArray a = new JsonArray();
        for (int v : values) a.add(v);
        return a;
    }
}
