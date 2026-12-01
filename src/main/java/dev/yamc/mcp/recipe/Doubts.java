package dev.yamc.mcp.recipe;

import java.util.ArrayList;
import java.util.List;

/**
 * Why a recipe may not be just what is shown, by what it means. Does not repeat what is true of all the recipes of an
 * {@link Origin}. Uses no Minecraft classes.
 *
 * @param missing   what is known to be left out, or to depend on the items used: not to be planned with
 * @param unchecked why there may be more to it than could be seen: can be planned with, with a warning
 * @param rules     rules besides the items, which are all known: can be planned with, with a warning
 */
public record Doubts(List<String> missing, List<String> unchecked, List<String> rules) {
    public Doubts {
        missing = missing.stream().distinct().toList();
        unchecked = unchecked.stream().distinct().toList();
        rules = rules.stream().distinct().toList();
    }

    /** Of something that reports everything it leaves out. */
    static Doubts ofMissing(List<String> missing) {
        return new Doubts(missing, List.of(), List.of());
    }

    public boolean canBePlannedWith() {
        return missing.isEmpty();
    }

    /** Whether everything it takes and makes is shown. */
    public boolean itemsKnown() {
        return missing.isEmpty() && unchecked.isEmpty();
    }

    /** Whether the items are all that decides if it can be used. */
    public boolean none() {
        return itemsKnown() && rules.isEmpty();
    }

    /** Why it may take or make more than is shown. */
    public List<String> possiblyIncomplete() {
        List<String> out = new ArrayList<>(missing);
        out.addAll(unchecked);
        return List.copyOf(out);
    }
}
