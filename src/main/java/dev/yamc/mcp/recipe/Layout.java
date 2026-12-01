package dev.yamc.mcp.recipe;

import java.util.List;
import java.util.Optional;

/**
 * Where the inputs of a shaped recipe go.
 *
 * @param slots the width x height grid, row by row, with nothing in empty cells
 * @param width 0 when there is no layout
 */
public record Layout(List<Optional<Ing>> slots, int width, int height) {
    static final Layout NONE = new Layout(List.of(), 0, 0);
}
