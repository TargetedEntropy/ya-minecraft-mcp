package dev.yamc.mcp.util;

import dev.yamc.mcp.mcp.Args;

/** The "source" tool argument: where to read registries and recipes from. */
public enum Source {
    AUTO, CLIENT, SERVER;

    public static Source from(Args a) {
        return from(a, AUTO);
    }

    /** @param fallback when the argument is not given */
    public static Source from(Args a, Source fallback) {
        return a.choice("source", fallback);
    }

    /** Whether to read from the integrated server: SERVER, or AUTO when there is one (which may wait for the client thread). */
    public boolean readsServer() throws Exception {
        return this == SERVER || this == AUTO && ClientThread.call(IntegratedServer::get) != null;
    }
}
