package dev.yamc.mcp.tasks;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Finds a way to walk: level, one block up by jumping, or at most {@link #MAX_DROP} down, never diagonally. Uses no
 * Minecraft classes.
 */
public final class PathFinder {
    public static final int MAX_DROP = 3;

    public enum Cell {
        /** Can be walked through. */
        OPEN,
        /** Can be walked through once opened by hand. */
        DOOR,
        /** In the way, and can be stood on. */
        FLOOR,
        /** In the way, and cannot be stood on: dangerous, not loaded, or a shape that is hard to walk on. */
        BLOCKED;

        boolean passable() {
            return this == OPEN || this == DOOR;
        }
    }

    @FunctionalInterface
    public interface World {
        Cell at(int x, int y, int z);
    }

    /** Where the player's feet are. */
    public record Pos(int x, int y, int z) {
        double distance(Pos o) {
            int dx = x - o.x, dy = y - o.y, dz = z - o.z;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    /** @param path from the start to the end, or null if there is no way or the search was cut off */
    public record Result(@Nullable List<Pos> path, boolean cutOff) {}

    private record Step(Pos pos, double cost, double estimate) {}

    private final World world;

    public PathFinder(World world) {
        this.world = world;
    }

    /** Finds a path to within {@code range} blocks of the goal, looking at no more than {@code maxSteps} places. */
    public Result find(Pos start, Pos goal, double range, int maxSteps) {
        PriorityQueue<Step> open = new PriorityQueue<>(Comparator.comparingDouble(Step::estimate));
        Map<Pos, Double> cost = new HashMap<>();
        Map<Pos, Pos> from = new HashMap<>();
        open.add(new Step(start, 0, start.distance(goal)));
        cost.put(start, 0.0);
        int steps = 0;
        while (!open.isEmpty()) {
            Step s = open.poll();
            if (s.cost > cost.get(s.pos)) continue; // a cheaper way here was found since
            if (s.pos.distance(goal) <= range) return new Result(path(from, s.pos), false);
            if (++steps > maxSteps) return new Result(null, true);
            for (Pos next : neighbors(s.pos)) {
                double c = s.cost + 1 + 0.5 * Math.abs(next.y - s.pos.y);
                if (c >= cost.getOrDefault(next, Double.MAX_VALUE)) continue;
                cost.put(next, c);
                from.put(next, s.pos);
                open.add(new Step(next, c, c + next.distance(goal)));
            }
        }
        return new Result(null, false);
    }

    private static List<Pos> path(Map<Pos, Pos> from, Pos end) {
        ArrayDeque<Pos> path = new ArrayDeque<>();
        for (Pos p = end; p != null; p = from.get(p)) path.addFirst(p);
        return new ArrayList<>(path);
    }

    private List<Pos> neighbors(Pos p) {
        List<Pos> out = new ArrayList<>(4);
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            int x = p.x + d[0], z = p.z + d[1];
            if (fits(x, p.y, z)) {
                // Walk over, and fall if there is no floor.
                for (int drop = 0; drop <= MAX_DROP; drop++) {
                    if (drop > 0 && world.at(x, p.y - drop, z) != Cell.OPEN) break;
                    if (world.at(x, p.y - drop - 1, z) != Cell.FLOOR) continue;
                    out.add(new Pos(x, p.y - drop, z));
                    break;
                }
            } else if (canStand(new Pos(x, p.y + 1, z)) && world.at(p.x, p.y + 2, p.z) == Cell.OPEN) {
                out.add(new Pos(x, p.y + 1, z));
            }
        }
        return out;
    }

    /** Whether the player can stand with its feet here: there is room for it, and a floor. */
    public boolean canStand(Pos p) {
        return fits(p.x, p.y, p.z) && world.at(p.x, p.y - 1, p.z) == Cell.FLOOR;
    }

    /** Whether there is room for the player's feet and head. */
    private boolean fits(int x, int y, int z) {
        return world.at(x, y, z).passable() && world.at(x, y + 1, z).passable();
    }
}
