package dev.yamc.mcp.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BearingTest {
    @Test
    void yawAndDirectionFollowMinecraft() {
        assertEquals(new Bearing(10, 0, "south"), Bearing.of(0, 10));
        assertEquals(new Bearing(10, 90, "west"), Bearing.of(-10, 0));
        assertEquals(new Bearing(10, 180, "north"), Bearing.of(0, -10));
        assertEquals(new Bearing(10, -90, "east"), Bearing.of(10, 0));
    }

    @Test
    void diagonalsAndRoundingToTheNearestOfEight() {
        assertEquals("north-east", Bearing.of(5, -5).direction());
        assertEquals(-135, Bearing.of(5, -5).yaw());
        assertEquals("south", Bearing.of(1, 10).direction()); // 5.7 degrees off south
        assertEquals("south-east", Bearing.of(10, 10).direction());
    }
}
