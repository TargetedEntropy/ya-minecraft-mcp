package dev.yamc.mcp;

import dev.yamc.mcp.mcp.McpHttpServer;
import dev.yamc.mcp.mcp.McpProtocol;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.platform.Platform;
import dev.yamc.mcp.platform.Settings;
import dev.yamc.mcp.util.AtomicFiles;
import dev.yamc.mcp.push.PushNotifier;
import dev.yamc.mcp.tools.Tools;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HexFormat;

/** The loader-independent mod: lifecycle and the MCP server. The /yamc command is {@link dev.yamc.mcp.client.YamcCommand}. */
public final class YamcMcp {
    public static final String MOD_ID = "yamcmcp";
    public static final Logger LOGGER = LoggerFactory.getLogger("yamcmcp");
    public static String VERSION = "dev";

    private static Platform platform;
    private static volatile McpHttpServer server;
    /** In the config folder; both hold the token. */
    private static final String TOKEN_FILE = "yamcmcp-token.txt", CONNECT_FILE = "yamcmcp-connect.txt";
    private static volatile String token;
    private static volatile String startError;

    private YamcMcp() {}

    /** Called once by the loader entrypoint, before any other hook. */
    public static void init(Platform p, String version) {
        platform = p;
        VERSION = version;
        dev.yamc.mcp.debug.LogCapture.install();
        PushNotifier.install();
    }

    public static Platform platform() {
        return platform;
    }

    /** The running server, or null if it is not running (see {@link #startError}). */
    @Nullable
    public static McpHttpServer server() {
        return server;
    }

    /** Why the server did not start, or null. */
    @Nullable
    public static String startError() {
        return startError;
    }

    /** Starts the MCP server; called on the client thread once the game is set up. */
    public static void startServer() {
        try {
            token = Settings.REQUIRE_TOKEN.get() ? loadOrCreateToken() : null;
            ToolRegistry registry = Tools.createRegistry();
            McpProtocol protocol = new McpProtocol(registry, Tools::instructions);
            server = new McpHttpServer(protocol, Settings.BIND_ADDRESS.get(), Settings.PORT.get(), token);
            server.start();
            LOGGER.info("YAMC MCP server listening on {} with {} tools", server.url(), registry.all().size());
            String connect = "# Plain HTTP (tools only, poll events):" + System.lineSeparator() + connectCommand() + System.lineSeparator()
                    + System.lineSeparator() + "# Channel mode (tools + pushed events):" + System.lineSeparator() + channelCommand() + System.lineSeparator();
            AtomicFiles.write(platform.configDir().resolve(CONNECT_FILE), out -> out.write(connect.getBytes(StandardCharsets.UTF_8)));
            // Never log the command itself: it holds the token, and people share their logs.
            LOGGER.info("To connect Claude Code, run /yamc connect in game or see {} in the config folder", CONNECT_FILE);
        } catch (Exception e) {
            startError = e.toString();
            LOGGER.error("Failed to start YAMC MCP server", e);
        }
    }

    private static String loadOrCreateToken() throws Exception {
        Path p = platform.configDir().resolve(TOKEN_FILE);
        if (Files.exists(p)) {
            String t = Files.readString(p, StandardCharsets.UTF_8).trim();
            if (!t.isEmpty()) return t;
        }
        byte[] b = new byte[24];
        new SecureRandom().nextBytes(b);
        String t = HexFormat.of().formatHex(b);
        AtomicFiles.write(p, out -> out.write(t.getBytes(StandardCharsets.UTF_8)));
        return t;
    }

    private static String url() {
        McpHttpServer s = server;
        return s != null ? s.url() : "http://127.0.0.1:" + Settings.PORT.get() + "/mcp";
    }

    public static String connectCommand() {
        String cmd = "claude mcp add --transport http minecraft " + url();
        if (token != null) cmd += " --header \"Authorization: Bearer " + token + "\"";
        return cmd;
    }

    /** Claude Code command using the stdio bridge so the server is loaded as a channel (push notifications). */
    public static String channelCommand() {
        Path modJar = platform.modJar();
        String jar = modJar != null ? modJar.toAbsolutePath().toString() : "<path to yamcmcp.jar>";
        String cmd = "claude mcp add minecraft -- java -cp \"" + jar + "\" dev.yamc.mcp.bridge.StdioBridge --url " + url();
        if (token != null) cmd += " --token-file \"" + platform.configDir().resolve(TOKEN_FILE).toAbsolutePath() + "\"";
        return cmd + "\n# then start Claude Code with: claude --dangerously-load-development-channels server:minecraft";
    }

    public static void stopServer() {
        if (server != null) server.stop();
    }
}
