package dev.yamc.mcp.tools;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.yamc.mcp.loot.LootContexts;
import dev.yamc.mcp.loot.LootSafety;
import dev.yamc.mcp.loot.LootTally;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.IntegratedServer;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Rolling loot tables without dropping anything. */
final class LootTools {
    private LootTools() {}

    private static final int MAX_ROLLS = 100_000;
    /** Longest a batch of rolls may hold the server thread: well under a tick. */
    private static final long BATCH_NANOS = 10_000_000;
    private static final long MAX_TOTAL_MS = 30_000;

    static void register(ToolRegistry r) {
        r.add(Tool.reading("loot_simulate").title("Simulate loot")
                .desc("Singleplayer only. Rolls a loot table many times, without dropping anything, and returns for each item how often it "
                        + "came up (chance per roll), how many per roll on average, and the smallest and largest amount in one roll. This is an estimate: more rolls make "
                        + "it more exact. It rolls as the game does, so loot modifiers from mods that hook into rolling are included, but not "
                        + "changes made to drops afterwards. Rolls as the player, at the player's position. Block tables: block is broken with the item in "
                        + "the player's main hand (so its enchantments count). Entity tables: entity_id, a loaded entity, as if the player killed it. "
                        + "Tables that make treasure maps, also through other tables or item modifiers, are refused, because each roll would search the world; so are those that use something that cannot be read. Functions and loot modifiers added by mods cannot be checked for that.")
                .schema(Schema.of().reqStr("id", "Loot table id, e.g. minecraft:chests/simple_dungeon.")
                        .integer("rolls", "How many times (default 1000, max " + MAX_ROLLS + ").")
                        .integer("seed", "Random seed, to get the same result again (default random).")
                        .str("block", "Block tables: the block id (default: the block that uses this table, if there is only one).")
                        .integer("entity_id", "Entity tables: a loaded entity of that kind."))
                .gate(Gates.INTEGRATED_SERVER)
                .anyThread()
                .handler(LootTools::simulate));
    }

    /** A table and what it is rolled with. Both are only used on the server thread. */
    private record Setup(LootTable table, LootParams params) {}

    private static ToolResult simulate(Args a) throws Exception {
        ResourceLocation id = a.reqId("id");
        int rolls = a.integer("rolls", 1000, 1, MAX_ROLLS);
        long seed = a.has("seed") ? a.integer("seed", 0) : ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE);
        record Player(UUID id, ResourceKey<Level> dimension) {}
        Player player = ClientThread.call(() -> new Player(Ctx.player().getUUID(), Ctx.level().dimension()));
        Setup setup = IntegratedServer.inLevel(player.dimension, l -> {
            LootTable table = Mc.lootTable(l.getServer(), id);
            if (table == null) throw new ToolException("No loot table '" + id + "'. Use registry_entries registry=minecraft:loot_table query=...");
            String problem = LootSafety.problem(id.toString(), ref -> json(l.getServer(), ref));
            if (problem != null)
                throw new ToolException("Not simulated: " + problem + ". Rolls that search the world (treasure maps) could freeze the game. Use loot_table instead.");
            ServerPlayer p = l.getServer().getPlayerList().getPlayer(player.id);
            if (p == null) throw new ToolException("The player is not on the server.");
            return new Setup(table, LootContexts.params(table, new LootContexts.Request(id, l, p,
                    a.id("block"), a.has("entity_id") ? a.reqInt("entity_id") : null)));
        });

        RandomSource random = RandomSource.create(seed);
        LootTally tally = new LootTally();
        long deadline = System.currentTimeMillis() + MAX_TOTAL_MS;
        while (tally.rolls() < rolls && System.currentTimeMillis() < deadline) {
            IntegratedServer.call(s -> {
                long end = System.nanoTime() + BATCH_NANOS;
                do tally.add(roll(setup, random));
                while (tally.rolls() < rolls && System.nanoTime() < end);
                return true;
            });
            Thread.sleep(1); // lets the server tick, and throws when the client cancels the call
        }
        JsonObject o = new JsonObject();
        o.addProperty("id", id.toString());
        o.addProperty("seed", seed);
        tally.addTo(o);
        if (tally.rolls() < rolls) o.addProperty("note", "Stopped after " + MAX_TOTAL_MS / 1000 + " s.");
        return ToolResult.json(o);
    }

    private static Map<String, Integer> roll(Setup setup, RandomSource random) {
        Map<String, Integer> got = new HashMap<>();
        for (ItemStack s : setup.table.getRandomItems(setup.params, random))
            if (!s.isEmpty()) got.merge(BuiltInRegistries.ITEM.getKey(s.getItem()).toString(), s.getCount(), Integer::sum);
        return got;
    }

    /** The JSON of a table or item modifier, or null if there is none with this id. */
    @Nullable
    private static JsonElement json(MinecraftServer s, LootSafety.Ref ref) {
        ResourceLocation id = ResourceLocation.tryParse(ref.id());
        if (id == null) return null; // a tag, for one
        return switch (ref.kind()) {
            case TABLE -> {
                LootTable t = Mc.lootTable(s, id);
                yield t == null ? null : Json.encode(LootTable.DIRECT_CODEC, t, Mc.serverRegistries(s));
            }
            case ITEM_MODIFIER -> Mc.itemModifier(s, id);
        };
    }
}
