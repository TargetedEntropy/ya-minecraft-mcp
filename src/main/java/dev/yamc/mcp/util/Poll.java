package dev.yamc.mcp.util;

/** Waiting on a worker thread for something that happens elsewhere, e.g. on the client or server thread. */
public final class Poll {
    private Poll() {}

    /** Time between checks. */
    public static final long INTERVAL_MS = 100;

    @FunctionalInterface
    public interface Check {
        boolean met() throws Exception;
    }

    /**
     * Checks until the check is met or the time is up, and returns whether it was met. Checks at least once. Sleeping throws
     * when the client cancels the call.
     */
    public static boolean until(long timeoutMs, Check check) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            if (check.met()) return true;
            if (System.currentTimeMillis() >= deadline) return false;
            Thread.sleep(INTERVAL_MS);
        }
    }
}
