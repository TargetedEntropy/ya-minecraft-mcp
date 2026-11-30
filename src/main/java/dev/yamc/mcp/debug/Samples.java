package dev.yamc.mcp.debug;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stack samples of one thread, counted by the code they were in. A sample counts for the innermost mod code on the stack,
 * so the game code a mod calls counts for the mod. That shows where time goes, not whose fault it is. Uses no Minecraft classes.
 */
public final class Samples {
    /** Packages that are not a mod's: the JDK, the game, the loaders and the libraries they ship. */
    private static final String[] PLATFORM = {"java.", "javax.", "jdk.", "sun.", "com.sun.", "net.minecraft.", "com.mojang.", "org.lwjgl.",
            "net.neoforged.", "net.fabricmc.", "cpw.mods.", "org.spongepowered.", "com.llamalad7.mixinextras.", "it.unimi.", "io.netty.",
            "com.google.", "org.apache.", "org.slf4j.", "org.joml.", "oshi.", "com.sun.jna."};
    /** Methods a thread waits in. */
    private static final Set<String> WAITING = Set.of("park", "parkNanos", "wait", "wait0", "sleep", "sleep0", "sleepNanos0", "nglfwSwapBuffers",
            "glfwSwapBuffers", "nglfwWaitEventsTimeout", "glfwWaitEventsTimeout");
    /** Mixin names the methods it adds to a class like handler$abc000$modid$name. */
    private static final Pattern MIXIN = Pattern.compile("^[A-Za-z]+\\$[a-z]{3}\\d{3}\\$([a-z][a-z0-9_-]*)\\$.+");

    private final Set<String> modIds;
    private final Map<String, Integer> byOwner = new HashMap<>();
    private final Map<String, String> modOf = new HashMap<>();
    /** By the innermost method that is not the JDK's, and by every method on the stack. */
    private final Map<String, Integer> bySelf = new HashMap<>(), byMethod = new HashMap<>();
    private int total;
    private int waiting;

    public Samples(Set<String> modIds) {
        this.modIds = modIds;
    }

    /** Adds a stack, innermost frame first. */
    public void add(StackTraceElement[] stack) {
        if (stack.length == 0) return;
        total++;
        if (isWaiting(stack)) {
            waiting++;
            return;
        }
        String owner = "game and libraries";
        for (StackTraceElement f : stack) {
            String mod = mod(f);
            if (mod == null && isPlatform(f.getClassName())) continue;
            owner = isPlatform(f.getClassName()) ? "mixins of " + mod : packageOf(f.getClassName());
            if (mod != null) modOf.put(owner, mod);
            break;
        }
        byOwner.merge(owner, 1, Integer::sum);
        Set<String> seen = new HashSet<>(); // a recursive method counts once
        for (StackTraceElement f : stack) {
            String m = f.getClassName() + "." + f.getMethodName();
            if (f.getClassName().startsWith("java.") || f.getClassName().startsWith("jdk.")) continue;
            if (seen.isEmpty()) bySelf.merge(m, 1, Integer::sum);
            if (seen.add(m)) byMethod.merge(m, 1, Integer::sum);
        }
    }

    private static boolean isWaiting(StackTraceElement[] stack) {
        int i = 0; // LWJGL calls native functions through its JNI class: the method that says which is the one below
        while (i < stack.length - 1 && stack[i].getClassName().equals("org.lwjgl.system.JNI")) i++;
        return WAITING.contains(stack[i].getMethodName());
    }

    /** The mod a frame's code is from, or null when that is not known. */
    @Nullable
    String mod(StackTraceElement f) {
        Matcher m = MIXIN.matcher(f.getMethodName());
        if (m.matches() && modIds.contains(m.group(1))) return m.group(1);
        if (isPlatform(f.getClassName())) return null;
        // NeoForge gives every mod its own module, named after it.
        if (f.getModuleName() != null && modIds.contains(f.getModuleName())) return f.getModuleName();
        String found = null;
        String[] parts = f.getClassName().split("\\.");
        for (int i = 0; i < parts.length - 1; i++) {
            if (!modIds.contains(parts[i])) continue;
            if (found != null && !found.equals(parts[i])) return null; // could be either
            found = parts[i];
        }
        return found;
    }

    static boolean isPlatform(String className) {
        for (String p : PLATFORM) if (className.startsWith(p)) return true;
        return false;
    }

    /** At most the first three parts of a class's package. */
    static String packageOf(String className) {
        String[] parts = className.split("\\.");
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < Math.min(3, parts.length - 1); i++) s.append(i == 0 ? "" : ".").append(parts[i]);
        return s.isEmpty() ? "(no package)" : s.toString();
    }

    /** Percentages are of the samples in which the thread was not waiting. */
    public JsonObject json(int limit) {
        int busy = total - waiting;
        JsonObject o = new JsonObject();
        o.addProperty("samples", total);
        o.addProperty("waiting_percent", percent(waiting, total));
        JsonArray owners = new JsonArray();
        top(byOwner, limit, (name, n) -> {
            JsonObject e = new JsonObject();
            e.addProperty("code", name);
            if (modOf.containsKey(name)) e.addProperty("mod", modOf.get(name));
            e.addProperty("percent", percent(n, busy));
            owners.add(e);
        });
        o.add("busy_in", owners);
        o.add("methods", methods(bySelf, limit, busy));
        // What is in every sample is how the thread was started, not what it is busy with.
        Map<String, Integer> calls = new HashMap<>(byMethod);
        calls.values().removeIf(n -> n == busy);
        o.add("methods_including_calls", methods(calls, limit, busy));
        return o;
    }

    private static JsonArray methods(Map<String, Integer> counts, int limit, int busy) {
        JsonArray out = new JsonArray();
        top(counts, limit, (name, n) -> {
            JsonObject e = new JsonObject();
            e.addProperty("method", name);
            e.addProperty("percent", percent(n, busy));
            out.add(e);
        });
        return out;
    }

    private interface Entry {
        void accept(String name, int count);
    }

    private static void top(Map<String, Integer> counts, int limit, Entry each) {
        counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey()))
                .limit(limit).forEach(e -> each.accept(e.getKey(), e.getValue()));
    }

    private static double percent(int n, int of) {
        return of == 0 ? 0 : Math.round(1000.0 * n / of) / 10.0;
    }
}
