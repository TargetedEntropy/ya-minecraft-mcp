package dev.yamc.mcp.planning;

/** Item counts that stop at the largest int instead of overflowing. */
final class Amounts {
    private Amounts() {}

    static int clamp(long n) {
        return (int) Math.min(Integer.MAX_VALUE, n);
    }

    static int add(int a, int b) {
        return clamp((long) a + b);
    }
}
