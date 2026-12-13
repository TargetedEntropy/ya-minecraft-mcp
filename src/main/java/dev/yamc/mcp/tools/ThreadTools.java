package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.debug.Samples;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.platform.Platform;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** What the game's threads are doing. Nothing here may use a game thread: these tools have to work when it is stuck. */
final class ThreadTools {
    private ThreadTools() {}

    private static final String CLIENT = "Render thread", SERVER = "Server thread";
    private static final List<String> GAME_THREADS = List.of(CLIENT, SERVER);

    static void register(ToolRegistry r) {
        r.add(Tool.reading("thread_dump", Tool.From.BOTH).title("Thread dump")
                .desc("What the game's threads are doing right now: state, stack, and the lock each one waits for and who holds it; plus any deadlock. "
                        + "Works while the game is frozen. Default: the client (Render thread) and integrated server (Server thread) only. "
                        + "If the game seems stuck, take several a few seconds apart: a stack that stays the same is where it is stuck.")
                .schema(Schema.of().str("name", "Only threads whose name contains this; \"*\" for all. Default: the two game threads.")
                        .integer("max_frames", "Stack frames per thread (default 40, max 200)."))
                .anyThread()
                .handler(ThreadTools::dump));

        r.add(Tool.reading("profile", Tool.From.BOTH).title("Profile")
                .desc("Samples the client (Render thread) and integrated server (Server thread) for some seconds and shows where they were busy: "
                        + "by code (busy_in: the innermost mod code on the stack, with its mod when known), by method (methods: its own code only) and by method with what it calls (methods_including_calls). "
                        + "It shows where time goes, not which mod is at fault: a mod can be slow because of what another asks of it. "
                        + "Do the slow thing while it runs. Use perf for FPS and tick times.")
                .schema(Schema.of().integer("seconds", "How long to sample (default 5, max 60).")
                        .integer("limit", "Entries per list (default 15, max 100)."))
                .anyThread()
                .handler(ThreadTools::profile));
    }

    private static ToolResult dump(Args a) {
        String name = a.str("name", null);
        int frames = a.integer("max_frames", 40, 1, 200);
        ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        JsonArray threads = new JsonArray();
        Arrays.stream(bean.dumpAllThreads(bean.isObjectMonitorUsageSupported(), bean.isSynchronizerUsageSupported()))
                .filter(t -> t != null && matches(t.getThreadName(), name))
                .sorted(Comparator.comparing(ThreadInfo::getThreadName))
                .forEach(t -> threads.add(thread(t, frames)));
        JsonObject o = new JsonObject();
        o.addProperty("count", threads.size());
        long[] deadlocked = bean.isSynchronizerUsageSupported() ? bean.findDeadlockedThreads() : bean.findMonitorDeadlockedThreads();
        if (deadlocked != null) {
            JsonArray names = new JsonArray();
            for (ThreadInfo t : bean.getThreadInfo(deadlocked)) if (t != null) names.add(t.getThreadName());
            o.add("deadlocked", names);
        }
        o.add("threads", threads);
        return ToolResult.json(o);
    }

    private static boolean matches(String thread, String name) {
        if (name == null || name.isBlank()) return GAME_THREADS.contains(thread);
        return name.trim().equals("*") || thread.toLowerCase(Locale.ROOT).contains(name.trim().toLowerCase(Locale.ROOT));
    }

    private static JsonObject thread(ThreadInfo t, int frames) {
        JsonObject o = new JsonObject();
        o.addProperty("name", t.getThreadName());
        o.addProperty("state", t.getThreadState().name());
        if (t.getLockName() != null) o.addProperty("waiting_for", t.getLockName());
        if (t.getLockOwnerName() != null) o.addProperty("held_by", t.getLockOwnerName());
        StackTraceElement[] stack = t.getStackTrace();
        JsonArray arr = new JsonArray();
        for (int i = 0; i < Math.min(frames, stack.length); i++) arr.add(stack[i].toString());
        o.add("stack", arr);
        if (stack.length > frames) o.addProperty("more_frames", stack.length - frames);
        return o;
    }

    private static final long SAMPLE_INTERVAL_MS = 5;

    private static ToolResult profile(Args a) throws InterruptedException {
        int seconds = a.integer("seconds", 5, 1, 60);
        Set<String> mods = YamcMcp.platform().mods().stream().map(Platform.ModInfo::id)
                .filter(id -> !id.equals("minecraft") && !id.equals("java")).collect(Collectors.toSet());
        Map<Thread, Samples> threads = new LinkedHashMap<>();
        for (Thread t : Thread.getAllStackTraces().keySet())
            if (GAME_THREADS.contains(t.getName())) threads.put(t, new Samples(mods));
        if (threads.isEmpty()) throw new ToolException("No game thread found. List the threads with thread_dump name=*.");
        long end = System.nanoTime() + seconds * 1_000_000_000L;
        while (System.nanoTime() < end) {
            threads.forEach((t, s) -> s.add(t.getStackTrace()));
            Thread.sleep(SAMPLE_INTERVAL_MS); // throws when the client cancels the call
        }
        JsonObject o = new JsonObject();
        o.addProperty("seconds", seconds);
        int limit = a.integer("limit", 15, 1, 100);
        threads.forEach((t, s) -> o.add(t.getName().equals(CLIENT) ? "client" : "server", s.json(limit)));
        return ToolResult.json(o);
    }
}
