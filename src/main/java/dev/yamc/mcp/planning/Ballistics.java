package dev.yamc.mcp.planning;

import org.jetbrains.annotations.Nullable;

/**
 * Where to aim something that is shot and falls, such as an arrow: each tick it moves by its speed, then loses a part of
 * the speed to the air and gains some downwards. Uses no Minecraft classes.
 */
public final class Ballistics {
    private Ballistics() {}

    /**
     * How a kind of shot flies.
     *
     * @param speed   blocks per tick when it leaves
     * @param gravity blocks per tick that it gains downwards each tick
     * @param drag    the part of its speed that it keeps each tick
     */
    public record Shot(double speed, double gravity, double drag) {
        /** An arrow from a fully drawn bow. */
        public static final Shot BOW = new Shot(3.0, 0.05, 0.99);
        /** An arrow from a crossbow. */
        public static final Shot CROSSBOW = new Shot(3.15, 0.05, 0.99);
    }

    /**
     * @param degreesUp how far above level to aim; negative is below
     * @param ticks     how long the shot flies
     */
    public record Aim(double degreesUp, double ticks) {}

    private static final int MAX_TICKS = 200;
    private static final double STEEPEST = 85;

    /** Where a shot is when it has gone a distance sideways: how high above where it left, and after how many ticks. Null if it never gets there. */
    @Nullable
    private static double[] at(Shot shot, double degreesUp, double distance) {
        double angle = Math.toRadians(degreesUp);
        double x = 0, y = 0, vx = shot.speed * Math.cos(angle), vy = shot.speed * Math.sin(angle);
        for (int t = 1; t <= MAX_TICKS; t++) {
            double nextX = x + vx, nextY = y + vy;
            if (nextX >= distance) {
                double part = vx <= 0 ? 0 : (distance - x) / vx;
                return new double[]{y + vy * part, t - 1 + part};
            }
            x = nextX;
            y = nextY;
            vx *= shot.drag;
            vy = vy * shot.drag - shot.gravity;
            if (vx < 1e-4) return null;
        }
        return null;
    }

    /**
     * Where a shot is after each tick, until it has gone a distance sideways: pairs of how far sideways and how high
     * above where it left, starting with where it leaves and ending at the distance. Empty if it never gets there.
     */
    public static java.util.List<double[]> path(Shot shot, double degreesUp, double distance) {
        java.util.List<double[]> out = new java.util.ArrayList<>();
        double angle = Math.toRadians(degreesUp);
        double x = 0, y = 0, vx = shot.speed * Math.cos(angle), vy = shot.speed * Math.sin(angle);
        out.add(new double[]{0, 0});
        for (int t = 1; t <= MAX_TICKS && vx >= 1e-4; t++) {
            if (x + vx >= distance) {
                double part = (distance - x) / vx;
                out.add(new double[]{distance, y + vy * part});
                return out;
            }
            x += vx;
            y += vy;
            out.add(new double[]{x, y});
            vx *= shot.drag;
            vy = vy * shot.drag - shot.gravity;
        }
        return java.util.List.of();
    }

    /**
     * The flattest aim that hits a point.
     *
     * @param distance how far away it is, sideways; more than 0
     * @param height   how far it is above where the shot leaves
     * @return null if it is out of range
     */
    @Nullable
    public static Aim aim(Shot shot, double distance, double height) {
        double low = Math.toDegrees(Math.atan2(height, distance)), high = low;
        double[] hit = null;
        // Straight at it falls short: go up until it does not.
        while (high < STEEPEST) {
            high = Math.min(STEEPEST, high + 3);
            hit = at(shot, high, distance);
            if (hit != null && hit[0] >= height) break;
            low = high;
            hit = null;
        }
        if (hit == null) return null;
        for (int i = 0; i < 24; i++) {
            double mid = (low + high) / 2;
            double[] at = at(shot, mid, distance);
            if (at != null && at[0] >= height) {
                high = mid;
                hit = at;
            } else {
                low = mid;
            }
        }
        return new Aim(high, hit[1]);
    }
}
