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
    void aGoalAtAnyHeightIsReachedBelowIt() {
        // The goal is 20 above the ground: by height too there is no way, by x and z only it is where the ground is.
        PathFinder.World w = (x, y, z) -> z != 0 || x < 0 || x > 50 ? Cell.BLOCKED : y < 0 ? Cell.FLOOR : Cell.OPEN;
        assertNull(new PathFinder(w).find(new Pos(0, 0, 0), new Pos(5, 20, 0), 0, 200).path());
        List<Pos> path = new PathFinder(w).find(new Pos(0, 0, 0), new Pos(5, 20, 0), 0, 200, true).path();
        assertEquals(new Pos(5, 0, 0), path.get(path.size() - 1));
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

    /** Like {@link #walk}, with digging or placing allowed wherever the world says so. */
    private PathFinder.Result walk(int toX, int toY, boolean dig, boolean place) {
        PathFinder.World w = new PathFinder.World() {
            @Override
            public Cell at(int x, int y, int z) {
                return cells.getOrDefault(new Pos(x, y, z), z != 0 || x < 0 || x > 50 ? Cell.BLOCKED : y < 0 ? Cell.FLOOR : Cell.OPEN);
            }

            @Override
            public boolean canDig(int x, int y, int z) {
                return at(x, y, z) == Cell.FLOOR;
            }

            @Override
            public boolean canPlace(int x, int y, int z) {
                return at(x, y, z) == Cell.OPEN || at(x, y, z) == Cell.WATER;
            }
        };
        return new PathFinder(w, dig, place).find(new Pos(0, 0, 0), new Pos(toX, toY, 0), 0, 2000);
    }

    @Test
    void jumpsAcrossAGapOfOneBlockIfAFallEndsWell() {
        for (int y = -1; y >= -5; y--) set(2, y, Cell.OPEN); // five deep: too far to drop into, not to fall
        assertEquals(List.of(new Pos(0, 0, 0), new Pos(1, 0, 0), new Pos(3, 0, 0)), walk(3, 0, 100).path());
        set(1, 2, Cell.FLOOR); // no room to jump
        assertNull(walk(3, 0, 100).path());
        set(1, 2, Cell.OPEN);
        set(2, -6, Cell.OPEN); // too deep to fall
        set(2, -7, Cell.OPEN);
        assertNull(walk(3, 0, 100).path());
        set(2, -6, Cell.FLOOR);
        set(3, -1, Cell.OPEN); // two wide
        set(3, -2, Cell.OPEN);
        set(3, -3, Cell.OPEN);
        set(3, -4, Cell.OPEN);
        set(3, -5, Cell.OPEN);
        assertNull(walk(4, 0, 100).path());
    }

    @Test
    void climbsLaddersUpAndDown() {
        for (int x = 3; x <= 4; x++) for (int y = 0; y <= 2; y++) set(x, y, Cell.FLOOR); // a wall, three high, with a ladder on it
        assertNull(walk(4, 3, 200).path());
        set(2, 0, Cell.CLIMB);
        set(2, 1, Cell.CLIMB);
        set(2, 2, Cell.CLIMB);
        assertEquals(List.of(new Pos(0, 0, 0), new Pos(1, 0, 0), new Pos(2, 0, 0), new Pos(2, 1, 0), new Pos(2, 2, 0), new Pos(3, 3, 0), new Pos(4, 3, 0)),
                walk(4, 3, 200).path());
        // And down the other side: too far to drop, but there is a ladder.
        for (int x = 4; x <= 50; x++) for (int y = 0; y <= 2; y++) set(x, y, Cell.FLOOR);
        for (int x = 6; x <= 50; x++) for (int y = -3; y <= 2; y++) set(x, y, Cell.OPEN);
        assertNull(walk(7, -3, 500).path());
        for (int y = -3; y <= 2; y++) set(6, y, Cell.CLIMB);
        List<Pos> down = walk(7, -3, 500).path();
        assertNotNull(down);
        assertTrue(down.contains(new Pos(6, 2, 0)), down.toString());
    }

    @Test
    void swimsAtTheSurfaceOnly() {
        for (int x = 2; x <= 4; x++) {
            set(x, -1, Cell.WATER);
            set(x, -2, Cell.WATER);
        }
        List<Pos> across = walk(6, 0, 500).path();
        assertEquals(List.of(new Pos(0, 0, 0), new Pos(1, 0, 0), new Pos(2, -1, 0), new Pos(3, -1, 0), new Pos(4, -1, 0), new Pos(5, 0, 0), new Pos(6, 0, 0)), across);
        set(3, 0, Cell.FLOOR); // a roof low over the water: the head would have to go under
        set(3, 1, Cell.FLOOR);
        assertNull(walk(6, 0, 500).path());
    }

    @Test
    void digsOnlyIfAllowedAndPossible() {
        for (int x = 3; x <= 5; x++) for (int y = 0; y <= 6; y++) set(x, y, Cell.FLOOR);
        assertNull(walk(7, 0, false, false).path());
        assertEquals(List.of(new Pos(0, 0, 0), new Pos(1, 0, 0), new Pos(2, 0, 0), new Pos(3, 0, 0), new Pos(4, 0, 0), new Pos(5, 0, 0), new Pos(6, 0, 0), new Pos(7, 0, 0)),
                walk(7, 0, true, false).path());
        for (int y = -60; y <= 60; y++) set(4, y, Cell.BLOCKED); // such as bedrock: no way over or under
        assertNull(walk(7, 0, true, false).path());
    }

    @Test
    void digsStairsDownAndUp() {
        List<Pos> down = walk(3, -3, true, false).path();
        assertEquals(List.of(new Pos(0, 0, 0), new Pos(1, -1, 0), new Pos(2, -2, 0), new Pos(3, -3, 0)), down);
        for (int x = 2; x <= 50; x++) for (int y = 0; y <= 8; y++) set(x, y, Cell.FLOOR);
        List<Pos> up = walk(4, 3, true, false).path();
        assertEquals(List.of(new Pos(0, 0, 0), new Pos(1, 0, 0), new Pos(2, 1, 0), new Pos(3, 2, 0), new Pos(4, 3, 0)), up);
    }

    @Test
    void bridgesAndPillarsOnlyIfAllowed() {
        for (int x = 2; x <= 4; x++) for (int y = -1; y >= -12; y--) set(x, y, Cell.OPEN); // a chasm three wide
        assertNull(walk(6, 0, false, false).path());
        assertEquals(List.of(new Pos(0, 0, 0), new Pos(1, 0, 0), new Pos(2, 0, 0), new Pos(3, 0, 0), new Pos(4, 0, 0), new Pos(5, 0, 0), new Pos(6, 0, 0)),
                walk(6, 0, false, true).path());
        cells.clear();
        for (int y = 0; y <= 3; y++) set(2, y, Cell.FLOOR); // a wall four high
        assertNull(walk(3, 4, false, false).path());
        List<Pos> over = walk(3, 4, false, true).path();
        assertEquals(List.of(new Pos(0, 0, 0), new Pos(1, 0, 0), new Pos(1, 3, 0), new Pos(2, 4, 0), new Pos(3, 4, 0)), over);
    }

    @Test
    void givesTheWayToTheNearestPlaceWhenThereIsNone() {
        set(6, 0, Cell.BLOCKED);
        PathFinder.Result r = walk(9, 0, 1000);
        assertNull(r.path());
        assertEquals(new Pos(5, 0, 0), r.nearer().get(r.nearer().size() - 1));
        cells.clear();
        set(1, 0, Cell.BLOCKED);
        assertNull(walk(9, 0, 1000).nearer());
    }

    @Test
    void mayEndInAPortalWithoutAFloor() {
        set(2, -1, Cell.PORTAL); // like an end portal: lower than the floor around it
        set(2, -2, Cell.OPEN);
        assertEquals(List.of(new Pos(0, 0, 0), new Pos(1, 0, 0), new Pos(2, -1, 0)), walk(2, -1, 100).path());
    }

    @Test
    void goesAroundPlacesThatAreRiskyIfItIsNotFar() {
        PathFinder.World w = new PathFinder.World() {
            @Override
            public Cell at(int x, int y, int z) {
                return Math.abs(z) > 1 || x < 0 || x > 9 ? Cell.BLOCKED : y < 0 ? Cell.FLOOR : Cell.OPEN;
            }

            @Override
            public double risk(int x, int y, int z) {
                return x == 4 && z == 0 ? 8 : 0; // such as beside a berry bush
            }
        };
        List<Pos> path = new PathFinder(w).find(new Pos(0, 0, 0), new Pos(8, 0, 0), 0, 1000).path();
        assertFalse(path.contains(new Pos(4, 0, 0)), path.toString());
        // The goal itself may be risky: it is still gone to.
        assertNotNull(new PathFinder(w).find(new Pos(0, 0, 0), new Pos(4, 0, 0), 0, 1000).path());
    }
}
