package dev.yamc.mcp.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MapGridTest {
    @Test
    void centersAreThoseTheGamePicks() {
        assertEquals(0, MapGrid.center(8, 0));
        assertEquals(0, MapGrid.center(-64, 0));
        assertEquals(0, MapGrid.center(63, 0));
        assertEquals(128, MapGrid.center(64, 0));
        assertEquals(128, MapGrid.center(72, 0));
        assertEquals(-128, MapGrid.center(-65, 0));
        assertEquals(64, MapGrid.center(8, 1)); // 256 blocks: from -64 to 191
        assertEquals(960, MapGrid.center(1000, 4)); // 2048 blocks: from -64 to 1983
    }
}
