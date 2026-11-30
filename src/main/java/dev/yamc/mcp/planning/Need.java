package dev.yamc.mcp.planning;

import java.util.List;

/**
 * An ingredient of a recipe. Uses no Minecraft classes.
 *
 * @param key     equal for ingredients that are the same
 * @param options the items that can be used; empty when that is not known
 * @param amount  how many one craft takes
 * @param kept    it only has to be there, and is not used up
 */
public record Need<T>(Object key, List<T> options, long amount, boolean kept) {

    /** How many a number of crafts takes: a kept one is needed once. */
    public int amountFor(int crafts) {
        return Amounts.clamp(kept ? amount : amount * crafts);
    }
}
