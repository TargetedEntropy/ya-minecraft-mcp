package dev.yamc.mcp.gear;

import java.util.Comparator;
import java.util.List;

/** Choosing a tool for a block, and wear, without Minecraft types. */
public final class Gear {
    private Gear() {}

    /**
     * A carried item, as far as breaking one block goes.
     *
     * @param item       whatever the caller uses to tell its items apart; ranking hands it back
     * @param speed      the item's own mining speed on the block: 1 is like a hand
     * @param efficiency its Efficiency level, 0 if none
     */
    public record Candidate<T>(T item, boolean correctForDrops, float speed, int efficiency) {
        /** The speed with Efficiency, which adds level² + 1, but only to an item that is faster than a hand. */
        public float effectiveSpeed() {
            return speed > 1 && efficiency > 0 ? speed + efficiency * efficiency + 1 : speed;
        }

        /** Whether breaking the block with it drops anything. */
        public boolean getsDrops(boolean needsCorrectTool) {
            return correctForDrops || !needsCorrectTool;
        }

        /** Whether it does anything that a hand does not. */
        boolean helps() {
            return correctForDrops || effectiveSpeed() > 1;
        }
    }

    /**
     * The items worth using, best first. If the block only drops with the correct tool, those come first; then the fastest.
     * Items that are no better than a hand are left out.
     */
    public static <T> List<Candidate<T>> rank(List<Candidate<T>> carried, boolean needsCorrectTool) {
        Comparator<Candidate<T>> faster = Comparator.comparingDouble((Candidate<T> c) -> c.effectiveSpeed()).reversed();
        Comparator<Candidate<T>> order = needsCorrectTool ? Comparator.comparing((Candidate<T> c) -> !c.correctForDrops).thenComparing(faster) : faster;
        return carried.stream().filter(Candidate::helps).sorted(order).toList();
    }

    /** How worn an item is. */
    public record Wear(int damage, int maxDamage) {
        public int left() {
            return maxDamage - damage;
        }

        /** Durability left, in percent, rounded down. */
        public int percentLeft() {
            return maxDamage == 0 ? 100 : (int) (100L * left() / maxDamage);
        }

        /** At or below the given percent left, or with at most one use left (the next one breaks it). */
        public boolean low(int percent) {
            return left() <= 1 || 100L * left() <= (long) percent * maxDamage;
        }
    }
}
