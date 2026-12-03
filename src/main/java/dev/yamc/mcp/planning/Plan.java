package dev.yamc.mcp.planning;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * How to make an item. Uses no Minecraft classes.
 *
 * @param steps         in the order to do them
 * @param missing       what the player has to get
 * @param unknown       needed amounts of ingredients whose items are not known, by the recipe that needs them
 * @param fromInventory how many of the player's own items are needed
 * @param fromStorage   how many stored items are needed
 * @param leftovers     what is made but not used
 * @param treatedAsRaw  items not made because all of their recipes can be reversed
 * @param notMade       items that are missing and have no recipe that can be used
 */
public record Plan<T, R>(Node<T, R> root, List<Step<T, R>> steps, Map<T, Integer> missing, Map<R, Integer> unknown,
                         Map<T, Integer> fromInventory, Map<T, Integer> fromStorage, Map<T, Integer> leftovers, Map<T, Integer> treatedAsRaw, Set<T> notMade) {

    public record Step<T, R>(R recipe, T output, int crafts, int produces) {}

    /**
     * An item that is needed, and where it comes from.
     *
     * @param missing  how many the player has to get
     * @param making   how the rest is made, or null if it is not
     * @param consumed whether it is used up by what needs it
     * @param cutOff   the plan got too large here
     */
    public record Node<T, R>(T item, int needed, ItemLedger.Taken taken, int missing, @Nullable Making<T, R> making, boolean consumed, boolean cutOff) {
        Node<T, R> kept() {
            return new Node<>(item, needed, taken, missing, making, false, cutOff);
        }
    }

    public record Making<T, R>(R recipe, int crafts, List<Node<T, R>> ingredients) {}
}
