package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.json.BlockJson;
import dev.yamc.mcp.json.StorageJson;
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
import dev.yamc.mcp.util.Paging;
import dev.yamc.mcp.util.Regs;
import dev.yamc.mcp.util.Source;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import net.minecraft.core.HolderSet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;

/** Blocks in the client level: single and batch lookups, area scans and block search. */
final class BlockTools {
    private BlockTools() {}

    static void register(ToolRegistry r) {
        r.add(Tool.reading("block_at", Tool.From.CLIENT).title("Block at position")
                .desc("Block state, properties, fluid, light, hardness and block entity at a position (client-loaded chunks only).")
                .schema(Schema.of().reqInt("x", "X").reqInt("y", "Y").reqInt("z", "Z").bool("include_nbt", "Include client-known block entity NBT (default true)."))
                .handler(a -> ToolResult.json(BlockJson.at(Ctx.level(), Ctx.reqPos(a), a.bool("include_nbt", true)))));
        r.add(Tool.reading("blocks_at", Tool.From.BOTH).title("Blocks at positions")
                .desc("Batch version of block_at: block state, fluid, light and block entity type for up to " + MAX_POSITIONS + " positions in one call. "
                        + "source=server (singleplayer only) reads the server's copy, all between the same two ticks, so that the "
                        + "values belong together: e.g. with include_storage, to check that moving items between blocks lost nothing. "
                        + "What is moving between them (in pipes, as item entities) is not counted.")
                .schema(Schema.of().reqStr("positions", "Positions as a JSON array of [x,y,z] triples or {x,y,z} objects, e.g. [[1,64,2],[3,65,4]].")
                        .source("client (default), server (singleplayer only), or auto: the server when there is one.")
                        .bool("include_nbt", "Include block entity NBT, as far as the source knows it (default false).")
                        .bool("include_storage", "With source=server: include the items, fluids and energy each block exposes without a side, "
                                + "as capabilities_at does, without empty slots (default false)."))
                .anyThread()
                .handler(BlockTools::blocksAt));
        r.add(Tool.reading("scan_area", Tool.From.CLIENT).title("Scan area")
                .desc("Scan a box of blocks (max 32768 blocks). mode=summary (default) returns counts per block id; mode=list returns every non-air block with its position. Box: x1,y1,z1..x2,y2,z2, or a cube of 'radius' around the player.")
                .schema(Box.schema(4, 15)
                        .enumStr("mode", "summary or list", false, "summary", "list")
                        .bool("include_air", "Include air in results (default false).")
                        .paging(200))
                .handler(a -> ToolResult.json(scan(a))));
        r.add(Tool.reading("find_blocks", Tool.From.BOTH).title("Find blocks")
                .desc("Search client-loaded chunks around the player for a block id or block tag (prefix '#'), nearest first. Note: servers using anti-xray may hide ores.")
                .schema(Schema.of().reqStr("block", "Block id (minecraft:diamond_ore) or tag (#minecraft:logs, #c:ores).")
                        .integer("radius_chunks", "Chunk radius (default 4, max 16).")
                        .integer("min_y", "Minimum Y (optional).").integer("max_y", "Maximum Y (optional).")
                        .integer("limit", "Max results (default 25, max 500)."))
                .handler(a -> ToolResult.json(findBlocks(a))));
    }

    private static final int MAX_POSITIONS = 256;

    private static ToolResult blocksAt(Args a) throws Exception {
        List<BlockPos> positions = positions(a);
        boolean nbt = a.bool("include_nbt", false), storage = a.bool("include_storage", false);
        if (Source.from(a, Source.CLIENT).readsServer()) {
            ResourceKey<Level> dim = ClientThread.call(() -> Ctx.level().dimension());
            return ToolResult.json(IntegratedServer.inLevel(dim, l -> {
                JsonObject o = blocks(positions, pos -> {
                    JsonObject b = BlockJson.at(l, pos, nbt);
                    if (storage && l.isLoaded(pos)) addStorage(l, pos, b);
                    return b;
                });
                o.addProperty("server_tick", l.getServer().getTickCount());
                return o;
            }));
        }
        if (storage) throw new ToolException("include_storage needs source=server (singleplayer only): the client does not know what blocks store.");
        return ToolResult.json(ClientThread.call(() -> {
            ClientLevel l = Ctx.level();
            return blocks(positions, pos -> BlockJson.at(l, pos, nbt));
        }));
    }

    private static JsonObject blocks(List<BlockPos> positions, Function<BlockPos, JsonElement> read) {
        JsonObject o = new JsonObject();
        o.addProperty("count", positions.size());
        o.add("blocks", Json.array(positions, read));
        return o;
    }

    /** One block that cannot be read must not hide the others. */
    private static void addStorage(ServerLevel l, BlockPos pos, JsonObject block) {
        try {
            block.add("storage", StorageJson.of(YamcMcp.platform().storage(l, pos, null), false, l.registryAccess()));
        } catch (Exception e) {
            block.addProperty("storage_error", e.toString());
        }
    }

    private static List<BlockPos> positions(Args a) {
        JsonElement raw = a.raw().get("positions");
        if (raw != null && raw.isJsonPrimitive()) raw = JsonParser.parseString(raw.getAsString());
        if (raw == null || !raw.isJsonArray()) throw new ToolException("positions must be a JSON array");
        JsonArray in = raw.getAsJsonArray();
        if (in.size() > MAX_POSITIONS) throw new ToolException("At most " + MAX_POSITIONS + " positions per call.");
        List<BlockPos> out = new ArrayList<>();
        for (JsonElement e : in) {
            if (e.isJsonArray() && e.getAsJsonArray().size() == 3) {
                JsonArray t = e.getAsJsonArray();
                out.add(new BlockPos(t.get(0).getAsInt(), t.get(1).getAsInt(), t.get(2).getAsInt()));
            } else if (e instanceof JsonObject t && t.has("x") && t.has("y") && t.has("z")) {
                out.add(new BlockPos(t.get("x").getAsInt(), t.get("y").getAsInt(), t.get("z").getAsInt()));
            } else throw new ToolException("Bad position: " + e);
        }
        return out;
    }

    static JsonObject scan(Args a) {
        ClientLevel l = Ctx.level();
        Box box = Box.from(a, 4, 15, 32768);
        boolean air = a.bool("include_air", false);
        boolean list = "list".equals(a.str("mode", "summary"));
        Map<String, Integer> counts = new TreeMap<>();
        List<JsonObject> blocks = new ArrayList<>();
        int unloaded = 0;
        for (BlockPos bp : box.blocks()) {
            if (!l.isLoaded(bp)) {
                unloaded++;
                continue;
            }
            BlockState s = l.getBlockState(bp);
            if (s.isAir() && !air) continue;
            if (list) {
                JsonObject b = BlockJson.state(s);
                b.addProperty("x", bp.getX());
                b.addProperty("y", bp.getY());
                b.addProperty("z", bp.getZ());
                blocks.add(b);
            } else {
                counts.merge(Regs.name(s.getBlock()), 1, Integer::sum);
            }
        }
        JsonObject o = new JsonObject();
        o.add("min", Json.pos(box.min()));
        o.add("max", Json.pos(box.max()));
        o.addProperty("volume", box.volume());
        if (unloaded > 0) o.addProperty("unloaded_blocks", unloaded);
        if (list) {
            JsonObject pg = Paging.page(blocks, a, x -> x);
            for (var e : pg.entrySet()) o.add(e.getKey(), e.getValue());
        } else {
            JsonObject c = new JsonObject();
            counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                    .forEach(e -> c.addProperty(e.getKey(), e.getValue()));
            o.add("counts", c);
        }
        return o;
    }

    static Predicate<BlockState> blockPredicate(String spec) {
        HolderSet<Block> set = Regs.holderSet(BuiltInRegistries.BLOCK, spec);
        return s -> s.is(set);
    }

    static JsonObject findBlocks(Args a) {
        ClientLevel l = Ctx.level();
        LocalPlayer p = Ctx.player();
        Predicate<BlockState> pred = blockPredicate(a.reqStr("block"));
        int rc = a.integer("radius_chunks", 4, 0, 16);
        int limit = a.integer("limit", 25, 1, 500);
        int minY = a.integer("min_y", Mc.minY(l));
        int maxY = a.integer("max_y", Mc.maxBuildHeight(l));
        BlockPos origin = p.blockPosition();
        int pcx = origin.getX() >> 4, pcz = origin.getZ() >> 4;
        record Hit(BlockPos pos, BlockState state, double d2) {}
        // Only the nearest `limit` are kept (farthest on top), so memory stays small however many match.
        PriorityQueue<Hit> nearest = new PriorityQueue<>(limit + 1, Comparator.comparingDouble(Hit::d2).reversed());
        int total = 0, chunksScanned = 0;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int cx = pcx - rc; cx <= pcx + rc; cx++) {
            for (int cz = pcz - rc; cz <= pcz + rc; cz++) {
                LevelChunk chunk = l.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                if (chunk == null) continue;
                chunksScanned++;
                LevelChunkSection[] sections = chunk.getSections();
                for (int si = 0; si < sections.length; si++) {
                    LevelChunkSection sec = sections[si];
                    if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(pred)) continue;
                    int baseY = l.getSectionYFromSectionIndex(si) << 4;
                    if (baseY + 15 < minY || baseY > maxY) continue;
                    for (int y = 0; y < 16; y++) {
                        int wy = baseY + y;
                        if (wy < minY || wy > maxY) continue;
                        for (int z = 0; z < 16; z++)
                            for (int x = 0; x < 16; x++) {
                                BlockState s = sec.getBlockState(x, y, z);
                                if (!pred.test(s)) continue;
                                total++;
                                m.set((cx << 4) + x, wy, (cz << 4) + z);
                                double d2 = m.distSqr(origin);
                                if (nearest.size() == limit && d2 >= nearest.peek().d2()) continue;
                                nearest.add(new Hit(m.immutable(), s, d2));
                                if (nearest.size() > limit) nearest.poll();
                            }
                    }
                }
            }
        }
        List<Hit> hits = new ArrayList<>(nearest);
        hits.sort(Comparator.comparingDouble(Hit::d2));
        JsonObject o = new JsonObject();
        o.addProperty("total_found", total);
        o.addProperty("chunks_scanned", chunksScanned);
        JsonArray arr = new JsonArray();
        for (Hit h : hits) {
            JsonObject b = BlockJson.state(h.state);
            b.addProperty("x", h.pos.getX());
            b.addProperty("y", h.pos.getY());
            b.addProperty("z", h.pos.getZ());
            b.addProperty("distance", Json.round(Math.sqrt(h.d2)));
            arr.add(b);
        }
        o.add("results", arr);
        return o;
    }
}
