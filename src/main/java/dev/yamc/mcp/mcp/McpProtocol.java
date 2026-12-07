package dev.yamc.mcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.util.ClientThread;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Supplier;

/** JSON-RPC 2.0 / MCP method dispatcher. Transport independent. */
public final class McpProtocol {
    public static final List<String> SUPPORTED_VERSIONS = List.of("2025-06-18", "2025-03-26", "2024-11-05");

    private final ToolRegistry tools;
    private final Supplier<String> instructions;
    private final Calls calls = new Calls();

    /** @param instructions asked for each time a client connects */
    public McpProtocol(ToolRegistry tools, Supplier<String> instructions) {
        this.tools = tools;
        this.instructions = instructions;
    }

    /**
     * Handles one JSON-RPC message. Returns null for notifications / responses (no reply).
     *
     * @param session the client's session id, or null if it sent none
     */
    public JsonObject handle(JsonObject msg, @Nullable String session) {
        JsonElement id = msg.get("id");
        boolean isRequest = msg.has("method") && id != null && !id.isJsonNull();
        if (!msg.has("method")) return null; // a response from the client; we never send requests, ignore
        String method = str(msg, "method");
        if (method == null) return isRequest ? error(id, -32600, "Invalid request: method must be a string") : null;
        JsonObject params = object(msg, "params");
        if (!isRequest) {
            if (method.equals("notifications/cancelled")) calls.cancel(session, params.get("requestId"));
            return null;
        }
        try {
            JsonElement result = switch (method) {
                case "initialize" -> initialize(params);
                case "ping" -> new JsonObject();
                case "tools/list" -> toolsList();
                case "tools/call" -> calls.run(session, id, () -> toolsCall(params));
                case "resources/list" -> emptyList("resources");
                case "resources/templates/list" -> emptyList("resourceTemplates");
                case "prompts/list" -> emptyList("prompts");
                case "logging/setLevel" -> new JsonObject();
                default -> throw new RpcError(-32601, "Method not found: " + method);
            };
            return success(id, result);
        } catch (RpcError e) {
            return error(id, e.code, e.getMessage());
        } catch (InterruptedException e) { // the client ignores this reply, but the HTTP request needs one
            return error(id, -32800, "Request cancelled");
        } catch (Exception e) {
            YamcMcp.LOGGER.error("MCP method {} failed", method, e);
            return error(id, -32603, "Internal error: " + e);
        }
    }

    /** The member as a string, or null when it is absent or not a string. Client messages are not trusted to be well formed. */
    public static @Nullable String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : null;
    }

    /** The member as an object, or an empty one when it is absent or not an object. */
    public static JsonObject object(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
    }

    private JsonObject initialize(JsonObject params) {
        String requested = str(params, "protocolVersion");
        String version = requested != null && SUPPORTED_VERSIONS.contains(requested) ? requested : SUPPORTED_VERSIONS.get(0);
        JsonObject r = new JsonObject();
        r.addProperty("protocolVersion", version);
        JsonObject caps = new JsonObject();
        JsonObject toolsCap = new JsonObject();
        toolsCap.addProperty("listChanged", false);
        caps.add("tools", toolsCap);
        // Claude Code channel: pushed events (notifications/claude/channel) appear in the conversation when the
        // server is loaded as a channel through the stdio bridge. Other clients ignore unknown experimental keys.
        JsonObject experimental = new JsonObject();
        experimental.add("claude/channel", new JsonObject());
        caps.add("experimental", experimental);
        r.add("capabilities", caps);
        JsonObject info = new JsonObject();
        info.addProperty("name", "yamc-mcp");
        info.addProperty("title", "YAMC MCP (Minecraft client)");
        info.addProperty("version", YamcMcp.VERSION);
        r.add("serverInfo", info);
        r.addProperty("instructions", instructions.get());
        return r;
    }

    private JsonObject toolsList() {
        JsonArray arr = new JsonArray();
        for (Tool t : tools.visible()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", t.name());
            o.addProperty("title", t.title());
            o.addProperty("description", t.description());
            o.add("inputSchema", t.inputSchema());
            JsonObject ann = new JsonObject();
            ann.addProperty("title", t.title());
            ann.addProperty("readOnlyHint", t.effect() == Tool.Effect.READS);
            ann.addProperty("destructiveHint", t.effect() == Tool.Effect.DESTRUCTIVE);
            ann.addProperty("openWorldHint", false);
            o.add("annotations", ann);
            arr.add(o);
        }
        JsonObject r = new JsonObject();
        r.add("tools", arr);
        return r;
    }

    private JsonObject toolsCall(JsonObject params) throws InterruptedException {
        String name = str(params, "name");
        if (name == null) throw new RpcError(-32602, "Missing tool name");
        Tool tool = tools.get(name);
        if (tool == null) throw new RpcError(-32602, "Unknown tool: " + name);
        Args args = new Args(params.has("arguments") && params.get("arguments").isJsonObject() ? params.getAsJsonObject("arguments") : null);
        try {
            String gate = tool.gateReason();
            if (gate != null) return ToolResult.text(gate, true).toJson();
            tool.checkArgumentNames(args.raw());
            ToolResult res = tool.thread() == Tool.Thread.CLIENT ? ClientThread.call(() -> tool.handler().call(args)) : tool.handler().call(args);
            return res.toJson();
        } catch (ToolException e) {
            return ToolResult.text(e.getMessage(), true).toJson();
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            YamcMcp.LOGGER.warn("Tool {} failed", name, e);
            return ToolResult.text("Tool '" + name + "' failed: " + e, true).toJson();
        }
    }

    private static JsonObject emptyList(String key) {
        JsonObject r = new JsonObject();
        r.add(key, new JsonArray());
        return r;
    }

    private static JsonObject success(JsonElement id, JsonElement result) {
        JsonObject o = new JsonObject();
        o.addProperty("jsonrpc", "2.0");
        o.add("id", id);
        o.add("result", result);
        return o;
    }

    public static JsonObject error(JsonElement id, int code, String message) {
        JsonObject o = new JsonObject();
        o.addProperty("jsonrpc", "2.0");
        o.add("id", id == null ? JsonNull.INSTANCE : id);
        JsonObject e = new JsonObject();
        e.addProperty("code", code);
        e.addProperty("message", message);
        o.add("error", e);
        return o;
    }

    public static final class RpcError extends RuntimeException {
        final int code;

        public RpcError(int code, String message) {
            super(message);
            this.code = code;
        }
    }

}
