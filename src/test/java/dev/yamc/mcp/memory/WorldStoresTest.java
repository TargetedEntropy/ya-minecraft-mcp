package dev.yamc.mcp.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(20)
class WorldStoresTest {
    @TempDir
    Path dir;

    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r);
        t.setDaemon(true);
        return t;
    });

    private static void add(WorldStore s, String name) {
        s.waypoints().put(name, new WorldStore.Waypoint("d", 1, 2, 3, "", 0));
        s.save();
    }

    private Set<String> saved(String world) throws IOException {
        return WorldStore.open(dir, world, Runnable::run).waypoints().keySet();
    }

    /** Holds up the writer like a slow disk. */
    private CountDownLatch slowDisk() {
        CountDownLatch release = new CountDownLatch(1);
        writer.execute(() -> {
            try {
                release.await();
            } catch (InterruptedException ignored) {
            }
        });
        return release;
    }

    @Test
    void comingBackDuringASlowSaveKeepsEverything() throws Exception {
        WorldStores stores = new WorldStores(dir, writer);
        CountDownLatch disk = slowDisk();
        add(stores.get("a"), "before");
        add(stores.get("b"), "elsewhere"); // the player goes to another world, then back
        add(stores.get("a"), "after");
        disk.countDown();
        assertEquals(List.of(), stores.close(10_000));
        assertEquals(Set.of("before", "after"), saved("a"));
        assertEquals(Set.of("elsewhere"), saved("b"));
    }

    @Test
    void eachWorldHasItsOwnStore() throws Exception {
        WorldStores stores = new WorldStores(dir, writer);
        assertSame(stores.get("a"), stores.get("a"));
        assertNotSame(stores.get("a"), stores.get("b"));
    }

    /** Also for worlds left long before. */
    @Test
    void closingWaitsForEveryWorldButNotForEver() throws Exception {
        WorldStores stores = new WorldStores(dir, writer);
        CountDownLatch disk = slowDisk();
        add(stores.get("a"), "x");
        add(stores.get("b"), "x");
        long start = System.nanoTime();
        assertEquals(2, stores.close(200).size());
        assertTrue(System.nanoTime() - start < 5_000_000_000L);
        disk.countDown();
        assertEquals(List.of(), stores.close(10_000));
        assertEquals(Set.of("x"), saved("b"));
    }

    @Test
    void closingTriesAFailedSaveAgain() throws Exception {
        Path blocked = dir.resolve("blocked");
        WorldStores stores = new WorldStores(blocked, writer);
        WorldStore a = stores.get("a");
        Files.writeString(blocked, "a file, so nothing can be saved in it");
        add(a, "x");
        assertThrows(Exception.class, () -> a.lastSave().get());
        assertEquals(1, stores.close(10_000).size());
        Files.delete(blocked);
        assertEquals(List.of(), stores.close(10_000));
        assertEquals(Set.of("x"), WorldStore.open(blocked, "a", Runnable::run).waypoints().keySet());
    }

    @Test
    void nothingCanBeChangedAfterClosing() throws Exception {
        WorldStores stores = new WorldStores(dir, writer);
        stores.get("a");
        stores.close(1000);
        assertThrows(IOException.class, () -> stores.get("a"));
    }
}
