package dev.yamc.mcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * A single MCP tool.
 *
 * @param effect   what calling it can change; reported to clients as readOnlyHint and destructiveHint.
 * @param thread   where the handler runs. CLIENT = on the Minecraft client thread (safe access to game state),
 *                 ANY = on the HTTP worker thread (handler is responsible for hopping threads itself).
 * @param gates    config switches that must all be on for the tool to be listed and callable.
 */
public record Tool(String name, String title, String description, JsonObject inputSchema, Effect effect, Thread thread,
                   List<Gate> gates, Handler handler) {

    public enum Thread { CLIENT, ANY }

    /**
     * READS changes nothing, neither in the game nor on disk. CHANGES does, but loses nothing worth keeping. DESTRUCTIVE can
     * overwrite or remove something. A tool that does several of these depending on its arguments has the strongest one.
     * Independent of gates: a tool that is not an action in the game can still change things.
     */
    public enum Effect { READS, CHANGES, DESTRUCTIVE }

    /** A config switch that can disable a tool, with the message shown when it is off. */
    public record Gate(BooleanSupplier enabled, String disabledReason) {}

    @FunctionalInterface
    public interface Handler {
        ToolResult call(Args args) throws Exception;
    }

    /** Reason the tool is disabled by config, or null if it is enabled. */
    public String gateReason() {
        for (Gate g : gates) if (!g.enabled().getAsBoolean()) return g.disabledReason();
        return null;
    }

    /** This tool with one more gate, checked first. */
    Tool gatedBy(Gate gate) {
        List<Gate> all = new ArrayList<>();
        all.add(gate);
        all.addAll(gates);
        return new Tool(name, title, description, inputSchema, effect, thread, List.copyOf(all), handler);
    }

    /**
     * Runs the tool as a call from a client does: behind its gates, with checked arguments, on its thread. What the tool
     * refuses or explains is an error result; anything else it throws is a fault.
     */
    public ToolResult run(Args args) throws Exception {
        String gate = gateReason();
        if (gate != null) return ToolResult.text(gate, true);
        try {
            checkArguments(args.raw());
            return thread == Thread.CLIENT ? dev.yamc.mcp.util.ClientThread.call(() -> handler.call(args)) : handler.call(args);
        } catch (ToolException e) {
            return ToolResult.text(e.getMessage(), true);
        }
    }

    /**
     * Checks a call's arguments against the schema before the handler sees them, so no tool has to:
     * <ul>
     * <li>an argument the tool does not take is refused: it would be ignored, and the call would look as if it had worked;</li>
     * <li>a value outside a property's {@code enum} is refused, and one that differs only in case is replaced by the listed
     *     spelling, so handlers can compare exactly;</li>
     * <li>a property's {@code default} is filled in when the argument is absent.</li>
     * </ul>
     */
    void checkArguments(JsonObject args) {
        JsonObject known = inputSchema.getAsJsonObject("properties");
        for (String key : args.keySet())
            if (!known.has(key)) throw new ToolException("Unknown argument '" + key + "' for " + name + ". "
                    + (known.isEmpty() ? "It takes no arguments." : "It takes: " + String.join(", ", known.keySet()) + "."));
        for (String key : known.keySet()) {
            JsonObject prop = known.getAsJsonObject(key);
            JsonElement value = args.get(key);
            if (value == null || value.isJsonNull()) {
                if (prop.has("default")) args.add(key, prop.get("default"));
            } else if (prop.has("enum")) {
                args.add(key, listed(key, value, prop.getAsJsonArray("enum")));
            }
        }
    }

    private static JsonElement listed(String key, JsonElement value, JsonArray allowed) {
        String given = value.isJsonPrimitive() ? value.getAsString().trim() : value.toString();
        List<String> names = new ArrayList<>();
        for (JsonElement e : allowed) {
            if (e.getAsString().equalsIgnoreCase(given)) return e;
            names.add(e.getAsString());
        }
        throw new ToolException("Unknown " + key + " '" + given + "': use one of " + String.join(", ", names) + ".");
    }

    // There is no default effect: each tool starts from one of these.

    /** Where a reading tool's data comes from. It is said at the end of the tool's description. */
    public enum From {
        CLIENT("Data: the client's view, which is what the server has sent this client; it can be partial or a moment old."),
        SERVER("Data: the world's own server, so only in singleplayer or a LAN world you host."),
        BOTH("Data: the client's view, and the world's own server where it runs here (singleplayer or a LAN world you host); "
                + "on other servers only the client's view."),
        LOCAL("Data: this computer (the game's own process and files, and this mod's notes), not the server.");

        final String says;

        From(String says) {
            this.says = says;
        }
    }

    public static Builder reading(String name, From from) {
        Builder b = new Builder(name, Effect.READS);
        b.from = from;
        return b;
    }

    public static Builder changing(String name) {
        return new Builder(name, Effect.CHANGES);
    }

    public static Builder destructive(String name) {
        return new Builder(name, Effect.DESTRUCTIVE);
    }

    public static final class Builder {
        private final String name;
        private final Effect effect;
        private String title;
        private String description = "";
        private From from;
        private JsonObject schema = Schema.of().build();
        private Thread thread = Thread.CLIENT;
        private final List<Gate> gates = new ArrayList<>();

        private Builder(String name, Effect effect) {
            this.name = name;
            this.effect = effect;
            this.title = name;
        }

        public Builder title(String t) {
            this.title = t;
            return this;
        }

        public Builder desc(String d) {
            this.description = d;
            return this;
        }

        public Builder schema(Schema s) {
            this.schema = s.build();
            return this;
        }

        public Builder gate(Gate g) {
            gates.add(g);
            return this;
        }

        public Builder anyThread() {
            this.thread = Thread.ANY;
            return this;
        }

        public Tool handler(Handler h) {
            String says = from == null ? description : description + (description.endsWith(".") || description.isEmpty() ? " " : ". ") + from.says;
            return new Tool(name, title, says.strip(), schema, effect, thread, List.copyOf(gates), h);
        }
    }
}
