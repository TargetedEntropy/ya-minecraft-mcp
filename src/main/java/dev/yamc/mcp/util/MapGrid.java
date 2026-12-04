package dev.yamc.mcp.util;

/** Maps are laid on a grid: one of scale s covers 128·2^s blocks, and the cells' edges are at -64 plus multiples of that. Uses no Minecraft classes. */
public final class MapGrid {
    private MapGrid() {}

    /** The center (x or z) of the cell that a block coordinate is in, as the game picks it for a new map. */
    public static int center(int pos, int scale) {
        int size = 128 << scale;
        return Math.floorDiv(pos + 64, size) * size + size / 2 - 64;
    }
}
