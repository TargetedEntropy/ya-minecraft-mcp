package dev.yamc.mcp.tasks;

import dev.yamc.mcp.tasks.PathFinder.Pos;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The way through water to the nearest place where a head is out of it, for a player under water with no way straight
 * up: a flooded tunnel or cave, where the air is to the side or behind. No Minecraft classes.
 */
public final class AirPocket {
    public enum Cell { WATER, AIR, SOLID }

    public interface World {
        Cell at(int x, int y, int z);
    }

    private static final int[][] STEPS = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}};

    private AirPocket() {}

    /**
     * The cells to swim through from the head's cell, ending in water with air above it, nearest by the way through the
     * water first; null if there is none within the radius.
     */
    @Nullable
    public static List<Pos> way(World world, Pos head, int radius) {
        Map<Pos, Pos> from = new HashMap<>();
        ArrayDeque<Pos> open = new ArrayDeque<>();
        from.put(head, head);
        open.add(head);
        while (!open.isEmpty()) {
            Pos p = open.poll();
            if (world.at(p.x(), p.y() + 1, p.z()) == Cell.AIR) return back(from, p);
            for (int[] s : STEPS) {
                Pos n = new Pos(p.x() + s[0], p.y() + s[1], p.z() + s[2]);
                if (from.containsKey(n) || Math.abs(n.x() - head.x()) > radius || Math.abs(n.y() - head.y()) > radius
                        || Math.abs(n.z() - head.z()) > radius || world.at(n.x(), n.y(), n.z()) != Cell.WATER) continue;
                from.put(n, p);
                open.add(n);
            }
        }
        return null;
    }

    private static List<Pos> back(Map<Pos, Pos> from, Pos end) {
        List<Pos> way = new ArrayList<>();
        for (Pos p = end; ; p = from.get(p)) {
            way.add(p);
            if (from.get(p).equals(p)) break;
        }
        Collections.reverse(way);
        return way;
    }
}
