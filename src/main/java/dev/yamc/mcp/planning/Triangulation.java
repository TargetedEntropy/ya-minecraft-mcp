package dev.yamc.mcp.planning;

import org.jetbrains.annotations.Nullable;

/** Finds a place from two directions to it, seen from two places, on the map (x and z). Uses no Minecraft classes. */
public final class Triangulation {
    private Triangulation() {}

    /** A place and a direction from it. The direction need not have length 1, but not 0. */
    public record Ray(double x, double z, double dx, double dz) {
        /** The direction in degrees as the game counts them: 0 is south, 90 west, 180 north, -90 east. */
        public double yaw() {
            return Math.toDegrees(Math.atan2(-dx, dz));
        }
    }

    /**
     * @param angle the angle between the two directions, in degrees: the smaller it is, the less sure the place
     * @param far   how far the place is from the second ray's start
     */
    public record Fix(double x, double z, double angle, double far) {}

    /** Where two rays cross. Null if they do not: they run side by side, or apart. */
    @Nullable
    public static Fix cross(Ray a, Ray b) {
        double det = a.dx * -b.dz + b.dx * a.dz;
        double la = Math.hypot(a.dx, a.dz), lb = Math.hypot(b.dx, b.dz);
        if (la == 0 || lb == 0 || Math.abs(det) < 1e-9 * la * lb) return null;
        double rx = b.x - a.x, rz = b.z - a.z;
        double s = (rx * -b.dz + b.dx * rz) / det, t = (a.dx * rz - a.dz * rx) / det;
        if (s <= 0 || t <= 0) return null;
        double cos = (a.dx * b.dx + a.dz * b.dz) / (la * lb);
        return new Fix(a.x + s * a.dx, a.z + s * a.dz, Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cos)))), t * lb);
    }
}
