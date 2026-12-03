package dev.yamc.mcp.util;

import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.ToolException;

/** The "source" tool argument: where to read registries and recipes from. */
public enum Source {
    AUTO, CLIENT, SERVER;

    public static Source from(Args a) {
        return from(a, AUTO);
    }

    /** @param fallback when the argument is not given */
    public static Source from(Args a, Source fallback) {
        if (!a.has("source")) return fallback;
        String s = a.str("source", "auto");
        return switch (s) {
            case "auto" -> AUTO;
            case "client" -> CLIENT;
            case "server" -> SERVER;
            default -> throw new ToolException("source must be auto, client or server (got '" + s + "').");
        };
    }

    /** Whether to read from the integrated server: SERVER, or AUTO when there is one (which may wait for the client thread). */
    public boolean readsServer() throws Exception {
        return this == SERVER || this == AUTO && ClientThread.call(IntegratedServer::get) != null;
    }
}
