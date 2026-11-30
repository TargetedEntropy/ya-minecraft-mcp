package dev.yamc.mcp.tasks;

import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

/**
 * Puts down what is held and stores what is in some slots, one click at a time. It always ends: it makes a limited number
 * of clicks, and gives up after one that changes nothing (a slot can refuse to give up its item). Uses no Minecraft classes.
 */
public final class Clearing {
    private final IntSupplier held;
    private final BooleanSupplier putDown, pickUp;
    private int clicksLeft;

    /**
     * @param held    how many items are held
     * @param putDown clicks to put down what is held, or returns false if there is nowhere to
     * @param pickUp  clicks to pick up the next thing to store, or returns false if there is none
     */
    public Clearing(int maxClicks, IntSupplier held, BooleanSupplier putDown, BooleanSupplier pickUp) {
        clicksLeft = maxClicks;
        this.held = held;
        this.putDown = putDown;
        this.pickUp = pickUp;
    }

    /** Makes the next click. Returns false when there is nothing left to do, or nothing more that can be done. */
    public boolean click() {
        if (clicksLeft-- <= 0) return false;
        int before = held.getAsInt();
        return (before > 0 ? putDown : pickUp).getAsBoolean() && held.getAsInt() != before;
    }
}
