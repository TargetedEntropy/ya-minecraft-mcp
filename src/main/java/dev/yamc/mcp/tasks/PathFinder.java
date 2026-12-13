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
 * Finds a way on foot: level, one block up by jumping, at most {@link #MAX_DROP} down, across a gap of one block, up
 * and down ladders and vines, and through water at the surface; never diagonally. If allowed, also through blocks that
 * can be dug, and over gaps and up walls by placing blocks. Uses no Minecraft classes.
 */
public final class PathFinder {
    public static final int MAX_DROP = 3;
    /** How high a pillar of placed blocks may be in one go. */
    public static final int MAX_PILLAR = 8;
    /** How far the player may fall if a jump across a gap fails. */
    private static final int MAX_MISSED_JUMP = 6;
    private static final double WATER_COST = 2.5, CLIMB_COST = 1.5, GAP_COST = 2.5, DIG_COST = 4, PLACE_COST = 5;

    public enum Cell {
        /** Can be walked through. */
        OPEN,
        /** Can be walked through once opened by hand. */
        DOOR,
        /** A ladder or vine: can be walked through, and held on to. */
        CLIMB,
        /** Water: the feet can be in it, swimming, but not the head. */
        WATER,
        /** A portal that the way may end in: can be walked into, and needs no floor. */
        PORTAL,
        /** In the way, and can be stood on. */
        FLOOR,
        /** In the way, and cannot be stood on: dangerous, not loaded, or a shape that is hard to walk on. */
        BLOCKED;

        /** Whether the whole player fits through. */
        public boolean passable() {
            return this == OPEN || this == DOOR || this == CLIMB || this == PORTAL;
        }

        /** Whether the player stays here without a floor below. */
        public boolean holds() {
            return this == CLIMB || this == WATER || this == PORTAL;
        }
    }

    @FunctionalInterface
    public interface World {
        Cell at(int x, int y, int z);

        /** Whether the block here may be dug away to get through. */
        default boolean canDig(int x, int y, int z) {
            return false;
        }

        /**
         * How much worse it is to stand here than elsewhere, as a number of steps: beside something that hurts when
         * touched, which a player a little off the middle of the block reaches into.
         */
        default double risk(int x, int y, int z) {
            return 0;
        }

        /** Whether a block may be placed here to stand on. */
        default boolean canPlace(int x, int y, int z) {
            return false;
        }
    }

    /** Where the player's feet are. */
    public record Pos(int x, int y, int z) {
        double distance(Pos o) {
            int dx = x - o.x, dy = y - o.y, dz = z - o.z;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }

        public Pos up(int n) {
            return new Pos(x, y + n, z);
        }

        Pos toward(int[] d, int n) {
            return new Pos(x + d[0] * n, y, z + d[1] * n);
        }
    }

    /**
     * @param path   from the start to the end, or null if there is no way or the search was cut off
     * @param nearer the way to the place nearest the goal that can be reached, if there is no path and that is nearer
     *               than the start; else null
     */
    public record Result(@Nullable List<Pos> path, boolean cutOff, @Nullable List<Pos> nearer) {}

    private record Step(Pos pos, double cost, double estimate) {}

    private record Move(Pos to, double cost) {}

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private final World world;
    private final boolean dig, place;
    /** Whether the goal's height does not count. */
    private final boolean flat;

    public PathFinder(World world) {
        this(world, false, false);
    }

    /**
     * @param dig   whether the way may go through blocks that can be dug
     * @param place whether it may go where blocks have to be placed: over gaps, and straight up
     */
    public PathFinder(World world, boolean dig, boolean place) {
        this(world, dig, place, false);
    }

    private PathFinder(World world, boolean dig, boolean place, boolean flat) {
        this.world = world;
        this.dig = dig;
        this.place = place;
        this.flat = flat;
    }

    private double far(Pos p, Pos goal) {
        return flat ? Math.hypot(p.x - goal.x, p.z - goal.z) : p.distance(goal);
    }

    /** Finds a path to within {@code range} blocks of the goal, looking at no more than {@code maxSteps} places. */
    public Result find(Pos start, Pos goal, double range, int maxSteps) {
        return find(start, goal, range, maxSteps, false);
    }

    /** @param anyHeight whether only x and z of the goal count: any place above or below it is as good */
    public Result find(Pos start, Pos goal, double range, int maxSteps, boolean anyHeight) {
        if (anyHeight) return new PathFinder(world, dig, place, true).find(start, goal, range, maxSteps);
        PriorityQueue<Step> open = new PriorityQueue<>(Comparator.comparingDouble(Step::estimate));
        Map<Pos, Double> cost = new HashMap<>();
        Map<Pos, Pos> from = new HashMap<>();
        open.add(new Step(start, 0, far(start, goal)));
        cost.put(start, 0.0);
        Pos nearest = start;
        int steps = 0;
        boolean cutOff = false;
        while (!open.isEmpty()) {
            Step s = open.poll();
            if (s.cost > cost.get(s.pos)) continue; // a cheaper way here was found since
            if (far(s.pos, goal) <= range) return new Result(path(from, s.pos), false, null);
            if (far(s.pos, goal) < far(nearest, goal)) nearest = s.pos;
            if (++steps > maxSteps) {
                cutOff = true;
                break;
            }
            for (Move next : moves(s.pos)) {
                double c = s.cost + next.cost + world.risk(next.to.x, next.to.y, next.to.z);
                if (c >= cost.getOrDefault(next.to, Double.MAX_VALUE)) continue;
                cost.put(next.to, c);
                from.put(next.to, s.pos);
                open.add(new Step(next.to, c, c + far(next.to, goal)));
            }
        }
        return new Result(null, cutOff, nearest.equals(start) ? null : path(from, nearest));
    }

    private static List<Pos> path(Map<Pos, Pos> from, Pos end) {
        ArrayDeque<Pos> path = new ArrayDeque<>();
        for (Pos p = end; p != null; p = from.get(p)) path.addFirst(p);
        return new ArrayList<>(path);
    }

    private Cell at(Pos p) {
        return world.at(p.x, p.y, p.z);
    }

    private List<Move> moves(Pos p) {
        List<Move> out = new ArrayList<>(6);
        Cell here = at(p);
        boolean onFloor = at(p.up(-1)) == Cell.FLOOR;
        // Where blocks were placed to get here, there is no floor in the world yet, nor anything else to hold on to.
        boolean onPlaced = !onFloor && !here.holds();
        boolean roomToJump = at(p.up(2)).passable();
        for (int[] d : SIDES) {
            Pos n = p.toward(d, 1);
            if (fits(n)) {
                Pos landing = landing(n);
                if (landing != null) {
                    out.add(new Move(landing, (at(landing) == Cell.WATER ? WATER_COST : 1) + 0.5 * (p.y - landing.y)));
                    if (landing.y == p.y) {
                        if (dig) digs(p, n, out); // a step down from open ground
                        continue;
                    }
                }
                // Nothing to stand on ahead: jump across, or build a floor.
                Pos across = p.toward(d, 2);
                if (onFloor && roomToJump && at(n.up(2)).passable() && softBelow(n) && canStand(across)) out.add(new Move(across, GAP_COST));
                if (place && (onFloor || onPlaced) && world.canPlace(n.x, n.y - 1, n.z)) out.add(new Move(n, 1 + PLACE_COST));
            } else {
                Pos up = n.up(1);
                if (roomToJump && canStand(up)) out.add(new Move(up, 1.5));
                if (dig) digs(p, n, out);
            }
        }
        if (here == Cell.CLIMB && at(p.up(1)) == Cell.CLIMB && fits(p.up(1))) out.add(new Move(p.up(1), CLIMB_COST));
        if (at(p.up(-1)) == Cell.CLIMB && fits(p.up(-1))) out.add(new Move(p.up(-1), 1));
        if (place && (onFloor || onPlaced) && here == Cell.OPEN) {
            // Straight up, on a pillar of placed blocks.
            // Not up into vines: the player would hold on to them instead of coming down on the block.
            for (int n = 1; n <= MAX_PILLAR && at(p.up(n + 1)) == Cell.OPEN && at(p.up(n)) == Cell.OPEN; n++)
                out.add(new Move(p.up(n), n * (1 + PLACE_COST)));
        }
        return out;
    }

    /** Where the player comes to rest after stepping into a column: there, or at most {@link #MAX_DROP} below. Null if nowhere. */
    @Nullable
    private Pos landing(Pos n) {
        for (int drop = 0; drop <= MAX_DROP; drop++) {
            Pos q = n.up(-drop);
            Cell cell = at(q);
            if (drop > 0 && cell != Cell.OPEN && !cell.holds()) return null;
            if (cell.holds() || at(q.up(-1)) == Cell.FLOOR) return q;
        }
        return null;
    }

    /** Whether a jump across this column that fails ends well: on a floor or in water not far below, past nothing else. */
    private boolean softBelow(Pos n) {
        for (int drop = 1; drop <= MAX_MISSED_JUMP; drop++) {
            Cell cell = at(n.up(-drop));
            if (cell == Cell.FLOOR || cell.holds()) return true;
            if (cell != Cell.OPEN) return false;
        }
        return false;
    }

    /** The ways on through blocks that can be dug: level, a step down, and a step up. */
    private void digs(Pos p, Pos n, List<Move> out) {
        int level = digCost(n) + digCost(n.up(1));
        if (level >= 0 && at(n.up(-1)) == Cell.FLOOR) {
            if (level > 0) out.add(new Move(n, 1 + level * DIG_COST));
            int below = digCost(n.up(-1));
            if (below > 0 && at(n.up(-2)) == Cell.FLOOR) out.add(new Move(n.up(-1), 1.5 + (level + below) * DIG_COST));
        }
        if (at(n) == Cell.FLOOR) {
            int up = digCost(p.up(2)) + digCost(n.up(1)) + digCost(n.up(2));
            if (up > 0) out.add(new Move(n.up(1), 1.5 + up * DIG_COST));
        }
    }

    /** 0 if the cell is open, 1 if it can be dug open, and a number so low that sums stay negative if neither. */
    private int digCost(Pos p) {
        return at(p).passable() ? 0 : world.canDig(p.x, p.y, p.z) ? 1 : -100;
    }

    /** Whether the player can stay with its feet here: there is room for it, and a floor or something else to hold it. */
    public boolean canStand(Pos p) {
        return fits(p) && (at(p).holds() || at(p.up(-1)) == Cell.FLOOR);
    }

    /** Whether there is room for the player's feet and head: the feet may be in water, the head not. */
    public boolean fits(Pos p) {
        Cell feet = at(p);
        return (feet.passable() || feet == Cell.WATER) && at(p.up(1)).passable();
    }
}
