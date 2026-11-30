package dev.yamc.mcp.util;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IdentityCacheTest {
    /** Like a recipe holder: equal if it has the same id, whatever it holds. */
    private record Holder(String id) {}

    private final IdentityCache<Holder, List<Holder>> cache = new IdentityCache<>();
    private final Object context = new Object();

    @Test
    void theResultIsMadeOnceUntilAnItemIsReplacedByAnEqualOne() throws Exception {
        List<Holder> live = new ArrayList<>(List.of(new Holder("a"), new Holder("b")));
        var first = cache.capture(live, context, l -> l);
        assertSame(first, cache.capture(live, context, l -> l));
        assertSame(cache.get(first), cache.get(first));
        live.set(1, new Holder("b")); // the same size, and equal
        assertNotSame(first, cache.capture(live, context, l -> l));
        assertNotSame(cache.capture(live, context, l -> l), cache.capture(live, new Object(), l -> l));
    }

    @Test
    void theResultIsMadeFromACopy() throws Exception {
        List<Holder> live = new ArrayList<>(List.of(new Holder("a")));
        var captured = cache.capture(live, context, l -> l);
        live.clear();
        assertEquals(List.of(new Holder("a")), cache.get(captured));
    }

    @Test
    void aFailureIsNotKept() throws Exception {
        List<Holder> live = List.of(new Holder("a"));
        var failing = cache.capture(live, context, l -> {
            throw new IllegalStateException("broken");
        });
        assertThrows(IllegalStateException.class, () -> cache.get(failing));
        assertEquals(live, cache.get(cache.capture(live, context, l -> l)));
    }
}
