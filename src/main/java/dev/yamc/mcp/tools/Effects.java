package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.client.Ticker;
import dev.yamc.mcp.util.Change;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Tells input that was sent from input that did something. The client shows what it expects to happen at once, and the
 * server's answer may undo it, so a change only counts once the server has had time to answer. Client thread.
 */
final class Effects {
    private Effects() {}

    /** Ticks for the server to handle input and for its answer to arrive: more on a slow connection. */
    static int settleTicks() {
        Minecraft mc = Ctx.mc();
        PlayerInfo info = mc.player == null || mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(mc.player.getUUID());
        int latencyMs = info == null ? 0 : Math.max(0, info.getLatency());
        return Math.min(60, 6 + 2 * latencyMs / 50);
    }

    /** What an input changes, which decides how long to watch after the server has had time to answer. */
    enum Watch {
        /** A screen: it changes as soon as the server answers. */
        SCREEN(0),
        /** The world: some changes arrive later, such as a block that a mod places only on the server. */
        WORLD(30);

        /** How much longer to wait for a change that has not been seen yet. */
        final int lateTicks;

        Watch(int lateTicks) {
            this.lateTicks = lateTicks;
        }
    }

    /**
     * Sends input, waits for the server, and adds to the input's result what changed: input_sent, confirmed and changes.
     *
     * @param state what the input might change, by name; read before the input and after the wait. The values must not
     *              change themselves: give copies of item stacks
     * @param watch what the input changes
     */
    static Ticker.Job<JsonObject> observe(Supplier<Map<String, Object>> state, Supplier<JsonObject> input, Watch watch) {
        Map<String, Object> before = state.get();
        int wait = settleTicks();
        JsonObject result = input.get();
        return new Ticker.Job<>() {
            int left = wait;
            int late = watch.lateTicks;
            boolean paused;

            @Override
            public JsonObject step() {
                paused |= Ctx.mc().isPaused();
                if (--left > 0) return null;
                List<Change<Object>> changes = Change.between(before, state.get(), Effects::same);
                if (changes.isEmpty() && late-- > 0) return null;
                result.addProperty("input_sent", true);
                result.addProperty("confirmed", !changes.isEmpty());
                if (!changes.isEmpty()) result.add("changes", json(changes));
                else result.addProperty("note", paused
                        ? "The game was paused, so the server may not have handled this yet. Check before doing it again."
                        : "Nothing that was watched changed" + (watch.lateTicks > 0 ? ", also after waiting " + watch.lateTicks + " ticks longer" : "")
                        + ". It may have been refused, had no visible effect, or need more time: check before doing it again.");
                return result;
            }
        };
    }

    /** Item stacks are the same only if their count and all of their data (durability, enchantments, ...) are. */
    private static boolean same(Object a, Object b) {
        return a instanceof ItemStack x && b instanceof ItemStack y ? ItemStack.matches(x, y) : a.equals(b);
    }

    private static JsonObject json(List<Change<Object>> changes) {
        JsonObject out = new JsonObject();
        for (Change<Object> change : changes) {
            String before = text(change.before()), after = text(change.after());
            JsonObject c = new JsonObject();
            c.addProperty("before", before);
            c.addProperty("after", after);
            if (before.equals(after)) c.addProperty("note", "its data changed, e.g. its durability");
            out.add(change.name(), c);
        }
        return out;
    }

    private static String text(@Nullable Object value) {
        return value == null ? "none" : value.toString();
    }
}
