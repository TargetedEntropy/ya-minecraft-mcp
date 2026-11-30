package dev.yamc.mcp.tasks;

import dev.yamc.mcp.tasks.PathFinder.Cell;
import dev.yamc.mcp.tasks.PathFinder.Pos;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathFinderTest {
    private final Map<Pos, Cell> cells = new HashMap<>();

    /** Open above y=0, in a corridor along x (z=0) unless a cell says otherwise. */
    private PathFinder.Result walk(int toX, int toY, int maxSteps) {
        PathFinder.World w = (x, y, z) -> cells.getOrDefault(new Pos(x, y, z),
                z != 0 || x < 0 || x > 50 ? Cell.BLOCKED : y < 0 ? Cell.FLOOR : Cell.OPEN);
        return new PathFinder(w).find(new Pos(0, 0, 0), new Pos(toX, toY, 0), 0, maxSteps);
    }

    private void set(int x, int y, Cell c) {
        cells.put(new Pos(x, y, 0), c);
    }

    @Test
    void walksAndOpensDoors() {
        set(2, 0, Cell.DOOR);
        set(2, 1, Cell.DOOR);
        assertEquals(List.of(new Pos(0, 0, 0), new Pos(1, 0, 0), new Pos(2, 0, 0), new Pos(3, 0, 0)), walk(3, 0, 100).path());
        set(2, 1, Cell.BLOCKED);
        assertNull(walk(3, 0, 100).path());
    }

    @Test
    void jumpsOneBlockWithRoomAbove() {
        set(1, 0, Cell.FLOOR);
        assertNotNull(walk(1, 1, 100).path());
        set(0, 2, Cell.FLOOR); // hits its head
        assertNull(walk(1, 1, 100).path());
        set(0, 2, Cell.OPEN);
        set(1, 1, Cell.FLOOR); // two high
        assertNull(walk(1, 2, 100).path());
    }

    @Test
    void dropsOnlyAsFarAsIsSafe() {
        for (int x = 1; x <= 50; x++) for (int y = -1; y >= -PathFinder.MAX_DROP; y--) set(x, y, Cell.OPEN);
        assertEquals(new Pos(1, -PathFinder.MAX_DROP, 0), walk(1, -PathFinder.MAX_DROP, 100).path().get(1));
        for (int x = 1; x <= 50; x++) set(x, -PathFinder.MAX_DROP - 1, Cell.OPEN);
        assertNull(walk(1, -PathFinder.MAX_DROP - 1, 100).path());
    }

    @Test
    void neverEntersOrStandsOnWhatIsBlocked() {
        set(2, -1, Cell.BLOCKED); // such as magma
        assertNull(walk(3, 0, 100).path());
        set(2, -1, Cell.FLOOR);
        set(2, 0, Cell.BLOCKED); // such as fire
        assertNull(walk(3, 0, 100).path());
        // Falling past something dangerous is no better.
        set(2, 0, Cell.OPEN);
        set(2, -1, Cell.BLOCKED);
        set(2, -2, Cell.FLOOR);
        assertNull(walk(3, 0, 100).path());
    }

    @Test
    void saysWhetherItGaveUp() {
        assertTrue(walk(40, 0, 10).cutOff());
        set(5, 0, Cell.BLOCKED);
        assertFalse(walk(40, 0, 1000).cutOff());
    }

    @Test
    void everyStepOfAPathCanBeStoodOn() {
        set(2, 0, Cell.FLOOR); // up and down again
        set(4, 0, Cell.DOOR);
        set(4, 1, Cell.DOOR);
        PathFinder.World w = (x, y, z) -> cells.getOrDefault(new Pos(x, y, z), z != 0 ? Cell.BLOCKED : y < 0 ? Cell.FLOOR : Cell.OPEN);
        PathFinder finder = new PathFinder(w);
        for (Pos p : finder.find(new Pos(0, 0, 0), new Pos(5, 0, 0), 0, 1000).path()) assertTrue(finder.canStand(p), p.toString());
        assertFalse(finder.canStand(new Pos(1, 1, 0)));
    }
}
