package dev.yamc.mcp.memory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The stores of every world played since the game started. Each file is read once, and its store is kept until the game
 * closes: so leaving a world takes nothing special, and an older file can never replace newer changes that are still
 * being saved. Only used by one thread. Uses no Minecraft classes.
 */
public final class WorldStores {
    private final Path dir;
    private final Executor writer;
    private final Map<String, WorldStore> stores = new HashMap<>();
    private boolean closed;

    /** @param writer runs saves, one at a time and in order */
    public WorldStores(Path dir, Executor writer) {
        this.dir = dir;
        this.writer = writer;
    }

    /** The store of a world. An error if its file cannot be read, which is tried again the next time, or after {@link #close}. */
    public WorldStore get(String world) throws IOException {
        if (closed) throw new IOException("the game is closing");
        WorldStore store = stores.get(world);
        if (store == null) stores.put(world, store = WorldStore.open(dir, world, writer));
        return store;
    }

    public Path file(String world) {
        return dir.resolve(WorldStore.fileName(world));
    }

    /**
     * Refuses any more changes, then waits for all saves, trying those that failed again.
     *
     * @param timeoutMs longest to wait for all of them together
     * @return what could not be saved, and why
     */
    public List<String> close(long timeoutMs) {
        closed = true;
        stores.values().forEach(WorldStore::saveAgainIfFailed);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        List<String> unsaved = new ArrayList<>();
        stores.forEach((world, store) -> {
            try {
                store.lastSave().get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (ExecutionException e) {
                unsaved.add(file(world) + ": " + e.getCause().getMessage());
            } catch (TimeoutException e) {
                unsaved.add(file(world) + ": it took too long");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                unsaved.add(file(world) + ": interrupted");
            }
        });
        return unsaved;
    }
}
