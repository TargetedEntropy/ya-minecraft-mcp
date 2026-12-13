package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.client.Ticker;
import dev.yamc.mcp.tasks.Guard;
import org.jetbrains.annotations.Nullable;

import java.util.function.BooleanSupplier;
import java.util.function.Function;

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
    /** A job that is run as a part of this task now, or null. */
    private @Nullable Ticker.Job<JsonObject> part;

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

    /**
     * Runs another job as a part of this task, such as walking somewhere, and goes on with its result. If this task stops
     * first, the job is ended as if cancelled. A task given this task's guard stops for the same reasons.
     */
    protected final Phase run(Ticker.Job<JsonObject> job, Function<JsonObject, Phase> then) {
        part = job;
        return new Phase() {
            @Override
            public Phase tick() {
                JsonObject result;
                try {
                    result = job.step();
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                if (result == null) return this;
                part = null;
                job.end(true);
                return then.apply(result);
            }
        };
    }

    /** How often a walk is started again when it cannot start, and the ticks between: the player may be falling, which passes. */
    private static final int WALK_TRIES = 4, WALK_RETRY_TICKS = 10;

    /**
     * Walks somewhere as a part of this task. A walk that cannot start is tried again a few times, unless there is no way.
     *
     * @param walk  makes the walk; it fails if it cannot start
     * @param then  gets the walk's result, unless the player took over: then this task stops too
     * @param noWay gets why the walk never started
     */
    protected final Phase walk(java.util.function.Supplier<WalkTask> walk, Function<JsonObject, Phase> then, Function<String, Phase> noWay) {
        return walk(walk, then, noWay, WALK_TRIES);
    }

    private Phase walk(java.util.function.Supplier<WalkTask> walk, Function<JsonObject, Phase> then, Function<String, Phase> noWay, int tries) {
        WalkTask task;
        try {
            task = walk.get();
        } catch (WalkTask.NoWay e) {
            return noWay.apply(e.getMessage());
        } catch (dev.yamc.mcp.mcp.ToolException e) {
            if (tries <= 1) return noWay.apply(e.getMessage());
            return pause(WALK_RETRY_TICKS, () -> walk(walk, then, noWay, tries - 1));
        }
        return run(task, result -> WalkTask.playerTookOver(result) ? stop(result.get("stopped").getAsString()) : then.apply(result));
    }

    /** Does nothing for some ticks, then goes on. */
    protected final Phase pause(int ticks, Phase then) {
        return ticks <= 0 ? then : () -> pause(ticks - 1, then);
    }

    /** Ends the job that runs as a part of this task now, as if cancelled: for a phase that has to do something else first. */
    protected final void endPart() {
        if (part == null) return;
        Ticker.Job<JsonObject> job = part;
        part = null;
        job.end(false);
    }

    protected final Phase done() {
        return new CleaningUp(null, cleanUp());
    }

    protected final Phase stop(String why) {
        return new CleaningUp(why, cleanUp());
    }

    @Override
    public final JsonObject step() {
        String why = phase instanceof Ending ? null : interruption();
        if (why != null) endPart();
        phase = why != null ? stop(why) : phase.tick();
        return phase instanceof Finished f ? report(f.stopped) : null;
    }

    @Override
    public final void end(boolean completed) {
        if (completed) return;
        endPart();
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
