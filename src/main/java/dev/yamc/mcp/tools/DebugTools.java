package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.debug.ModConfigs;
import dev.yamc.mcp.debug.PacketLog;
import dev.yamc.mcp.debug.SoundLog;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.util.Json;

import java.util.Locale;

/** Mod development: network traffic and mod configs. */
final class DebugTools {
    private DebugTools() {}

    private enum PacketAction { START, STOP, STATUS }

    static void register(ToolRegistry r) {
        r.add(Tool.changing("packet_log").title("Packet log")
                .desc("Records the client's network packets: start, exercise the mod, then status shows how many packets of each "
                        + "type were sent and received and the most recent ones. Mod networking appears as custom_payload with the "
                        + "payload id, so you can see whether a mod's packet is sent, arrives, or floods. Recording continues "
                        + "until stop (and across reconnects).")
                .schema(Schema.of().choice("action", "start (clears previous counts), stop, or status (default).", PacketAction.class)
                        .str("filter", "For start: only record packet types containing this text, e.g. a mod id.")
                        .bool("include_content", "For start: keep each recent packet's text form (default false).")
                        .integer("recent", "For status: how many recent packets to list (default 30, max 500)."))
                .handler(DebugTools::packetLog));

        r.add(Tool.reading("sound_log", Tool.From.CLIENT).title("Recent sounds")
                .desc("The sounds the client played most recently (up to 500 are kept), newest last: id, category, subtitle, and for sounds in the "
                        + "world their position and distance from the player. Sounds are only played within range and when the game has sound "
                        + "output: an empty list does not prove that the server sent none (see packet_log).")
                .schema(Schema.of().str("query", "Only sounds whose id or subtitle contains this.")
                        .integer("seconds", "Only sounds from the last this many seconds.")
                        .integer("limit", "Default 30, max 500."))
                .handler(DebugTools::soundLog));

        r.add(Tool.reading("mod_config", Tool.From.LOCAL).title("Mod config")
                .desc("A mod's config. configs: on NeoForge, every value of the mod's registered configs (client, common, server; "
                        + "server configs load with a world) with default, range and comment (change one with "
                        + "mod_config_set). files: the mod's own files in the "
                        + "config folder, read-only (Fabric has no shared config system, so this is all there is there). Values "
                        + "and files that may hold credentials are withheld.")
                .schema(Schema.of().reqStr("mod_id", "The mod id, e.g. mymod."))
                .handler(DebugTools::modConfig));

        r.add(Gates.action(Tool.destructive("mod_config_set")).title("Set a mod config value")
                .desc("NeoForge only. Changes one value of a mod's registered configs, as listed by mod_config (saved to its "
                        + "file; the mod is notified as for an in-game edit). YAMC MCP's own settings can only be changed by the player.")
                .schema(Schema.of().reqStr("mod_id", "The mod id, e.g. mymod.")
                        .reqStr("path", "The value's dotted path as listed by mod_config, e.g. general.maxRange.")
                        .reqStr("value", "The new value as JSON: true, 12, 0.5, \"text\", [\"a\",\"b\"]."))
                .gate(Gates.MOD_CONFIGS)
                .handler(a -> ToolResult.json(ModConfigs.set(loadedMod(a), a.reqStr("path").trim(), a.reqStr("value")))));
    }

    private static ToolResult packetLog(Args a) {
        switch (a.choice("action", PacketAction.STATUS)) {
            case START -> PacketLog.start(Ctx.connection().getConnection(), a.bool("include_content", false), a.str("filter", null));
            case STOP -> {
                var c = Ctx.mc().getConnection();
                PacketLog.stop(c == null ? null : c.getConnection());
            }
            case STATUS -> {}
        }
        return ToolResult.json(PacketLog.snapshot(a.integer("recent", 30, 0, 500)));
    }

    private static ToolResult modConfig(Args a) {
        return ToolResult.json(ModConfigs.describe(loadedMod(a)));
    }

    private static String loadedMod(Args a) {
        String mod = a.reqStr("mod_id").trim();
        if (YamcMcp.platform().mods().stream().noneMatch(m -> m.id().equals(mod)))
            throw new ToolException("No mod '" + mod + "' is loaded. See mods_list.");
        return mod;
    }

    private static ToolResult soundLog(Args a) {
        String query = a.str("query", "").trim().toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        long since = a.has("seconds") ? now - 1000L * a.integer("seconds", 0, 1, 86400) : 0;
        var eye = Ctx.mc().player == null ? null : Ctx.mc().player.getEyePosition();
        var sounds = SoundLog.recent().stream().filter(s -> s.time() >= since
                && (s.id() + " " + s.subtitle()).toLowerCase(Locale.ROOT).contains(query)).toList();
        int limit = a.integer("limit", 30, 1, 500);
        JsonObject o = new JsonObject();
        o.addProperty("total", sounds.size());
        o.add("sounds", Json.array(sounds.subList(Math.max(0, sounds.size() - limit), sounds.size()), s -> {
            JsonObject j = new JsonObject();
            j.addProperty("id", s.id().toString());
            j.addProperty("category", s.category());
            if (s.subtitle() != null) j.addProperty("subtitle", s.subtitle());
            if (s.pos() != null) {
                j.add("pos", Json.vec(s.pos()));
                if (eye != null) j.addProperty("distance", Json.round(eye.distanceTo(s.pos())));
                j.addProperty("range", s.range());
            }
            j.addProperty("ms_ago", now - s.time());
            return j;
        }));
        return ToolResult.json(o);
    }
}
