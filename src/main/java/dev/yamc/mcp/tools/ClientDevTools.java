package dev.yamc.mcp.tools;

import dev.yamc.mcp.util.McClient;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.client.Ticker;
import dev.yamc.mcp.debug.Mixins;
import dev.yamc.mcp.debug.Perf;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import net.minecraft.client.KeyMapping;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Mod development on the client: key bindings, performance and mixins. */
final class ClientDevTools {
    private ClientDevTools() {}

    static void register(ToolRegistry r) {
        r.add(Tool.reading("keybinds").title("Key bindings")
                .desc("Every key binding (vanilla and mods): its name (translation key, e.g. key.mymod.open), category, bound "
                        + "key and display name. Filter with query. Press one with key_press.")
                .schema(Schema.of().str("query", "Case-insensitive substring of the name, display name, category or key."))
                .handler(ClientDevTools::keybinds));

        r.add(Gates.action(Tool.destructive("key_press")).title("Press a key binding")
                .desc("Presses a key binding by name (from keybinds) as if the player pressed its key: held down for the given "
                        + "ticks and counted as one click, so mods that poll consumeClick() or isDown() react. Works without the "
                        + "key being bound. A key that the player set to toggle is held too, and then put back as it was. The game must be in a world with no screen open for most bindings to act.")
                .schema(Schema.of().reqStr("name", "The binding's name, e.g. key.jump or key.mymod.open.")
                        .integer("ticks", "How long to hold it, in ticks (default 1, max 200)."))
                .anyThread()
                .handler(ClientDevTools::keyPress));

        r.add(Tool.reading("perf").title("Performance")
                .desc("Client and (singleplayer) server performance: FPS, memory, server tick time (average, worst of the last "
                        + "100 ticks), tick rate, loaded chunks, and entity and ticking block entity counts by type and by mod, "
                        + "busiest first, to find what a mod adds that costs time.")
                .schema(Schema.of().integer("top", "How many types to list per count (default 15, max 100)."))
                .anyThread()
                .handler(a -> ToolResult.json(Perf.snapshot(a.integer("top", 15, 1, 100)))));

        r.add(Tool.reading("mixins").title("Mixins")
                .desc("Mixin configs loaded in the game (every mod's), with their package, priority and how many classes they "
                        + "target; filter with config. With target (a class name), the mixins actually applied to that class "
                        + "and the configs that declare it as a target, to find out why a mixin did not apply. Classes are only "
                        + "transformed when first loaded.")
                .schema(Schema.of().str("config", "Case-insensitive substring of the config name, e.g. a mod id.")
                        .str("target", "Fully qualified class, e.g. net.minecraft.client.Minecraft."))
                .anyThread()
                .handler(a -> ToolResult.json(a.has("target") ? Mixins.target(a.reqStr("target").trim()) : Mixins.configs(a.str("config", null)))));
    }

    // ------------------------------------------------------------------ key bindings

    private static ToolResult keybinds(Args a) {
        String q = a.str("query", "").trim().toLowerCase(Locale.ROOT);
        JsonArray out = new JsonArray();
        for (KeyMapping k : Ctx.mc().options.keyMappings) {
            String display = net.minecraft.network.chat.Component.translatable(k.getName()).getString();
            String category = McClient.keyCategory(k);
            String key = k.getTranslatedKeyMessage().getString();
            if (!q.isEmpty() && Arrays.stream(new String[]{k.getName(), display, category, key, k.saveString()})
                    .noneMatch(s -> s.toLowerCase(Locale.ROOT).contains(q))) continue;
            JsonObject o = new JsonObject();
            o.addProperty("name", k.getName());
            o.addProperty("display_name", display);
            o.addProperty("category", category);
            o.addProperty("key", k.isUnbound() ? "unbound" : key);
            o.addProperty("key_id", k.saveString());
            if (k.isDown()) o.addProperty("down", true);
            out.add(o);
        }
        JsonObject o = new JsonObject();
        o.addProperty("count", out.size());
        o.add("keybinds", out);
        return ToolResult.json(o);
    }

    private static ToolResult keyPress(Args a) throws Exception {
        String name = a.reqStr("name").trim();
        int ticks = a.integer("ticks", 1, 1, 200);
        return Ticker.run(() -> {
            KeyMapping k = Arrays.stream(Ctx.mc().options.keyMappings).filter(m -> m.getName().equals(name)).findFirst()
                    .orElseThrow(() -> new ToolException("No key binding '" + name + "'. List them with keybinds."));
            k.clickCount++;
            HeldKeys held = HeldKeys.hold(List.of(k));
            return new Ticker.Job<ToolResult>() {
                int left = ticks;

                @Override
                public ToolResult step() {
                    if (--left > 0) {
                        held.press();
                        return null;
                    }
                    JsonObject o = new JsonObject();
                    o.addProperty("pressed", name);
                    o.addProperty("ticks", ticks);
                    o.addProperty("unconsumed_clicks", k.clickCount);
                    return ToolResult.json(o);
                }

                @Override
                public void end(boolean completed) {
                    held.close();
                }
            };
        }, ticks * 50L + 15_000);
    }
}
