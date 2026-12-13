package dev.yamc.mcp.tools;

import dev.yamc.mcp.util.McClient;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.IntegratedServer;
import dev.yamc.mcp.util.Poll;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.LevelSummary;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * world_list, open_world and save_and_quit: leaving and opening singleplayer worlds, e.g. to test what a mod saves.
 * <p>
 * While the game saves or loads a world, the client thread runs ticks without running queued tasks, and drops them when it
 * leaves the world. So after starting either, these tools wait and read the client's state from their own thread, never
 * with {@link ClientThread#call}.
 */
final class WorldSaveTools {
    private WorldSaveTools() {}

    /** Longest to wait for the server to pause and its chunk loading to settle before quitting. */
    private static final long PAUSE_WAIT_MS = 10_000;

    static void register(ToolRegistry r) {
        r.add(Tool.reading("world_list", Tool.From.LOCAL).title("List saved worlds")
                .desc("The singleplayer worlds on this computer, most recently played first: id (for open_world), name, game mode, "
                        + "version, and whether it can be opened. Also works on the title screen. The open world is named in open_now, "
                        + "and is not read while it is open.")
                .anyThread()
                .handler(a -> ToolResult.json(list())));

        r.add(Gates.action(Tool.changing("save_and_quit")).title("Save and quit")
                .desc("Leaves the world like the pause menu's button: in singleplayer it closes any screen, pauses, waits up to 10 s "
                        + "for chunk loading to settle (chunk_loading_settled), saves and returns to the title screen. A world open to "
                        + "LAN cannot pause, and on a server it only disconnects. Waits until that is done. The MCP server keeps "
                        + "running; use open_world to open a world again.")
                .schema(Schema.of().integer("timeout_seconds", "Longest to wait for the world to save (default 120, max 540)."))
                .anyThread()
                .handler(WorldSaveTools::saveAndQuit));

        r.add(Gates.action(Tool.changing("open_world")).title("Open a world")
                .desc("Opens a singleplayer world by its id (see world_list), like the Singleplayer screen, and waits until the player "
                        + "is in it. Only when no world is open: use save_and_quit first. If the game asks something first (e.g. to make "
                        + "a backup), the result names the screen: answer it with screen_widgets / widget_click.")
                .schema(Schema.of().reqStr("id", "The world's id (its folder name), from world_list.")
                        .integer("timeout_seconds", "Longest to wait for the world to load (default 120, max 540)."))
                .anyThread()
                .handler(WorldSaveTools::openWorld));
    }

    // ------------------------------------------------------------------ world_list

    private static JsonObject list() throws Exception {
        String open = ClientThread.call(WorldSaveTools::openId);
        JsonArray worlds = new JsonArray();
        for (LevelSummary w : summaries(open)) {
            JsonObject o = new JsonObject();
            o.addProperty("id", w.getLevelId());
            o.addProperty("name", w.getLevelName());
            o.addProperty("last_played", Instant.ofEpochMilli(w.getLastPlayed()).toString());
            o.addProperty("game_mode", w.getGameMode().getName());
            if (w.isHardcore()) o.addProperty("hardcore", true);
            o.addProperty("version", w.getWorldVersionName().getString());
            if (w.isLocked()) o.addProperty("locked", true);
            if (w.isDisabled()) o.addProperty("can_open", false); // locked, too old to convert, or from a newer version
            worlds.add(o);
        }
        JsonObject out = new JsonObject();
        out.addProperty("count", worlds.size());
        if (open != null) {
            out.addProperty("open_now", open);
            out.addProperty("note", "The open world is not in the list: it is only read once it is closed.");
        }
        out.add("worlds", worlds);
        return out;
    }

    /**
     * The saved worlds, except the open one. Reading a world checks its session.lock by locking and closing it, and on Linux
     * closing any handle to that file drops the lock the open world holds. The game itself only lists worlds from the title
     * screen.
     */
    private static List<LevelSummary> summaries(@Nullable String open) throws Exception {
        var source = Minecraft.getInstance().getLevelSource();
        var candidates = new LevelStorageSource.LevelCandidates(source.findLevelCandidates().levels().stream()
                .filter(d -> !d.directoryName().equals(open)).toList());
        return source.loadLevelSummaries(candidates).get(30, TimeUnit.SECONDS).stream().sorted().toList();
    }

    /** The id of the singleplayer world that is open. Client thread. */
    @Nullable
    private static String openId() {
        MinecraftServer local = Minecraft.getInstance().getSingleplayerServer();
        if (local == null) return null;
        var name = local.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName();
        return name == null ? null : name.toString();
    }

    // ------------------------------------------------------------------ save_and_quit

    private static ToolResult saveAndQuit(Args a) throws Exception {
        long timeout = a.integer("timeout_seconds", 120, 1, 540) * 1000L;
        Minecraft mc = Minecraft.getInstance();
        boolean local = ClientThread.call(() -> {
            if (mc.level == null) throw new ToolException("No world is open.");
            return mc.hasSingleplayerServer();
        });
        long start = System.currentTimeMillis();
        JsonObject o = new JsonObject();
        o.addProperty("from", local ? "singleplayer" : "server");
        if (local) o.addProperty("chunk_loading_settled", pauseFirst(mc));
        Step quit = Step.start(mc, () -> McClient.quitWorld(mc));
        boolean left = quit.await(timeout, () -> leftWorld(mc));
        o.addProperty("left", left);
        o.addProperty("ms", System.currentTimeMillis() - start);
        o.addProperty("screen", McClient.screenName(McClient.screen(mc)));
        if (quit.error != null) o.addProperty("error", quit.error.toString());
        else if (!left) o.addProperty("note", "Timed out: the game may still be saving. Check the screen before doing anything else.");
        return ToolResult.json(o);
    }

    /**
     * Closes any screen, opens the pause menu and waits until the server has paused and its chunk loading has settled, as
     * when a player quits from the pause menu. Quitting while chunks are still loading, e.g. right after a teleport, can leave
     * the server unable to stop: it keeps trying to unload a chunk that is not ready. A paused server finishes the chunk
     * work it started, but starts no more. Returns whether it settled; false at once for a world open to LAN, which cannot
     * pause.
     */
    private static boolean pauseFirst(Minecraft mc) throws Exception {
        boolean canPause = ClientThread.call(() -> {
            MinecraftServer server = mc.getSingleplayerServer();
            if (server == null || server.isPublished()) return false;
            Screen screen = McClient.screen(mc);
            if (screen instanceof PauseScreen) return true;
            // The game only pauses with no screen open.
            if (screen instanceof AbstractContainerScreen<?> && mc.player != null) mc.player.closeContainer();
            else if (screen != null) McClient.setScreen(mc, null);
            mc.pauseGame(false);
            return true;
        });
        if (!canPause) return false;
        long deadline = System.currentTimeMillis() + PAUSE_WAIT_MS;
        return Poll.until(PAUSE_WAIT_MS, () -> {
            MinecraftServer server = mc.getSingleplayerServer();
            return server == null || server.isPaused();
        }) && Poll.until(deadline - System.currentTimeMillis(), new Settling());
    }

    /** Pending chunk tasks and loaded chunks, of all levels. */
    private record ChunkWork(int pending, int loaded) {
        static ChunkWork of(MinecraftServer s) {
            int pending = 0, loaded = 0;
            for (var level : s.getAllLevels()) {
                pending += level.getChunkSource().getPendingTasksCount();
                loaded += level.getChunkSource().getLoadedChunksCount();
            }
            return new ChunkWork(pending, loaded);
        }
    }

    /** Met once no chunk tasks are pending and the same chunks are loaded for about a second. */
    private static final class Settling implements Poll.Check {
        private static final int SAME_CHECKS = 10;
        private @Nullable ChunkWork last;
        private int same;

        @Override
        public boolean met() throws Exception {
            ChunkWork now = IntegratedServer.callIfPresent(ChunkWork::of).orElse(null);
            if (now == null) return true; // the server stopped
            same = now.pending() == 0 && now.equals(last) ? same + 1 : 0;
            last = now;
            return same >= SAME_CHECKS;
        }
    }

    // ------------------------------------------------------------------ open_world

    private static ToolResult openWorld(Args a) throws Exception {
        String id = a.reqStr("id");
        long timeout = a.integer("timeout_seconds", 120, 1, 540) * 1000L;
        Minecraft mc = Minecraft.getInstance();
        if (ClientThread.call(() -> mc.level != null || mc.hasSingleplayerServer()))
            throw new ToolException("A world is already open: use save_and_quit first.");
        List<LevelSummary> all = summaries(null);
        LevelSummary world = all.stream().filter(w -> w.getLevelId().equals(id)).findFirst()
                .orElseThrow(() -> new ToolException("No world with id '" + id + "'. Worlds: "
                        + String.join(", ", all.stream().limit(20).map(LevelSummary::getLevelId).toList()) + (all.size() > 20 ? ", ..." : "")));
        if (world.isLocked()) throw new ToolException("World '" + id + "' is open in another game.");
        long start = System.currentTimeMillis();
        AtomicBoolean cancelled = new AtomicBoolean();
        Step open = Step.start(mc, () -> mc.createWorldOpenFlows().openWorld(id, () -> {
            cancelled.set(true);
            McClient.setScreen(mc, new TitleScreen());
        }));
        boolean done = open.await(timeout, () -> cancelled.get() || inWorldOrAsked(mc));
        boolean in = inWorld(mc);
        JsonObject o = new JsonObject();
        o.addProperty("opened", in);
        o.addProperty("id", id);
        o.addProperty("ms", System.currentTimeMillis() - start);
        Screen screen = McClient.screen(mc);
        if (screen != null) {
            o.addProperty("screen", McClient.screenName(screen));
            o.addProperty("screen_title", screen.getTitle().getString());
        }
        if (open.error != null) o.addProperty("error", open.error.toString());
        else if (!in) o.addProperty("note", !done ? "Timed out while the world was loading."
                : cancelled.get() ? "Opening the world was cancelled." : "The game is asking something: see screen_widgets.");
        return ToolResult.json(o);
    }

    // ------------------------------------------------------------------ waiting

    /** Out of the world, and not on a screen that waits for saving or disconnecting. */
    private static boolean leftWorld(Minecraft mc) {
        return mc.level == null && !mc.hasSingleplayerServer() && !McClient.waitingScreen(McClient.screen(mc));
    }

    private static boolean inWorld(Minecraft mc) {
        return mc.player != null && mc.level != null;
    }

    /** In the world, or stopped on a screen that is not a loading one: the game asks something (or it failed to start). */
    private static boolean inWorldOrAsked(Minecraft mc) {
        return !McClient.waitingScreen(McClient.screen(mc)) && (inWorld(mc) || !mc.hasSingleplayerServer());
    }

    /**
     * Something started on the client thread, whose outcome is read from this thread: while the game saves or loads a
     * world, the client thread does not run queued tasks.
     */
    private static final class Step {
        private volatile boolean ran;
        private volatile @Nullable RuntimeException error;

        static Step start(Minecraft mc, Runnable action) {
            Step step = new Step();
            mc.execute(() -> {
                try {
                    action.run();
                } catch (RuntimeException e) {
                    step.error = e;
                } finally {
                    step.ran = true;
                }
            });
            return step;
        }

        /** Waits until it has run and {@code done} is met. False if it failed or the time ran out. */
        boolean await(long timeoutMs, Poll.Check done) throws Exception {
            return Poll.until(timeoutMs, () -> ran && (error != null || done.met())) && error == null;
        }
    }
}
