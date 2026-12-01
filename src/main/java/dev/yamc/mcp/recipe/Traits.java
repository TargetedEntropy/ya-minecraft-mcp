package dev.yamc.mcp.recipe;

import org.jetbrains.annotations.Nullable;

/**
 * How a recipe makes its result, besides its inputs and outputs. Uses no Minecraft classes.
 *
 * @param keepsDataOf the index of the input whose data (such as enchantments or contents) the result keeps
 * @param repeat      how often the last input can be used in one craft
 */
public record Traits(@Nullable Integer keepsDataOf, @Nullable Repeat repeat) {
    public static final Traits NONE = new Traits(null, null);

    /**
     * The inputs and outputs are those of a craft with the fewest.
     *
     * @param addsToResult whether each one more makes one more
     */
    public record Repeat(int min, int max, boolean addsToResult) {}
}
