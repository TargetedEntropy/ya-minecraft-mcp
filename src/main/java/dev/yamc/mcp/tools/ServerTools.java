package dev.yamc.mcp.tools;

import dev.yamc.mcp.util.Mc;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.datafixers.util.Pair;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.IntegratedServer;
import dev.yamc.mcp.util.Regs;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.storage.loot.LootTable;
import org.jetbrains.annotations.Nullable;

import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;

/** Tools that need the integrated (singleplayer / LAN host) server. */
final class ServerTools {
    private ServerTools() {}

    static void register(ToolRegistry r) {
        r.add(Tool.reading("loot_table").title("Loot table")
                .desc("Singleplayer only. A loot table (blocks/..., entities/..., chests/..., gameplay/...) with a flattened list of possible item drops and tag drops, plus the full table JSON. Find ids with registry_entries registry=minecraft:loot_table.")
                .schema(Schema.of().reqStr("id", "Loot table id, e.g. minecraft:chests/simple_dungeon or minecraft:blocks/diamond_ore.")
                        .bool("include_raw", "Include full table JSON (default true)."))
                .gate(Gates.INTEGRATED_SERVER)
                .handler(a -> ToolResult.json(lootTable(a))));

        r.add(Tool.reading("structure_info").title("Structure info")
                .desc("Singleplayer only. A structure's biomes it can generate in, generation step, the structure sets that place it (spacing/separation/salt) and the full JSON.")
                .schema(Schema.of().reqStr("id", "Structure id, e.g. minecraft:village_plains or minecraft:ancient_city.")
                        .bool("include_raw", "Include full structure JSON (default false)."))
                .gate(Gates.INTEGRATED_SERVER)
                .handler(a -> ToolResult.json(structureInfo(a))));

        r.add(Tool.reading("locate_structure").title("Locate structure")
                .desc("Singleplayer only (like /locate structure). Finds a nearby structure (id or #tag) around the player or given x/z in the player's current dimension. Like /locate, it searches outward over each structure's placement grid and stops at the first ring with a match, so a closer one may exist, and a match can lie beyond the radius (see within_radius). Runs on the server thread: the game pauses during a long search, so use a small radius for rare structures. The returned Y is approximate.")
                .schema(Schema.of().reqStr("structure", "Structure id or #tag, e.g. minecraft:stronghold, #minecraft:village.")
                        .integer("x", "Search origin X (default player).").integer("z", "Search origin Z (default player).")
                        .integer("radius_chunks", "Search radius in chunks (default 1000, max 4000). search_limit_chunks in the result is how far a search that finds nothing covers: less than the radius for densely placed structures. When searching several structures, those on a wider grid are searched farther. Structures placed in rings around the world origin (strongholds) ignore the radius, and a search for only those has no search_limit_chunks."))
                .gate(Gates.INTEGRATED_SERVER).gate(Gates.LOCATE).anyThread()
                .handler(ServerTools::locateStructure));

        r.add(Tool.reading("locate_biome").title("Locate biome")
                .desc("Singleplayer only (like /locate biome). Nearest biome (id or #tag) in the player's current dimension.")
                .schema(Schema.of().reqStr("biome", "Biome id or #tag, e.g. minecraft:cherry_grove, #minecraft:is_ocean.")
                        .integer("x", "Origin X (default player).").integer("z", "Origin Z (default player).")
                        .integer("radius", "Search radius in blocks (default 6400, max 12800)."))
                .gate(Gates.INTEGRATED_SERVER).gate(Gates.LOCATE).anyThread()
                .handler(ServerTools::locateBiome));
    }

    static JsonObject lootTable(Args a) {
        MinecraftServer s = IntegratedServer.require();
        ResourceLocation id = a.reqId("id");
        RegistryAccess access = Mc.serverRegistries(s);
        LootTable t = Mc.lootTable(s, id);
        if (t == null) throw new ToolException("No loot table '" + id + "'. Use registry_entries registry=minecraft:loot_table query=...");
        JsonElement raw = Json.encode(LootTable.DIRECT_CODEC, t, access);
        Set<String> items = new TreeSet<>(), tags = new TreeSet<>(), refs = new TreeSet<>();
        walk(raw, items, tags, refs);
        JsonObject o = new JsonObject();
        o.addProperty("id", id.toString());
        if (raw.isJsonObject() && raw.getAsJsonObject().has("pools")) o.addProperty("pools", raw.getAsJsonObject().getAsJsonArray("pools").size());
        o.add("possible_items", Json.strings(items));
        if (!tags.isEmpty()) o.add("possible_tags", Json.strings(tags));
        if (!refs.isEmpty()) o.add("nested_loot_tables", Json.strings(refs));
        if (a.bool("include_raw", true)) o.add("table", raw);
        return o;
    }

    private static void walk(JsonElement e, Set<String> items, Set<String> tags, Set<String> refs) {
        if (e == null) return;
        if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) walk(x, items, tags, refs);
        } else if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("type") && o.get("type").isJsonPrimitive() && o.has("name") && o.get("name").isJsonPrimitive()) {
                String type = o.get("type").getAsString(), name = o.get("name").getAsString();
                switch (type) {
                    case "minecraft:item" -> items.add(name);
                    case "minecraft:tag" -> tags.add("#" + name);
                    case "minecraft:loot_table" -> refs.add(name);
                    default -> {}
                }
            }
            if (o.has("type") && "minecraft:loot_table".equals(o.get("type").getAsString()) && o.has("value") && o.get("value").isJsonPrimitive())
                refs.add(o.get("value").getAsString());
            for (var en : o.entrySet()) walk(en.getValue(), items, tags, refs);
        }
    }

    static JsonObject structureInfo(Args a) {
        MinecraftServer s = IntegratedServer.require();
        ResourceLocation id = a.reqId("id");
        RegistryAccess access = s.registryAccess();
        Registry<Structure> reg = Mc.registryOrThrow(access, Registries.STRUCTURE);
        Structure st = Mc.value(reg, id);
        if (st == null) throw new ToolException("No structure '" + id + "'. Use registry_entries registry=minecraft:worldgen/structure.");
        JsonObject o = new JsonObject();
        o.addProperty("id", id.toString());
        o.addProperty("step", st.step().getSerializedName());
        o.addProperty("terrain_adaptation", st.terrainAdaptation().getSerializedName());
        JsonArray biomes = new JsonArray();
        st.biomes().stream().map(Holder::getRegisteredName).sorted().forEach(biomes::add);
        o.add("biomes", biomes);
        st.biomes().unwrapKey().ifPresent(tag -> o.addProperty("biome_tag", "#" + tag.location()));
        JsonArray sets = new JsonArray();
        Registry<StructureSet> setReg = Mc.registryOrThrow(access, Registries.STRUCTURE_SET);
        for (var e : setReg.entrySet()) {
            StructureSet set = e.getValue();
            boolean contains = set.structures().stream().anyMatch(se -> se.structure().is(id));
            if (!contains) continue;
            JsonObject so = new JsonObject();
            so.addProperty("id", Mc.id(e.getKey()).toString());
            so.add("placement", Json.encode(StructurePlacement.CODEC, set.placement(), access));
            JsonArray members = new JsonArray();
            for (var se : set.structures()) {
                JsonObject m = new JsonObject();
                m.addProperty("structure", se.structure().getRegisteredName());
                m.addProperty("weight", se.weight());
                members.add(m);
            }
            so.add("structures", members);
            sets.add(so);
        }
        o.add("structure_sets", sets);
        JsonArray tagsArr = new JsonArray();
        Mc.holder(reg, id).ifPresent(h -> h.tags().map(t -> "#" + t.location()).sorted().forEach(tagsArr::add));
        o.add("tags", tagsArr);
        if (a.bool("include_raw", false)) o.add("raw", Json.encode(Structure.DIRECT_CODEC, st, access));
        return o;
    }

    /**
     * @param hit         the found position and the matched entry, or null
     * @param limitChunks how far the search goes before giving up, in chunks; empty if it is not a search over placement grids
     */
    private record SearchResult(@Nullable Pair<BlockPos, ? extends Holder<?>> hit, OptionalInt limitChunks) {}

    /** Parses its arguments against the server registries and searches; runs on the server thread. */
    private interface Search {
        SearchResult run(ServerLevel level, BlockPos origin);
    }

    /** Runs a locate search on the integrated server around the player (or x/z) in the player's dimension. */
    private static ToolResult locate(Args a, String foundKey, int radiusBlocks, Search search) throws Exception {
        record Origin(ResourceKey<Level> dim, BlockPos pos) {}
        Origin org = ClientThread.call(() -> {
            var p = Ctx.player();
            BlockPos b = p.blockPosition();
            return new Origin(p.level().dimension(), new BlockPos(a.integer("x", b.getX()), b.getY(), a.integer("z", b.getZ())));
        });
        return ToolResult.json(IntegratedServer.inLevel(org.dim(), 90_000, lvl -> {
            long t0 = System.currentTimeMillis();
            SearchResult result = search.run(lvl, org.pos());
            var hit = result.hit();
            JsonObject o = new JsonObject();
            o.addProperty("found", hit != null);
            o.addProperty("dimension", Mc.id(org.dim()).toString());
            o.add("origin", Json.pos(org.pos()));
            result.limitChunks().ifPresent(chunks -> o.addProperty("search_limit_chunks", chunks));
            if (hit != null) {
                o.addProperty(foundKey, hit.getSecond().getRegisteredName());
                o.add("pos", Json.pos(hit.getFirst()));
                double dx = hit.getFirst().getX() - org.pos().getX(), dz = hit.getFirst().getZ() - org.pos().getZ();
                double distance = Math.sqrt(dx * dx + dz * dz);
                o.addProperty("horizontal_distance", Math.round(distance));
                o.addProperty("within_radius", distance <= radiusBlocks);
            }
            o.addProperty("search_ms", System.currentTimeMillis() - t0);
            return o;
        }));
    }

    /** What /locate searches. Candidates grow with the square of it, and the search blocks the server thread. */
    private static final int MAX_GRID_STEPS = 100;

    static ToolResult locateStructure(Args a) throws Exception {
        String spec = a.reqStr("structure");
        int radius = a.integer("radius_chunks", 1000, 1, 4000);
        return locate(a, "structure", radius * 16, (level, origin) -> {
            HolderSet<Structure> set = Regs.holderSet(Mc.registryOrThrow(level.registryAccess(), Registries.STRUCTURE), spec);
            // The game's radius counts steps of each structure's placement grid, not chunks, and is the same number of steps
            // for all of them: enough for the densest grid to cover the radius. Without a grid (strongholds) it is unused.
            OptionalInt spacing = gridSpacing(level, set);
            int steps = spacing.isPresent() ? Math.min(MAX_GRID_STEPS, Mth.positiveCeilDiv(radius, spacing.getAsInt())) : 0;
            var hit = level.getChunkSource().getGenerator().findNearestMapStructure(level, set, origin, steps, false);
            return new SearchResult(hit, spacing.isPresent() ? OptionalInt.of(Math.min(radius, steps * spacing.getAsInt())) : spacing);
        });
    }

    /** The smallest placement grid spacing of the structures, in chunks; empty if none is placed on a grid. */
    private static OptionalInt gridSpacing(ServerLevel level, HolderSet<Structure> structures) {
        var state = level.getChunkSource().getGeneratorState();
        return structures.stream().flatMap(s -> state.getPlacementsForStructure(s).stream())
                .filter(RandomSpreadStructurePlacement.class::isInstance)
                .mapToInt(p -> ((RandomSpreadStructurePlacement) p).spacing())
                .min();
    }

    static ToolResult locateBiome(Args a) throws Exception {
        String spec = a.reqStr("biome");
        int radius = a.integer("radius", 6400, 64, 12800);
        return locate(a, "biome", radius, (level, origin) -> {
            HolderSet<Biome> set = Regs.holderSet(Mc.registryOrThrow(level.registryAccess(), Registries.BIOME), spec);
            return new SearchResult(level.findClosestBiome3d(set::contains, origin, radius, 32, 64), OptionalInt.empty());
        });
    }
}
