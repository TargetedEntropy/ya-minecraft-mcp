package dev.yamc.mcp.util;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Counts crops by kind and growth stage, and where the ready ones are. Uses no Minecraft classes.
 *
 * @param <P> a position
 */
public final class CropTally<P> {
    /** A ready crop. */
    public record Spot<P>(P pos, String crop, double distance) {}

    /** One kind of crop. */
    public static final class Crop<P> {
        private final SortedMap<Integer, Integer> byStage = new TreeMap<>();
        private int max, total, ready;
        private @Nullable Spot<P> nearestReady;

        public SortedMap<Integer, Integer> byStage() {
            return byStage;
        }

        public int max() {
            return max;
        }

        public int total() {
            return total;
        }

        public int ready() {
            return ready;
        }

        public @Nullable Spot<P> nearestReady() {
            return nearestReady;
        }
    }

    private final SortedMap<String, Crop<P>> crops = new TreeMap<>();
    private final List<Spot<P>> ready = new ArrayList<>();

    /** @param ready worth harvesting now */
    public void add(String crop, int stage, int max, boolean ready, P pos, double distance) {
        Crop<P> c = crops.computeIfAbsent(crop, k -> new Crop<>());
        c.max = max;
        c.total++;
        c.byStage.merge(stage, 1, Integer::sum);
        if (!ready) return;
        c.ready++;
        Spot<P> spot = new Spot<>(pos, crop, distance);
        this.ready.add(spot);
        if (c.nearestReady == null || distance < c.nearestReady.distance()) c.nearestReady = spot;
    }

    /** By id. */
    public Map<String, Crop<P>> crops() {
        return crops;
    }

    public List<Spot<P>> readyNearestFirst() {
        List<Spot<P>> out = new ArrayList<>(ready);
        out.sort(Comparator.comparingDouble(Spot::distance));
        return out;
    }
}
