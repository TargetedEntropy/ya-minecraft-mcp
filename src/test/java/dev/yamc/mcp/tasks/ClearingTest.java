package dev.yamc.mcp.tasks;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClearingTest {
    private int held, inSlots, clicks;

    private int clear(Clearing c) {
        while (c.click()) clicks++;
        return clicks;
    }

    private boolean putDown() {
        held = 0;
        return true;
    }

    private boolean pickUp() {
        if (inSlots == 0) return false;
        inSlots--;
        held = 1;
        return true;
    }

    @Test
    void putsDownThenEmptiesEverySlot() {
        held = 5;
        inSlots = 2;
        assertEquals(5, clear(new Clearing(100, () -> held, this::putDown, this::pickUp)));
        assertEquals(0, held + inSlots);
    }

    @Test
    void endsWhenAClickChangesNothing() {
        assertEquals(0, clear(new Clearing(100, () -> held, this::putDown, () -> true))); // the slot keeps its item
        held = 1;
        assertEquals(0, clear(new Clearing(100, () -> held, () -> true, this::pickUp))); // it cannot be put down
    }

    @Test
    void endsWhenItKeepsComingBack() {
        assertEquals(10, clear(new Clearing(10, () -> held, this::putDown, () -> {
            held = 1;
            return true;
        })));
    }
}
