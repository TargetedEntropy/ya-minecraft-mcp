package dev.yamc.mcp.util;

import dev.yamc.mcp.platform.Settings;
import dev.yamc.mcp.mcp.ToolException;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.thread.BlockableEventLoop;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Helpers to run code on the Minecraft client thread or the integrated server thread.
 * A queued task whose caller has already timed out is skipped, so a tool that reported a timeout
 * never acts later (a retry would otherwise run it twice).
 */
public final class ClientThread {
    private ClientThread() {}

    public static <T> T call(Callable<T> task) throws Exception {
        return run(Minecraft.getInstance(), task, Settings.CLIENT_THREAD_TIMEOUT_MS.get(), "client thread");
    }

    public static <T> T callServer(MinecraftServer server, Callable<T> task, long timeoutMs) throws Exception {
        return run(server, task, timeoutMs, "integrated server thread");
    }

    /** Runs the task on the loop's thread (now, if this is it) and waits for it. */
    private static <T> T run(BlockableEventLoop<?> loop, Callable<T> task, long timeoutMs, String what) throws Exception {
        if (loop.isSameThread()) return task.call();
        CompletableFuture<T> f = new CompletableFuture<>();
        loop.execute(() -> {
            if (f.isDone()) return; // the caller gave up waiting
            try {
                f.complete(task.call());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return await(f, timeoutMs, what);
    }

    public static <T> T await(CompletableFuture<T> f, long timeoutMs, String what) throws Exception {
        try {
            return f.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            f.cancel(false);
            throw new ToolException("Timed out after " + timeoutMs + "ms waiting for the " + what + " (game frozen or loading?)");
        } catch (InterruptedException e) { // the client cancelled the call
            f.cancel(false);
            throw e;
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof Exception ex) throw ex;
            throw new RuntimeException(c);
        }
    }
}
