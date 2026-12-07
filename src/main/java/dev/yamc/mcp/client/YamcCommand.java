package dev.yamc.mcp.client;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.mcp.McpHttpServer;
import dev.yamc.mcp.mcp.SseHub;
import dev.yamc.mcp.platform.Settings;
import dev.yamc.mcp.util.McClient;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** The /yamc client command: the server's status, and the commands that connect Claude Code (copied, never logged: they hold the token). */
public final class YamcCommand {
    private YamcCommand() {}

    /** The /yamc client command, for any command source type (each loader has its own client source). */
    public static <S> LiteralArgumentBuilder<S> command() {
        return LiteralArgumentBuilder.<S>literal("yamc")
                .executes(c -> status())
                .then(LiteralArgumentBuilder.<S>literal("status").executes(c -> status()))
                .then(LiteralArgumentBuilder.<S>literal("connect").then(LiteralArgumentBuilder.<S>literal("channel").executes(c -> {
                    String cmd = YamcMcp.channelCommand();
                    Minecraft.getInstance().keyboardHandler.setClipboard(cmd);
                    msg(Component.literal("[YAMC MCP] ").withStyle(ChatFormatting.AQUA)
                            .append(Component.literal("Channel (push notifications) setup copied to clipboard. Start Claude Code with --dangerously-load-development-channels server:minecraft").withStyle(ChatFormatting.WHITE)));
                    return Command.SINGLE_SUCCESS;
                })).executes(c -> {
                    String cmd = YamcMcp.connectCommand();
                    Minecraft.getInstance().keyboardHandler.setClipboard(cmd);
                    msg(Component.literal("[YAMC MCP] ").withStyle(ChatFormatting.AQUA)
                            .append(Component.literal("Claude Code setup command copied to clipboard. ").withStyle(ChatFormatting.WHITE))
                            .append(Component.literal("(hover)").withStyle(s -> s.withColor(ChatFormatting.GRAY)
                                    .withHoverEvent(McClient.showText(Component.literal(cmd)))
                                    .withClickEvent(McClient.copyToClipboard(cmd)))));
                    return Command.SINGLE_SUCCESS;
                }));
    }

    private static int status() {
        McpHttpServer s = YamcMcp.server();
        if (s == null) {
            msg(Component.literal("[YAMC MCP] not running: " + YamcMcp.startError()).withStyle(ChatFormatting.RED));
        } else {
            long ago = s.lastRequestMillis == 0 ? -1 : (System.currentTimeMillis() - s.lastRequestMillis) / 1000;
            msg(Component.literal("[YAMC MCP] " + s.url() + " | requests: " + s.requestCount.get()
                    + " | last client: " + s.lastClient + (ago >= 0 ? " (" + ago + "s ago)" : "")
                    + " | actions " + (Settings.ENABLE_ACTIONS.get() ? "on" : "off")
                    + " | push streams: " + SseHub.openStreams()).withStyle(ChatFormatting.AQUA));
        }
        return Command.SINGLE_SUCCESS;
    }

    private static void msg(Component c) {
        var p = Minecraft.getInstance().player;
        if (p != null) McClient.message(p, c, false);
    }
}
