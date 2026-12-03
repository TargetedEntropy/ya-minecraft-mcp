package dev.yamc.mcp.util;

/**
 * The way to somewhere on the ground, from the player: the yaw to face (as look_at and move take it) and a compass direction.
 * In Minecraft, yaw 0 faces south (+Z) and 90 faces west (-X).
 */
public record Bearing(double distance, double yaw, String direction) {
    private static final String[] DIRECTIONS = {"south", "south-west", "west", "north-west", "north", "north-east", "east", "south-east"};

    /** @param dx how far east, @param dz how far south */
    public static Bearing of(double dx, double dz) {
        double yaw = Math.toDegrees(Math.atan2(0.0 - dx, dz)); // above -180, up to 180 (not -dx: -0.0 would give -180)
        int sector = Math.floorMod(Math.round(yaw / 45), 8);
        return new Bearing(Math.sqrt(dx * dx + dz * dz), Math.round(yaw * 10) / 10.0, DIRECTIONS[sector]);
    }
}
