package dev.yamc.mcp.tools;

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
import dev.yamc.mcp.util.Mc;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.LevelSummary;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** world_list, open_world and save_and_quit: leaving and opening singleplayer worlds, e.g. to test what a mod saves. */
final class WorldSaveTools {
    private WorldSaveTools() {}

    private static final long POLL_MS = 100;
    /** Longest to wait for the server to pause before quitting. */
    private static final long PAUSE_WAIT_MS = 10_000;
    /** Polls in a row with no pending chunk tasks and the same chunks loaded: about a second. */
    private static final int SETTLED_POLLS = 10;

    static void register(ToolRegistry r) {
        r.add(Tool.reading("world_list").title("List saved worlds")
                .desc("The singleplayer worlds on this computer, most recently played first: id (for open_world), name, game mode, "
                        + "version, and whether it can be opened. Also works on the title screen. The open world is named in open_now, "
                        + "and is not read while it is open.")
                .anyThread()
                .handler(a -> ToolResult.json(list())));

        r.add(Gates.action(Tool.changing("save_and_quit")).title("Save and quit")
                .desc("Leaves the world like the pause menu's button: in singleplayer it pauses first (waiting up to 10 s for chunk "
                        + "loading to settle), saves and returns to the title screen; on a server it disconnects. Waits until that is "
                        + "done. The MCP server keeps running; use open_world to open a world again.")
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

    private static JsonObject list() throws Exception {
        JsonArray worlds = new JsonArray();
        for (LevelSummary w : summaries()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", w.getLevelId());
            o.addProperty("name", w.getLevelName());
            o.addProperty("last_played", Instant.ofEpochMilli(w.getLastPlayed()).toString());
            o.addProperty("game_mode", w.getGameMode().getName());
            if (w.isHardcore()) o.addProperty("hardcore", true);
            o.addProperty("version", w.getWorldVersionName().getString());
            if (w.isLocked()) o.addProperty("locked", true);
            if (w.isDisabled() || !w.isCompatible() || w.requiresManualConversion()) o.addProperty("can_open", false);
            worlds.add(o);
        }
        JsonObject out = new JsonObject();
        out.addProperty("count", worlds.size());
        String open = ClientThread.call(WorldSaveTools::openId);
        if (open != null) {
            out.addProperty("open_now", open);
            out.addProperty("note", "The open world is not in the list: it is only read once it is closed.");
        }
        out.add("worlds", worlds);
        return out;
    }

    /**
     * The saved worlds, except one that is open. Reading a world checks its session.lock by locking and closing it, and on
     * Linux closing any handle to that file drops the lock the open world holds. The game itself only lists worlds from the
     * title screen.
     */
    private static List<LevelSummary> summaries() throws Exception {
        var source = Minecraft.getInstance().getLevelSource();
        String open = ClientThread.call(WorldSaveTools::openId);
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

    private static ToolResult saveAndQuit(Args a) throws Exception {
        long timeout = a.integer("timeout_seconds", 120, 1, 540) * 1000L;
        Minecraft mc = Minecraft.getInstance();
        boolean local = ClientThread.call(() -> {
            if (mc.level == null) throw new ToolException("No world is open.");
            return mc.hasSingleplayerServer();
        });
        long start = System.currentTimeMillis();
        if (local) pauseFirst(mc);
        // Not ClientThread.call: saving runs ticks on the client thread until the server has stopped, which can take a while.
        mc.execute(() -> Mc.quitWorld(mc));
        boolean done = waitFor(timeout, () -> mc.level == null && !mc.hasSingleplayerServer() && !Mc.waitingScreen(Mc.screen(mc)));
        JsonObject o = new JsonObject();
        o.addProperty("left", done);
        o.addProperty(local ? "saved" : "disconnected", done);
        o.addProperty("ms", System.currentTimeMillis() - start);
        o.addProperty("screen", ClientThread.call(() -> name(Mc.screen(mc))));
        if (!done) o.addProperty("note", "Timed out: the game may still be saving. Check the screen before doing anything else.");
        return ToolResult.json(o);
    }

    /**
     * Opens the pause menu and waits until the server has paused and its chunk work has settled, as it has when a player
     * quits from the pause menu. Quitting while chunks are still loading, e.g. right after a teleport, can leave the server
     * unable to stop (it keeps trying to unload a chunk that is not ready). A paused server finishes what it started, but
     * starts no new chunk work.
     */
    private static void pauseFirst(Minecraft mc) throws Exception {
        ClientThread.call(() -> {
            mc.pauseGame(false);
            return null;
        });
        long deadline = System.currentTimeMillis() + PAUSE_WAIT_MS;
        // A world open to LAN does not pause: then this only waits for a while.
        boolean paused = waitFor(PAUSE_WAIT_MS, () -> {
            MinecraftServer server = mc.getSingleplayerServer();
            return server == null || server.isPaused();
        });
        if (!paused) return;
        String last = null;
        int same = 0;
        while (same < SETTLED_POLLS && System.currentTimeMillis() < deadline) {
            String now = IntegratedServer.callIfPresent(WorldSaveTools::chunkWork).orElse("");
            same = now.equals(last) && now.startsWith("0/") ? same + 1 : 0;
            last = now;
            Thread.sleep(POLL_MS);
        }
    }

    /** Pending chunk tasks and loaded chunks of all levels. Server thread. */
    private static String chunkWork(MinecraftServer s) {
        int pending = 0, loaded = 0;
        for (var level : s.getAllLevels()) {
            pending += level.getChunkSource().getPendingTasksCount();
            loaded += level.getChunkSource().getLoadedChunksCount();
        }
        return pending + "/" + loaded;
    }

    private static ToolResult openWorld(Args a) throws Exception {
        String id = a.reqStr("id");
        long timeout = a.integer("timeout_seconds", 120, 1, 540) * 1000L;
        Minecraft mc = Minecraft.getInstance();
        if (ClientThread.call(() -> mc.level != null || mc.hasSingleplayerServer()))
            throw new ToolException("A world is already open: use save_and_quit first.");
        List<LevelSummary> all = summaries();
        LevelSummary world = all.stream().filter(w -> w.getLevelId().equals(id)).findFirst()
                .orElseThrow(() -> new ToolException("No world with id '" + id + "'. Worlds: "
                        + String.join(", ", all.stream().limit(20).map(LevelSummary::getLevelId).toList()) + (all.size() > 20 ? ", ..." : "")));
        if (world.isLocked()) throw new ToolException("World '" + id + "' is open in another game.");
        long start = System.currentTimeMillis();
        AtomicBoolean began = new AtomicBoolean(), cancelled = new AtomicBoolean();
        AtomicReference<RuntimeException> failed = new AtomicReference<>();
        mc.execute(() -> {
            began.set(true);  // openWorld shows a loading screen at once, so later checks never see the title screen
            try {
                mc.createWorldOpenFlows().openWorld(id, () -> {
                    cancelled.set(true);
                    Mc.setScreen(mc, new TitleScreen());
                });
            } catch (RuntimeException e) {
                failed.set(e);
            }
        });
        // Done when the player is in the world, or when the game shows a screen that is not loading: it asks something.
        waitFor(timeout, () -> began.get() && (cancelled.get() || !Mc.waitingScreen(Mc.screen(mc))
                && (mc.player != null && mc.level != null || !mc.hasSingleplayerServer())));
        JsonObject o = ClientThread.call(() -> {
            JsonObject r = new JsonObject();
            boolean in = mc.player != null && mc.level != null;
            r.addProperty("opened", in);
            r.addProperty("id", id);
            r.addProperty("ms", System.currentTimeMillis() - start);
            Screen screen = Mc.screen(mc);
            if (screen != null) {
                r.addProperty("screen", name(screen));
                r.addProperty("screen_title", screen.getTitle().getString());
            }
            if (failed.get() != null) r.addProperty("error", String.valueOf(failed.get()));
            else if (!in) r.addProperty("note", cancelled.get() ? "Opening the world was cancelled."
                    : screen != null && !Mc.waitingScreen(screen) ? "The game is asking something: see screen_widgets."
                    : "Timed out while the world was loading.");
            return r;
        });
        return ToolResult.json(o);
    }

    /**
     * Polls a condition from this thread. Returns whether it became true in time. Not on the client thread: while the game
     * saves or loads a world, it runs ticks without running queued tasks, and drops them when it leaves the world.
     */
    private static boolean waitFor(long timeoutMs, BooleanSupplier condition) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) return true;
            Thread.sleep(POLL_MS);
        }
        return false;
    }

    private static String name(@Nullable Screen screen) {
        return screen == null ? "none" : screen.getClass().getName();
    }
}
