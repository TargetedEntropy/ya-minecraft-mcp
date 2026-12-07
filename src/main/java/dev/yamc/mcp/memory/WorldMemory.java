package dev.yamc.mcp.memory;

import java.util.function.Consumer;
import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.mcp.ToolException;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.concurrent.Executors;

/** The game's {@link WorldStores}, and the store of the world being played. Client thread. */
public final class WorldMemory {
    private WorldMemory() {}

    /** Longest to hold up closing the game for saves that have not finished. */
    private static final long CLOSE_WAIT_MS = 5000;

    private static @Nullable WorldStores stores;

    private static WorldStores stores() {
        if (stores == null) stores = new WorldStores(YamcMcp.platform().gameDir().resolve("yamcmcp-memory"), Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "yamcmcp-memory-writer");
            t.setDaemon(true); // a disk that does not answer must not keep the game from closing: see close
            return t;
        }));
        return stores;
    }

    /** The store of the world being played now, or a ToolException that says why there is none. Do not keep it. */
    public static WorldStore store() {
        String world = WorldId.current();
        if (world == null)
            throw new ToolException(Minecraft.getInstance().level == null ? "Not in a world. Join a world first."
                    : "This world cannot be told apart from others (a LAN game or a Realm), so nothing is remembered for it. Worlds you host and servers work.");
        try {
            return stores().get(world);
        } catch (IOException e) {
            throw new ToolException("What is remembered for this world cannot be used (" + e.getMessage() + "): " + stores().file(world)
                    + ". If the file is damaged, ask the player to move or delete it.");
        }
    }

    /** The game is closing. Changes that tools still have queued are refused after this. */
    /**
     * Remembers something seen in the background (no tool is waiting for it): changes this world's store and saves it,
     * logging a failure instead of throwing.
     *
     * @param what for the log, as in "a container's contents"
     */
    public static void remember(String what, Consumer<WorldStore> change) {
        try {
            WorldStore store = store();
            change.accept(store);
            store.save().whenComplete((done, e) -> {
                if (e != null) YamcMcp.LOGGER.warn("Could not save {}", what, e);
            });
        } catch (ToolException e) {
            YamcMcp.LOGGER.warn("Could not remember {}: {}", what, e.getMessage());
        }
    }

    public static void close() {
        if (stores == null) return;
        for (String unsaved : stores.close(CLOSE_WAIT_MS)) YamcMcp.LOGGER.error("Could not save what is remembered about a world: {}", unsaved);
    }
}
