package dev.yamc.mcp.mcp;

import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

@Timeout(20)
class CallsTest {
    private static final JsonPrimitive ID = new JsonPrimitive(1);
    private final Calls calls = new Calls();
    private final CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);

    /** Starts a request that waits for {@link #release}; gives how it ended and whether its thread was left interrupted. */
    private CompletableFuture<String> start(String session) throws Exception {
        CompletableFuture<String> end = new CompletableFuture<>();
        Thread t = new Thread(() -> {
            String how;
            try {
                how = calls.run(session, ID, () -> {
                    started.countDown();
                    release.await();
                    return "finished";
                });
            } catch (InterruptedException e) {
                how = "cancelled";
            } catch (Exception e) {
                how = e.toString();
            }
            end.complete(how + (Thread.currentThread().isInterrupted() ? ", interrupted" : ""));
        });
        t.setDaemon(true);
        t.start();
        started.await();
        return end;
    }

    @Test
    void aClientCancelsItsOwnCall() throws Exception {
        var end = start("a");
        calls.cancel("a", ID);
        assertEquals("cancelled", end.get(10, TimeUnit.SECONDS));
    }

    @Test
    void otherSessionsAndIdsAreLeftAlone() throws Exception {
        var end = start("a");
        calls.cancel("b", ID);
        calls.cancel(null, ID);
        calls.cancel("a", new JsonPrimitive("1"));
        calls.cancel("a", null);
        release.countDown();
        assertEquals("finished", end.get(10, TimeUnit.SECONDS));
    }

    @Test
    void aCallWithoutASessionCannotBeCancelled() throws Exception {
        var end = start(null);
        calls.cancel(null, ID);
        release.countDown();
        assertEquals("finished", end.get(10, TimeUnit.SECONDS));
    }

    @Test
    void aLateCancelDoesNotReachTheReply() throws Exception {
        calls.run("a", ID, () -> {
            calls.cancel("a", ID); // interrupts this thread, but nothing waits any more
            return null;
        });
        assertFalse(Thread.currentThread().isInterrupted());
        calls.cancel("a", ID);
        assertFalse(Thread.currentThread().isInterrupted());
    }
}
