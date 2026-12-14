package dev.yamc.mcp.planning;

import dev.yamc.mcp.planning.Ballistics.Aim;
import dev.yamc.mcp.planning.Ballistics.Shot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BallisticsTest {
    /** Flies a shot as the game does, and returns how high it is when it has gone the distance. */
    private static double heightAt(Shot shot, double degreesUp, double distance) {
        double a = Math.toRadians(degreesUp), x = 0, y = 0, vx = shot.speed() * Math.cos(a), vy = shot.speed() * Math.sin(a);
        while (x + vx < distance) {
            x += vx;
            y += vy;
            vx *= shot.drag();
            vy = vy * shot.drag() - shot.gravity();
        }
        return y + vy * (distance - x) / vx;
    }

    @Test
    void aimsALittleUpForWhatIsLevel() {
        Aim near = Ballistics.aim(Shot.BOW, 10, 0), far = Ballistics.aim(Shot.BOW, 40, 0);
        assertNotNull(near);
        assertNotNull(far);
        assertTrue(near.degreesUp() > 0 && near.degreesUp() < 2, near.toString());
        assertTrue(far.degreesUp() > near.degreesUp() && far.degreesUp() < 8, far.toString());
        assertTrue(near.ticks() > 3 && near.ticks() < 4 && far.ticks() > 13 && far.ticks() < 17, near + " " + far);
    }

    @Test
    void theAimHits() {
        for (double[] target : new double[][]{{5, 0}, {20, 6}, {30, -12}, {48, 20}, {60, 3}, {12, 30}}) {
            Aim aim = Ballistics.aim(Shot.BOW, target[0], target[1]);
            assertNotNull(aim, target[0] + " " + target[1]);
            assertEquals(target[1], heightAt(Shot.BOW, aim.degreesUp(), target[0]), 0.05, target[0] + " " + target[1]);
        }
    }

    @Test
    void thePathEndsWhereTheAimHitsAndComesInFlatterThanItLeft() {
        Aim aim = Ballistics.aim(Shot.BOW, 60, 40);
        java.util.List<double[]> path = Ballistics.path(Shot.BOW, aim.degreesUp(), 60);
        double[] end = path.get(path.size() - 1), before = path.get(path.size() - 2);
        assertEquals(0, path.get(0)[0] + path.get(0)[1], 1e-9);
        assertEquals(60, end[0], 1e-9);
        assertEquals(40, end[1], 0.05);
        assertEquals(aim.ticks(), path.size() - 1, 1);
        double arriving = Math.toDegrees(Math.atan2(end[1] - before[1], end[0] - before[0]));
        assertTrue(arriving < Math.toDegrees(Math.atan2(40, 60)) - 5, "arrives at " + arriving);
        assertTrue(Ballistics.path(Shot.BOW, 0, 400).isEmpty());
    }

    @Test
    void aimsBelowLevelAtWhatIsBelow() {
        assertTrue(Ballistics.aim(Shot.BOW, 10, -10).degreesUp() < -40);
    }

    @Test
    void saysWhenItIsOutOfRange() {
        assertNull(Ballistics.aim(Shot.BOW, 400, 0));
        assertNull(Ballistics.aim(Shot.BOW, 5, 120));
        assertNotNull(Ballistics.aim(Shot.CROSSBOW, 100, 0));
    }
}
