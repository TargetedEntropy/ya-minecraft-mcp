package dev.yamc.mcp.memory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.yamc.mcp.util.AtomicFiles;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * What is remembered about one world: kept in memory while it is played, and saved to a file of its own by the writer.
 * Only used by one thread, apart from the writer, which only gets copies. Uses no Minecraft classes.
 */
public final class WorldStore {
    private static final int FORMAT = 1;
    static final int MAX_CONTAINERS = 2000;
    static final int MAX_TRADERS = 500;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    public record Waypoint(String dimension, int x, int y, int z, String note, long savedAt) {}

    /**
     * @param dimension null for the ender chest, which is the same everywhere; then x, y and z mean nothing
     * @param items     how many of each item id it held
     */
    public record Container(String dimension, int x, int y, int z, String block, String title, long seenAt, Map<String, Integer> items) {
        public Container {
            items = Collections.unmodifiableMap(new TreeMap<>(items));
        }

        String key() {
            return dimension == null ? "ender_chest" : dimension + " " + x + " " + y + " " + z;
        }
    }

    /**
     * A villager or wandering trader, where it was when its trades were seen.
     *
     * @param title what its screen was called: the profession for villagers
     * @param level the villager's level (1 to 5), 0 if it has none
     */
    public record Trader(String dimension, int x, int y, int z, String type, String title, int level, long seenAt, List<Offer> offers) {
        public Trader {
            offers = List.copyOf(offers);
        }
    }

    /** One trade: what the trader wants (the second item may be null) and what it gives. */
    public record Offer(String buys, int buysCount, @Nullable String buys2, int buys2Count, String sells, int sellsCount, int uses, int maxUses) {
        public boolean outOfStock() {
            return uses >= maxUses;
        }
    }

    /**
     * The file's contents. Waypoints, containers and traders never change, so copying the maps copies everything. Files
     * from before traders were remembered have none.
     */
    private record Data(int format, String world, Map<String, Waypoint> waypoints, Map<String, Container> containers,
                        @Nullable Map<String, Trader> traders) {}

    private final String world;
    private final Path file;
    private final Executor writer;
    private final Map<String, Waypoint> waypoints;
    private final Map<String, Container> containers;
    private final Map<String, Trader> traders;
    private CompletableFuture<Void> lastSave = CompletableFuture.completedFuture(null);

    private WorldStore(String world, Path file, Executor writer, Map<String, Waypoint> waypoints, Map<String, Container> containers,
                       Map<String, Trader> traders) {
        this.world = world;
        this.file = file;
        this.writer = writer;
        this.waypoints = new TreeMap<>(waypoints);
        this.containers = new TreeMap<>(containers);
        this.traders = new TreeMap<>(traders);
    }

    /**
     * Opens a world's store, empty if there is no file yet. A file that cannot be read is an error: saving over it would
     * lose what it holds.
     *
     * @param writer runs saves, one at a time and in order
     */
    public static WorldStore open(Path dir, String world, Executor writer) throws IOException {
        Path file = dir.resolve(fileName(world));
        if (!Files.exists(file)) return new WorldStore(world, file, writer, Map.of(), Map.of(), Map.of());
        try {
            Data d = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Data.class);
            if (d == null || d.format != FORMAT || !world.equals(d.world) || d.waypoints == null || d.containers == null)
                throw new IOException("not a file this version can read");
            return new WorldStore(world, file, writer, d.waypoints, d.containers, d.traders == null ? Map.of() : d.traders);
        } catch (RuntimeException e) {
            throw new IOException("damaged: " + e.getMessage(), e);
        }
    }

    /** World names and addresses can hold anything, so the file is named after a hash. */
    static String fileName(String world) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(world.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 12) + ".json";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every JVM has SHA-256
        }
    }

    public static final int MAX_WAYPOINTS = 500;

    /** By name. */
    public Map<String, Waypoint> waypoints() {
        return Collections.unmodifiableMap(waypoints);
    }

    /**
     * Sets a waypoint, replacing one of the same name.
     *
     * @return the one it replaced, or null
     * @throws IllegalStateException when it is new and there are already {@link #MAX_WAYPOINTS}
     */
    @Nullable
    public Waypoint setWaypoint(String name, Waypoint w) {
        if (!waypoints.containsKey(name) && waypoints.size() >= MAX_WAYPOINTS) throw new IllegalStateException("too many waypoints");
        return waypoints.put(name, w);
    }

    /** @return whether there was one */
    public boolean removeWaypoint(String name) {
        return waypoints.remove(name) != null;
    }

    public Collection<Container> containers() {
        return Collections.unmodifiableCollection(containers.values());
    }

    /** Remembers what a container holds now, forgetting the one seen longest ago when there are too many. */
    public void see(Container c) {
        containers.put(c.key(), c);
        while (containers.size() > MAX_CONTAINERS)
            containers.remove(containers.values().stream().min(Comparator.comparingLong(Container::seenAt)).orElseThrow().key());
    }

    /** Returns how many there were. */
    public int forgetContainers() {
        int n = containers.size();
        containers.clear();
        return n;
    }

    public Collection<Trader> traders() {
        return Collections.unmodifiableCollection(traders.values());
    }

    /** Remembers a trader's offers, by its UUID, forgetting the one seen longest ago when there are too many. */
    public void see(String uuid, Trader t) {
        traders.put(uuid, t);
        while (traders.size() > MAX_TRADERS)
            traders.values().remove(traders.values().stream().min(Comparator.comparingLong(Trader::seenAt)).orElseThrow());
    }

    /** Returns how many there were. */
    public int forgetTraders() {
        int n = traders.size();
        traders.clear();
        return n;
    }

    /**
     * Saves everything as it is now, without waiting. The result completes when it is in the file, or with an
     * {@link UncheckedIOException}; then the file is as it was, and the next save tries again with everything.
     */
    public CompletableFuture<Void> save() {
        Data copy = new Data(FORMAT, world, new TreeMap<>(waypoints), new TreeMap<>(containers), new TreeMap<>(traders));
        return lastSave = CompletableFuture.runAsync(() -> {
            try {
                AtomicFiles.write(file, out -> out.write(GSON.toJson(copy).getBytes(StandardCharsets.UTF_8)));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, writer);
    }

    /** The last save that was asked for. Saves are done in order, so when it is done, the ones before it are too. */
    CompletableFuture<Void> lastSave() {
        return lastSave;
    }

    void saveAgainIfFailed() {
        if (lastSave.isCompletedExceptionally()) save();
    }
}
