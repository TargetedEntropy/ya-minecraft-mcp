package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.client.Ticker;
import dev.yamc.mcp.debug.ValueHistory;
import dev.yamc.mcp.json.BlockJson;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.platform.Platform;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.IntegratedServer;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import dev.yamc.mcp.util.Source;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Following the game over time: what changes, and when something becomes true. */
final class WatchTools {
    private WatchTools() {}

    private enum Condition { BLOCK, ITEM, SCREEN }

    static void register(ToolRegistry r) {
        r.add(Tool.reading("watch").title("Watch values over time")
                .desc("Records the values of one block (x, y, z) or entity (entity_id) for a number of game ticks, and returns the values at "
                        + "the start and every change with the tick it happened on (from the start). Values: block state, saved data "
                        + "(nbt.*), and on the server a block's storage (storage.energy, storage.items[slot], storage.fluids[tank]). "
                        + "Server values need singleplayer; the client only knows what was synced to it. Narrow it down with values. "
                        + "missed_ticks says how many ticks could not be read.")
                .schema(Schema.of().integer("x", "Block X.").integer("y", "Block Y.").integer("z", "Block Z.")
                        .integer("entity_id", "Watch this entity instead of a block.")
                        .integer("ticks", "How long, in game ticks (default 100, max 2400; 20 per second).")
                        .strArray("values", "Only values whose name contains one of these, e.g. [\"energy\", \"CookTime\"].")
                        .source("auto (default: the integrated server in singleplayer, else the client), client or server."))
                .anyThread()
                .handler(WatchTools::watch));

        r.add(Tool.reading("wait_until").title("Wait until")
                .desc("Waits until a condition is true on the client, or the timeout. condition=block: the block at x, y, z is block "
                        + "and/or has properties. item: the player has at least count of item. screen: a screen is open whose class "
                        + "or title contains screen (default any; \"none\": no screen). Use wait_for_event for things that happen, like chat or damage.")
                .schema(Schema.of().enumStr("condition", "What to wait for.", true, Args.choices(Condition.class).toArray(String[]::new))
                        .integer("x", "block: X.").integer("y", "block: Y.").integer("z", "block: Z.")
                        .str("block", "block: block id, e.g. minecraft:furnace.")
                        .strArray("properties", "block: state properties, e.g. [\"lit=true\"].")
                        .str("item", "item: item id.").integer("count", "item: how many (default 1; 0 = until there are none).")
                        .str("screen", "screen: text in the screen's class or title, or none.")
                        .integer("timeout_seconds", "Default 30, max 300."))
                .anyThread()
                .handler(WatchTools::waitUntil));
    }

    // ------------------------------------------------------------------ watch

    private static final long POLL_MS = 20; // less than half a tick, so that each one is seen
    private static final int MAX_CHANGES = 500;
    /** Values of one thing larger than this are cut off. */
    private static final int MAX_VALUES = 2000;

    private record Sample(long tick, Map<String, String> values) {}

    private interface Sampler {
        Sample sample() throws Exception;
    }

    private static ToolResult watch(Args a) throws Exception {
        boolean block = a.has("x") && a.has("y") && a.has("z");
        if (block == a.has("entity_id")) throw new ToolException("Give either x, y and z, or entity_id.");
        int ticks = a.integer("ticks", 100, 1, 2400);
        List<String> wanted = a.strList("values").stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
        Predicate<String> keep = name -> wanted.isEmpty() || wanted.stream().anyMatch(name.toLowerCase(Locale.ROOT)::contains);
        Subject subject = block ? new BlockSubject(Ctx.reqPos(a)) : new EntitySubject(a.reqInt("entity_id"));
        Source source = Source.from(a);
        ResourceKey<Level> dim = ClientThread.call(() -> Ctx.level().dimension());
        boolean server = source == Source.SERVER || source == Source.AUTO && ClientThread.call(IntegratedServer::get) != null;
        Sampler sampler = server
                ? () -> IntegratedServer.inLevel(dim, l -> new Sample(l.getServer().getTickCount(), values(subject, l, keep)))
                : () -> ClientThread.call(() -> {
                    if (Ctx.level().dimension() != dim) throw new ToolException("The player changed dimension while watching.");
                    return new Sample(Ctx.level().getGameTime(), values(subject, Ctx.level(), keep));
                });

        ValueHistory history = new ValueHistory(MAX_CHANGES);
        long deadline = System.currentTimeMillis() + ticks * 150L + 10_000; // three times as long as it should take
        boolean first = true;
        while (first || history.ticks() < ticks && System.currentTimeMillis() < deadline) {
            if (!first) Thread.sleep(POLL_MS); // throws when the client cancels the call
            first = false;
            Sample s = sampler.sample();
            history.add(s.tick, s.values);
        }
        JsonObject o = history.json();
        o.addProperty("source", server ? "integrated_server" : "client");
        if (history.ticks() < ticks) o.addProperty("note", "Stopped early: the game is paused, frozen or very slow.");
        return ToolResult.json(o);
    }

    /** What is watched. Its values are read on the thread of the level. */
    private sealed interface Subject {
        void read(Level l, Predicate<String> keep, Map<String, String> out);
    }

    private record BlockSubject(BlockPos pos) implements Subject {
        @Override
        public void read(Level l, Predicate<String> keep, Map<String, String> out) {
            if (!l.isLoaded(pos)) {
                out.put("loaded", "false");
                return;
            }
            out.putAll(ValueHistory.flatten("state", BlockJson.state(l.getBlockState(pos)), keep));
            BlockEntity be = l.getBlockEntity(pos);
            if (be != null) nbt(BlockJson.tag(be), keep, out);
            if (l instanceof ServerLevel sl) storage(YamcMcp.platform().storage(sl, pos, null), keep, out);
        }
    }

    private record EntitySubject(int id) implements Subject {
        @Override
        public void read(Level l, Predicate<String> keep, Map<String, String> out) {
            Entity e = l.getEntity(id);
            out.put("exists", String.valueOf(e != null));
            if (e != null) nbt(Mc.entityTag(e), keep, out);
        }
    }

    private static Map<String, String> values(Subject subject, Level l, Predicate<String> keep) {
        Map<String, String> out = new TreeMap<>();
        subject.read(l, keep, out);
        if (out.size() <= MAX_VALUES) return out;
        throw new ToolException("This has " + out.size() + " values, too many to watch (max " + MAX_VALUES + "). Narrow it down with values.");
    }

    private static void nbt(CompoundTag tag, Predicate<String> keep, Map<String, String> out) {
        out.putAll(ValueHistory.flatten("nbt", NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, tag), keep));
    }

    private static void storage(Platform.Storage st, Predicate<String> keep, Map<String, String> out) {
        if (st.energy() != null && keep.test("storage.energy")) out.put("storage.energy", String.valueOf(st.energy().stored()));
        if (st.items() != null) {
            for (int i = 0; i < st.items().size(); i++) {
                Platform.Slot s = st.items().get(i);
                String name = "storage.items[" + i + "]";
                if (s.amount() > 0 && keep.test(name)) out.put(name, s.amount() + " " + BuiltInRegistries.ITEM.getKey(s.stack().getItem()));
            }
        }
        if (st.fluids() != null) {
            for (int i = 0; i < st.fluids().size(); i++) {
                Platform.Tank t = st.fluids().get(i);
                String name = "storage.fluids[" + i + "]";
                if (t.amount() > 0 && keep.test(name)) out.put(name, t.amount() + " " + t.fluid());
            }
        }
    }

    // ------------------------------------------------------------------ wait_until

    /** What a condition looks at now, and whether it is true. */
    private record Check(boolean met, String now) {}

    private static ToolResult waitUntil(Args a) throws Exception {
        a.reqStr("condition");
        int timeout = a.integer("timeout_seconds", 30, 1, 300);
        return ToolResult.json(Ticker.run(() -> {
            Supplier<Check> check = switch (a.choice("condition", Condition.BLOCK)) {
                case BLOCK -> blockCheck(a);
                case ITEM -> itemCheck(a);
                case SCREEN -> screenCheck(a);
            };
            long start = System.currentTimeMillis();
            return () -> {
                Check c = check.get();
                long waited = System.currentTimeMillis() - start;
                if (!c.met && waited < timeout * 1000L) return null;
                JsonObject o = new JsonObject();
                o.addProperty("met", c.met);
                o.addProperty("now", c.now);
                o.addProperty("waited_ms", waited);
                if (!c.met && Ctx.mc().isPaused()) o.addProperty("note", "The game is paused.");
                return o;
            };
        }, timeout * 1000L + 10_000));
    }

    private static Supplier<Check> blockCheck(Args a) {
        BlockPos pos = Ctx.reqPos(a);
        String id = a.has("block") ? a.reqId("block").toString() : null;
        List<String> properties = a.strList("properties");
        if (id == null && properties.isEmpty()) throw new ToolException("Give block, properties or both.");
        if (id != null && !BuiltInRegistries.BLOCK.containsKey(Args.parseId(id))) throw new ToolException("Unknown block '" + id + "'.");
        for (String p : properties) if (!p.contains("=")) throw new ToolException("Write properties as name=value, not '" + p + "'.");
        return () -> {
            if (!Ctx.level().isLoaded(pos)) return new Check(false, "not loaded");
            BlockState state = Ctx.level().getBlockState(pos);
            JsonObject json = BlockJson.state(state);
            boolean met = id == null || id.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
            Map<String, String> values = ValueHistory.flatten("", json, p -> true);
            for (String p : properties) {
                int eq = p.indexOf('=');
                met &= p.substring(eq + 1).trim().equals(values.get("properties." + p.substring(0, eq).trim()));
            }
            return new Check(met, Json.GSON.toJson(json));
        };
    }

    private static Supplier<Check> itemCheck(Args a) {
        Item item = Ctx.item(a.reqStr("item"));
        int count = a.integer("count", 1, 0, Integer.MAX_VALUE);
        return () -> {
            int has = Inventories.counts(Ctx.player().getInventory(), true).getOrDefault(item, 0);
            return new Check(count == 0 ? has == 0 : has >= count, String.valueOf(has));
        };
    }

    private static Supplier<Check> screenCheck(Args a) {
        String text = a.str("screen", "").trim().toLowerCase(Locale.ROOT);
        return () -> {
            var s = Mc.screen(Ctx.mc());
            if (s == null) return new Check(text.equals("none"), "none");
            String now = s.getClass().getName() + " \"" + s.getTitle().getString() + "\"";
            return new Check(!text.equals("none") && now.toLowerCase(Locale.ROOT).contains(text), now);
        };
    }
}
