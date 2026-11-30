package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.client.Ticker;
import dev.yamc.mcp.tasks.Guard;
import org.jetbrains.annotations.Nullable;

import java.util.function.BooleanSupplier;

/**
 * A task that goes from one {@link Phase} to the next, one per tick. First its own, until one returns {@link #done} or
 * {@link #stop} or the {@link Guard} stops it; then it cleans up, waits for the server, and reports. Client thread.
 */
abstract class PhasedTask implements Ticker.Job<JsonObject> {
    /** One tick of a task. Returns what to do in the next tick. What it has to know, it holds. */
    @FunctionalInterface
    protected interface Phase {
        Phase tick();
    }

    /** The phases after the task's own, which nothing can stop. */
    private sealed interface Ending extends Phase {}

    protected final Guard guard;
    private Phase phase = this::begin;

    PhasedTask(Guard guard) {
        this.guard = guard;
    }

    /** The first phase. */
    protected abstract Phase begin();

    /** Why the task must stop now, or null. Asked before each of its own phases. */
    @Nullable
    protected String interruption() {
        return guard.stop();
    }

    /**
     * Starts cleaning up, when the task ends in any way. What it returns is called once a tick, or if there are no more
     * ticks all at once, until it returns false. It must do so after a limited number of times.
     */
    protected abstract BooleanSupplier cleanUp();

    /**
     * The result, read after the server had time to answer.
     *
     * @param stopped why the task stopped early, or null if it did everything
     */
    protected abstract JsonObject report(@Nullable String stopped);

    protected final Phase done() {
        return new CleaningUp(null, cleanUp());
    }

    protected final Phase stop(String why) {
        return new CleaningUp(why, cleanUp());
    }

    @Override
    public final JsonObject step() {
        String why = phase instanceof Ending ? null : interruption();
        phase = why != null ? stop(why) : phase.tick();
        return phase instanceof Finished f ? report(f.stopped) : null;
    }

    @Override
    public final void end(boolean completed) {
        if (completed) return;
        BooleanSupplier cleaning = cleanUp(); // cancelled, timed out or failed: there are no more ticks
        while (cleaning.getAsBoolean()) ;
    }

    private record CleaningUp(@Nullable String stopped, BooleanSupplier cleaning) implements Ending {
        @Override
        public Phase tick() {
            return cleaning.getAsBoolean() ? this : new Settling(stopped, Effects.settleTicks());
        }
    }

    private record Settling(@Nullable String stopped, int ticks) implements Ending {
        @Override
        public Phase tick() {
            return ticks > 0 ? new Settling(stopped, ticks - 1) : new Finished(stopped);
        }
    }

    private record Finished(@Nullable String stopped) implements Ending {
        @Override
        public Phase tick() {
            return this;
        }
    }
}
