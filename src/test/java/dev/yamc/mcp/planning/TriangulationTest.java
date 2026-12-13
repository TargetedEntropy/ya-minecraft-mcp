package dev.yamc.mcp.planning;

import dev.yamc.mcp.planning.Triangulation.Fix;
import dev.yamc.mcp.planning.Triangulation.Ray;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class TriangulationTest {
    private static Ray toward(double x, double z, double targetX, double targetZ) {
        return new Ray(x, z, (targetX - x) / 7, (targetZ - z) / 7);
    }

    @Test
    void findsWhereTwoDirectionsCross() {
        Fix fix = Triangulation.cross(toward(0, 0, 1000, -640), toward(200, 100, 1000, -640));
        assertNotNull(fix);
        assertEquals(1000, fix.x(), 1e-6);
        assertEquals(-640, fix.z(), 1e-6);
        assertEquals(Math.hypot(800, 740), fix.far(), 1e-6);
        assertEquals(10.1, fix.angle(), 0.1);
    }

    @Test
    void findsNothingWhenTheyDoNotCross() {
        assertNull(Triangulation.cross(new Ray(0, 0, 1, 0), new Ray(0, 50, 1, 0)));   // side by side
        assertNull(Triangulation.cross(new Ray(0, 0, 1, 0), new Ray(0, 50, 2, 1)));   // apart
        assertNull(Triangulation.cross(new Ray(0, 0, 1, 0), new Ray(100, 50, 0, 1))); // behind the second
        assertNull(Triangulation.cross(new Ray(0, 0, 0, 0), new Ray(100, 50, 0, 1)));
    }

    @Test
    void givesTheDirectionAsTheGameCountsIt() {
        assertEquals(0, new Ray(0, 0, 0, 1).yaw(), 1e-9);    // south
        assertEquals(90, new Ray(0, 0, -1, 0).yaw(), 1e-9);  // west
        assertEquals(-90, new Ray(0, 0, 1, 0).yaw(), 1e-9);  // east
        assertEquals(180, Math.abs(new Ray(0, 0, 0, -1).yaw()), 1e-9);
    }
}
