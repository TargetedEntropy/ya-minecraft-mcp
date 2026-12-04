package dev.yamc.mcp.planning;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** What to move to keep amounts of items in the inventory. Uses no Minecraft classes. */
public final class Restock {
    private Restock() {}

    /** Keep this many of something in the inventory. */
    public record Want<K>(K key, int count) {}

    /** Move an amount of something to the container, or from it. */
    public record Move<K>(K key, int amount, boolean toContainer) {}

    /**
     * Takes what is short from the container, as far as it has some, and with putAway puts extras into it. Extras go first,
     * so that they make room in the inventory.
     */
    public static <K> List<Move<K>> moves(List<Want<K>> wants, Map<K, Integer> carried, Map<K, Integer> inContainer, boolean putAway) {
        List<Move<K>> extras = new ArrayList<>(), shortages = new ArrayList<>();
        for (Want<K> w : wants) {
            int have = carried.getOrDefault(w.key, 0);
            if (have < w.count) {
                int n = Math.min(w.count - have, inContainer.getOrDefault(w.key, 0));
                if (n > 0) shortages.add(new Move<>(w.key, n, false));
            } else if (have > w.count && putAway) {
                extras.add(new Move<>(w.key, have - w.count, true));
            }
        }
        extras.addAll(shortages);
        return extras;
    }
}
