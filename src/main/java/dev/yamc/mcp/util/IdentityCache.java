package dev.yamc.mcp.util;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.Function;

/**
 * Keeps what was made from a list until the list holds other objects. Objects are compared by identity: one that was
 * replaced by an equal one counts as changed. Uses no Minecraft classes.
 */
public final class IdentityCache<T, R> {
    private record Entry<T, R>(List<T> items, Object context, FutureTask<R> result) {
        boolean matches(List<T> other, Object otherContext) {
            if (context != otherContext || items.size() != other.size()) return false;
            for (int i = 0; i < other.size(); i++) if (items.get(i) != other.get(i)) return false;
            return true;
        }
    }

    private @Nullable Entry<T, R> last;

    /**
     * Copies the items now, on the thread that changes them. This is quick: the result is made by {@link #get}, which
     * should be called on another thread.
     *
     * @param context something else the result depends on, also compared by identity
     */
    public synchronized FutureTask<R> capture(Iterable<? extends T> items, Object context, Function<List<T>, R> make) {
        ArrayList<T> copy = new ArrayList<>();
        items.forEach(copy::add);
        if (last == null || !last.matches(copy, context)) last = new Entry<>(copy, context, new FutureTask<>(() -> make.apply(List.copyOf(copy))));
        return last.result;
    }

    /** The result, made by the first caller while any others wait. A failure is thrown to them, but not kept. */
    public R get(FutureTask<R> captured) throws Exception {
        captured.run(); // does nothing if it is running or done
        try {
            return captured.get();
        } catch (ExecutionException e) {
            synchronized (this) {
                if (last != null && last.result == captured) last = null;
            }
            throw e.getCause() instanceof Exception cause ? cause : e;
        }
    }
}
