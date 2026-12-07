package dev.yamc.mcp.building;

import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.Map;

/** Tallies how the blocks of a region differ from what is there now, block by block. Uses no Minecraft classes. */
public final class Comparison {
    private final boolean idsOnly;
    private final Map<Region.Difference, Integer> counts = new EnumMap<>(Region.Difference.class);
    private int unloaded;

    /** @param idsOnly whether only block ids count, not their properties */
    public Comparison(boolean idsOnly) {
        this.idsOnly = idsOnly;
    }

    /**
     * Counts one block.
     *
     * @param now its state now, or null if it is not loaded
     * @return how it differs, or null if it does not (or is not loaded)
     */
    @Nullable
    public Region.Difference add(String saved, @Nullable String now) {
        if (now == null) {
            unloaded++;
            return null;
        }
        Region.Difference d = Region.difference(saved, now, idsOnly);
        if (d != null) counts.merge(d, 1, Integer::sum);
        return d;
    }

    public int count(Region.Difference d) {
        return counts.getOrDefault(d, 0);
    }

    public int unloaded() {
        return unloaded;
    }

    /** Whether every block is loaded and as saved. */
    public boolean same() {
        return unloaded == 0 && counts.isEmpty();
    }
}
