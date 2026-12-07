package dev.yamc.mcp.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldStoreTest {
    @TempDir
    Path dir;

    private WorldStore open(String world) throws IOException {
        return WorldStore.open(dir, world, Runnable::run);
    }

    private static WorldStore.Container chest(int x, long seenAt, int diamonds) {
        return new WorldStore.Container("minecraft:overworld", x, 64, 0, "minecraft:chest", "Chest", seenAt, Map.of("minecraft:diamond", diamonds));
    }

    private static WorldStore.Waypoint waypoint(int x) {
        return new WorldStore.Waypoint("minecraft:overworld", x, 2, 3, "my <base>", 5);
    }

    @Test
    void worldsAreKeptApartAndReadBack() throws Exception {
        WorldStore a = open("server:a");
        a.setWaypoint("home", waypoint(1));
        a.see(chest(1, 10, 3));
        a.see(new WorldStore.Container(null, 0, 0, 0, "minecraft:ender_chest", "", 1, Map.of()));
        a.save().join();
        WorldStore read = open("server:a");
        assertEquals(a.waypoints(), read.waypoints());
        assertEquals(a.containers().stream().toList(), read.containers().stream().toList());
        assertTrue(open("server:b").waypoints().isEmpty());
        assertTrue(WorldStore.fileName("../../x:y").matches("[0-9a-f]{24}\\.json"));
    }

    @Test
    void aSaveHoldsWhatWasThereWhenItWasAskedForAndTheLastOneWins() throws Exception {
        Queue<Runnable> waiting = new ArrayDeque<>();
        WorldStore s = WorldStore.open(dir, "w", waiting::add);
        s.setWaypoint("a", waypoint(1));
        var first = s.save();
        s.setWaypoint("b", waypoint(2));
        s.save();
        s.setWaypoint("unsaved", waypoint(3));
        assertFalse(first.isDone());
        waiting.remove().run();
        assertTrue(first.isDone());
        assertEquals(Map.of("a", waypoint(1)), open("w").waypoints());
        waiting.remove().run();
        assertEquals(Map.of("a", waypoint(1), "b", waypoint(2)), open("w").waypoints());
    }

    @Test
    void aFailedSaveIsReportedAndTheNextOneHasEverything() throws Exception {
        Path notADirectory = dir.resolve("blocked");
        WorldStore s = WorldStore.open(notADirectory, "w", Runnable::run);
        s.setWaypoint("a", waypoint(1));
        Files.writeString(notADirectory, "a file");
        Throwable e = assertThrows(CompletionException.class, () -> s.save().join()).getCause();
        assertInstanceOf(UncheckedIOException.class, e);
        Files.delete(notADirectory);
        s.save().join();
        assertEquals(1, WorldStore.open(notADirectory, "w", Runnable::run).waypoints().size());
    }

    @Test
    void waypointsAreReplacedByNameAndLimited() throws Exception {
        WorldStore s = open("server:w");
        assertNull(s.setWaypoint("home", waypoint(1)));
        assertEquals(waypoint(1), s.setWaypoint("home", waypoint(2)));
        for (int i = 1; i < WorldStore.MAX_WAYPOINTS; i++) s.setWaypoint("w" + i, waypoint(i));
        assertThrows(IllegalStateException.class, () -> s.setWaypoint("one too many", waypoint(0)));
        s.setWaypoint("home", waypoint(3));  // replacing one is still allowed
        assertTrue(s.removeWaypoint("home"));
        assertFalse(s.removeWaypoint("home"));
    }

    @Test
    void aContainerSeenAgainIsReplacedAndTheOldestAreDropped() throws Exception {
        WorldStore s = open("w");
        s.see(chest(0, 1, 5));
        s.see(chest(0, 2, 7));
        assertEquals(1, s.containers().size());
        for (int x = 1; x <= WorldStore.MAX_CONTAINERS; x++) s.see(chest(x, 100 + x, 1));
        assertEquals(WorldStore.MAX_CONTAINERS, s.containers().size());
        assertTrue(s.containers().stream().noneMatch(c -> c.x() == 0));
        // There is one ender chest, wherever it is opened.
        assertEquals(WorldStore.MAX_CONTAINERS, s.forgetContainers());
        s.see(new WorldStore.Container(null, 1, 1, 1, "minecraft:ender_chest", "", 1, Map.of()));
        s.see(new WorldStore.Container(null, 9, 9, 9, "minecraft:ender_chest", "", 2, Map.of()));
        assertEquals(1, s.containers().size());
    }

    private static WorldStore.Trader trader(long seenAt) {
        return new WorldStore.Trader("minecraft:overworld", 1, 64, 2, "minecraft:villager", "Librarian", 3, seenAt,
                List.of(new WorldStore.Offer("minecraft:emerald", 12, null, 0, "minecraft:enchanted_book", 1, 2, 12)));
    }

    @Test
    void tradersAreKeptByUuidReadBackAndTheOldestAreDropped() throws Exception {
        WorldStore s = open("w");
        s.see("a", trader(1));
        s.see("a", trader(2));
        assertEquals(List.of(trader(2)), List.copyOf(s.traders()));
        s.save().join();
        assertEquals(List.of(trader(2)), List.copyOf(open("w").traders()));
        for (int i = 0; i < WorldStore.MAX_TRADERS; i++) s.see("t" + i, trader(100 + i));
        assertEquals(WorldStore.MAX_TRADERS, s.traders().size());
        assertTrue(s.traders().stream().noneMatch(t -> t.seenAt() == 2));
        assertEquals(WorldStore.MAX_TRADERS, s.forgetTraders());
    }

    @Test
    void aFileFromBeforeTradersWereRememberedHasNone() throws Exception {
        Files.writeString(dir.resolve(WorldStore.fileName("w")), "{\"format\":1,\"world\":\"w\",\"waypoints\":{},\"containers\":{}}");
        assertTrue(open("w").traders().isEmpty());
    }

    @Test
    void aDamagedFileIsAnErrorAndNotOverwritten() throws Exception {
        Path file = dir.resolve(WorldStore.fileName("w"));
        for (String bad : new String[]{"{\"format\":", "", "{\"format\":99,\"world\":\"w\"}", "{\"format\":1,\"world\":\"other\"}"}) {
            Files.writeString(file, bad);
            assertThrows(IOException.class, () -> open("w"), bad);
            assertEquals(bad, Files.readString(file));
        }
    }
}
