package dev.yamc.mcp.tasks;

import dev.yamc.mcp.tasks.AirPocket.Cell;
import dev.yamc.mcp.tasks.PathFinder.Pos;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class AirPocketTest {
    private final Map<Pos, Cell> cells = new HashMap<>();

    /** Rock everywhere but what is set. */
    private List<Pos> way(Pos head, int radius) {
        return AirPocket.way((x, y, z) -> cells.getOrDefault(new Pos(x, y, z), Cell.SOLID), head, radius);
    }

    @Test
    void airStraightAboveIsTheWholeWay() {
        cells.put(new Pos(0, 0, 0), Cell.WATER);
        cells.put(new Pos(0, 1, 0), Cell.AIR);
        assertEquals(List.of(new Pos(0, 0, 0)), way(new Pos(0, 0, 0), 6));
    }

    @Test
    void floodedTunnelLeadsBackToItsAir() {
        // A tunnel along x, full of water from 0 to 4; at x=4 it rises one block into air.
        for (int x = 0; x <= 4; x++) cells.put(new Pos(x, 0, 0), Cell.WATER);
        cells.put(new Pos(4, 1, 0), Cell.AIR);
        List<Pos> way = way(new Pos(0, 0, 0), 6);
        assertEquals(5, way.size());
        assertEquals(new Pos(4, 0, 0), way.get(way.size() - 1));
    }

    @Test
    void airPastTheRadiusOrBehindRockIsNotFound() {
        for (int x = 0; x <= 8; x++) cells.put(new Pos(x, 0, 0), Cell.WATER);
        cells.put(new Pos(8, 1, 0), Cell.AIR);
        cells.put(new Pos(-2, 1, 0), Cell.AIR); // over rock, not over water that joins this
        assertNull(way(new Pos(0, 0, 0), 6));
    }
}
