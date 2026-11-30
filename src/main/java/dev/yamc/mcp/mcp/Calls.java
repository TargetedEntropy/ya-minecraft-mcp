package dev.yamc.mcp.mcp;

import com.google.gson.JsonElement;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * The requests being handled, so that a client can cancel its own. Cancelling interrupts the thread handling the request:
 * whatever it waits for stops waiting, and a {@link dev.yamc.mcp.client.Ticker} job it runs ends.
 */
final class Calls {
    /** Request ids are only unique within a session. */
    private record Key(String session, JsonElement id) {}

    private final Map<Key, Thread> running = new HashMap<>();

    /** Runs a request on this thread. Throws InterruptedException if it was cancelled. Without a session it cannot be. */
    <T> T run(@Nullable String session, JsonElement id, Callable<T> request) throws Exception {
        if (session == null) return request.call();
        Key key = new Key(session, id);
        boolean added;
        synchronized (running) {
            added = running.putIfAbsent(key, Thread.currentThread()) == null;
        }
        if (!added) return request.call(); // the client reused the id of a request still running
        try {
            return request.call();
        } finally {
            synchronized (running) {
                running.remove(key);
                // Too late to cancel. The thread still has to send the reply, and goes back to the pool after that.
                Thread.interrupted();
            }
        }
    }

    void cancel(@Nullable String session, @Nullable JsonElement id) {
        if (session == null || id == null) return;
        synchronized (running) {
            Thread t = running.get(new Key(session, id));
            if (t != null) t.interrupt();
        }
    }
}
