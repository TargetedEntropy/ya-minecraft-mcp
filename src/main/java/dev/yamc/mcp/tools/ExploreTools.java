package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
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
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CaveVines;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.PitcherCropBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Finding your way and checking on things around the player: portal links and crops. Client thread. */
final class ExploreTools {
    private ExploreTools() {}

    /** The game's own search radius for an existing portal, by the dimension searched in. */
    private static final int NETHER_SEARCH = 16, OVERWORLD_SEARCH = 128;
    /** Loading the searched area's portal records can take a while the first time. */
    private static final long PORTAL_TIMEOUT_MS = 30_000;
    /** A portal frame is at most 23 by 23 blocks. */
    private static final int MAX_PORTAL_BLOCKS = 23 * 23;

    static void register(ToolRegistry r) {
        r.add(Tool.reading("portal_link").title("Portal link")
                .desc("Where a Nether portal at a place leads: the matching coordinates in the other dimension (Overworld x, z / 8 in "
                        + "the Nether, and back), and how far the game looks there for an existing portal. In singleplayer or a LAN "
                        + "world you host it also finds the portal the game would use, and whether that one leads back to this one "
                        + "(when it does not, the two are not paired, a common surprise). Without one, the game builds a new portal "
                        + "near the matching place. Default place: the player; stand in or next to the portal.")
                .schema(Schema.of().integer("x", "X of the portal (default: the player's).").integer("y", "Y")
                        .integer("z", "Z"))
                .anyThread()
                .handler(a -> ToolResult.json(portalLink(a))));
        r.add(Tool.reading("crop_check").title("Check crops")
                .desc("Crops near the player and how grown they are: per crop, how many are ready to harvest and how many are still "
                        + "growing (by stage), and where the ready ones are, nearest first. Covers wheat-like crops (also modded ones "
                        + "built the same way), nether wart, cocoa, sweet berries, pitcher plants and glow berries. Only loaded "
                        + "chunks; light and water, which decide how fast they grow, are not checked.")
                .schema(Schema.of().integer("radius", "Blocks around the player, sideways (default 16, max 48); up and down at most 10.")
                        .str("crop", "Only this block, e.g. minecraft:wheat.")
                        .integer("limit", "Most ready positions to list (default 50, max 500)."))
                .handler(a -> ToolResult.json(cropCheck(a))));
    }

    // ------------------------------------------------------------------ portal_link

    /** Where the player asks from, read on the client thread. {@code scale}: from this game's dimension types. */
    private record Ask(ResourceKey<Level> from, ResourceKey<Level> to, Vec3 at, double scale, boolean integrated) {}

    private static JsonObject portalLink(Args a) throws Exception {
        boolean given = a.has("x") || a.has("y") || a.has("z");
        if (given && !(a.has("x") && a.has("z")))
            throw new ToolException("Give x and z of the portal (y is optional), or none for the player's position.");
        Ask ask = ClientThread.call(() -> {
            LocalPlayer p = Ctx.player();
            ClientLevel level = Ctx.level();
            ResourceKey<Level> from = level.dimension();
            ResourceKey<Level> to = from == Level.OVERWORLD ? Level.NETHER : from == Level.NETHER ? Level.OVERWORLD : null;
            if (to == null)
                throw new ToolException("Nether portals only link the Overworld and the Nether; the player is in " + Mc.id(from) + ".");
            Vec3 at = given ? Vec3.atBottomCenterOf(Ctx.posArg(a)) : p.position();
            return new Ask(from, to, at, level.dimensionType().coordinateScale() / targetScale(to), IntegratedServer.get() != null);
        });
        if (!ask.integrated()) {
            JsonObject o = link(ask, ask.scale());
            o.addProperty("note", "Which existing portal the game would use is only known in singleplayer or a LAN world you host. "
                    + "It uses the nearest portal within search_radius of the matching place (not counting height), else builds one.");
            return o;
        }
        // Loading the searched area's portal records can take a while: off the client thread, so the game keeps running.
        return IntegratedServer.call(PORTAL_TIMEOUT_MS, s -> {
            ServerLevel target = IntegratedServer.level(s, ask.to()), source = IntegratedServer.level(s, ask.from());
            double scale = DimensionType.getTeleportationScale(source.dimensionType(), target.dimensionType());
            Vec3 at = ask.at();
            JsonObject r = link(ask, scale);
            BlockPos exit = target.getWorldBorder().clampToBounds(at.x * scale, at.y, at.z * scale);
            Optional<BlockPos> portal = target.getPortalForcer().findClosestPortalPosition(exit, ask.to() == Level.NETHER, target.getWorldBorder());
            if (portal.isEmpty()) {
                r.addProperty("existing_portal", false);
                r.addProperty("note", "No portal within search_radius of the matching place: going through builds a new one near it.");
                return r;
            }
            BlockPos q = portal.get();
            r.addProperty("existing_portal", true);
            r.add("uses", place(ask.to(), q));
            r.addProperty("distance_from_match", Json.round(Math.sqrt(q.distSqr(exit))));
            // Coming back through that portal: the same search, the other way.
            Set<BlockPos> ours = portalAt(source, BlockPos.containing(at));
            BlockPos back = source.getWorldBorder().clampToBounds((q.getX() + 0.5) / scale, q.getY(), (q.getZ() + 0.5) / scale);
            Optional<BlockPos> returns = source.getPortalForcer().findClosestPortalPosition(back, ask.from() == Level.NETHER, source.getWorldBorder());
            if (returns.isPresent()) r.add("comes_back_to", place(ask.from(), returns.get()));
            if (ours.isEmpty()) r.addProperty("note", "There is no portal at the given place, so whether they are paired is not known.");
            else r.addProperty("leads_back_here", returns.isPresent() && ours.contains(returns.get()));
            return r;
        });
    }

    /** The place asked about, the matching place in the other dimension, and how far the game looks there. */
    private static JsonObject link(Ask ask, double scale) {
        JsonObject o = new JsonObject();
        o.add("from", place(ask.from(), BlockPos.containing(ask.at())));
        o.add("to", place(ask.to(), BlockPos.containing(ask.at().x * scale, ask.at().y, ask.at().z * scale)));
        o.addProperty("search_radius", ask.to() == Level.NETHER ? NETHER_SEARCH : OVERWORLD_SEARCH);
        return o;
    }

    /** The coordinate scale of the target dimension (1 for the Overworld, 8 for the Nether, unless a pack changes them). */
    private static double targetScale(ResourceKey<Level> to) {
        ResourceKey<DimensionType> type = to == Level.NETHER ? BuiltinDimensionTypes.NETHER : BuiltinDimensionTypes.OVERWORLD;
        DimensionType t = Mc.value(Mc.registryOrThrow(Ctx.regs(), Registries.DIMENSION_TYPE), Mc.id(type));
        if (t == null) throw new ToolException("The dimension type " + Mc.id(type) + " is not known to this game.");
        return t.coordinateScale();
    }

    /** The portal blocks of the portal at a place (a portal block within 2 blocks of it, and all joined to it), or none. */
    private static Set<BlockPos> portalAt(ServerLevel level, BlockPos at) {
        Set<BlockPos> seen = new HashSet<>();
        BlockPos start = BlockPos.betweenClosedStream(at.offset(-2, -2, -2), at.offset(2, 2, 2))
                .filter(b -> level.getBlockState(b).is(Blocks.NETHER_PORTAL)).map(BlockPos::immutable)
                .min(Comparator.comparingDouble(b -> b.distSqr(at))).orElse(null);
        if (start == null) return seen;
        ArrayDeque<BlockPos> todo = new ArrayDeque<>(List.of(start));
        seen.add(start);
        while (!todo.isEmpty() && seen.size() < MAX_PORTAL_BLOCKS) {
            BlockPos b = todo.poll();
            for (Direction d : Direction.values()) {
                BlockPos n = b.relative(d);
                if (!seen.contains(n) && level.getBlockState(n).is(Blocks.NETHER_PORTAL)) {
                    seen.add(n);
                    todo.add(n);
                }
            }
        }
        return seen;
    }

    private static JsonObject place(ResourceKey<Level> dimension, BlockPos pos) {
        JsonObject o = Json.pos(pos);
        o.addProperty("dimension", Mc.id(dimension).toString());
        return o;
    }

    // ------------------------------------------------------------------ crop_check

    /** How far a crop has grown. {@code ready}: worth harvesting now (sweet berries before they are fully grown). */
    private record Growth(int stage, int max, boolean ready) {}

    private record Found(BlockPos pos, double distance) {}

    private static JsonObject cropCheck(Args a) {
        LocalPlayer p = Ctx.player();
        ClientLevel level = Ctx.level();
        int radius = a.integer("radius", 16, 1, 48), up = Math.min(radius, 10), limit = a.integer("limit", 50, 1, 500);
        String only = a.has("crop") ? cropFilter(a.str("crop", "")) : null;
        BlockPos c = p.blockPosition();
        Map<String, int[]> stagesById = new TreeMap<>();  // per crop: [ready, stage 0, stage 1, ...]
        Map<String, Integer> maxById = new TreeMap<>();
        List<Found> ready = new ArrayList<>();
        Map<String, List<Found>> readyById = new TreeMap<>();
        boolean unloaded = false;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = c.getX() - radius; x <= c.getX() + radius; x++)
            for (int z = c.getZ() - radius; z <= c.getZ() + radius; z++) {
                if (!level.hasChunkAt(pos.set(x, c.getY(), z))) {
                    unloaded = true;
                    continue;
                }
                for (int y = Math.max(Mc.minY(level), c.getY() - up); y <= Math.min(Mc.maxBuildHeight(level) - 1, c.getY() + up); y++) {
                    BlockState st = level.getBlockState(pos.set(x, y, z));
                    Growth g = growth(st);
                    if (g == null) continue;
                    String id = BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString();
                    if (only != null && !only.equals(id)) continue;
                    int[] counts = stagesById.computeIfAbsent(id, k -> new int[g.max() + 2]);
                    maxById.put(id, g.max());
                    if (g.stage() + 1 < counts.length) counts[g.stage() + 1]++;
                    if (g.ready()) {
                        counts[0]++;
                        Found f = new Found(pos.immutable(), Math.sqrt(pos.distToCenterSqr(p.position())));
                        ready.add(f);
                        readyById.computeIfAbsent(id, k -> new ArrayList<>()).add(f);
                    }
                }
            }
        JsonObject o = new JsonObject();
        o.addProperty("radius", radius);
        JsonArray crops = new JsonArray();
        stagesById.forEach((id, counts) -> {
            JsonObject j = new JsonObject();
            j.addProperty("crop", id);
            int total = 0;
            JsonObject stages = new JsonObject();
            for (int s = 1; s < counts.length; s++) {
                total += counts[s];
                if (counts[s] > 0) stages.addProperty(String.valueOf(s - 1), counts[s]);
            }
            j.addProperty("total", total);
            j.addProperty("ready", counts[0]);
            j.addProperty("max_stage", maxById.get(id));
            j.add("by_stage", stages);
            readyById.getOrDefault(id, List.of()).stream().min(Comparator.comparingDouble(Found::distance))
                    .ifPresent(f -> j.add("nearest_ready", Json.pos(f.pos())));
            crops.add(j);
        });
        o.add("crops", crops);
        ready.sort(Comparator.comparingDouble(Found::distance));
        JsonArray list = new JsonArray();
        for (Found f : ready.subList(0, Math.min(limit, ready.size()))) {
            JsonObject j = Json.pos(f.pos());
            j.addProperty("crop", BuiltInRegistries.BLOCK.getKey(level.getBlockState(f.pos()).getBlock()).toString());
            j.addProperty("distance", Json.round(f.distance()));
            list.add(j);
        }
        o.add("ready", list);
        if (ready.size() > limit) o.addProperty("ready_not_listed", ready.size() - limit);
        if (unloaded) o.addProperty("note", "Part of the area is not loaded, so crops there are not counted.");
        return o;
    }

    /** The crop argument as a block id; refused when it is no block, or not a crop this tool knows. */
    private static String cropFilter(String arg) {
        var id = Args.parseId(arg);
        var block = Mc.value(BuiltInRegistries.BLOCK, id);
        if (block == null || block == Blocks.AIR && !id.getPath().equals("air"))
            throw new ToolException("Unknown block '" + id + "' (crops are blocks: minecraft:carrots, not the item minecraft:carrot).");
        if (growth(block.defaultBlockState()) == null)
            throw new ToolException(id + " is not a crop this tool knows (wheat-like crops, nether wart, cocoa, sweet berries, "
                    + "pitcher plants and glow berries).");
        return id.toString();
    }

    /** How far a block has grown, if it is a crop this tool knows; null otherwise. */
    private static @Nullable Growth growth(BlockState st) {
        if (st.getBlock() instanceof CropBlock crop)
            return new Growth(crop.getAge(st), crop.getMaxAge(), crop.isMaxAge(st));
        if (st.getBlock() instanceof NetherWartBlock) return stage(st.getValue(NetherWartBlock.AGE), NetherWartBlock.MAX_AGE);
        if (st.getBlock() instanceof CocoaBlock) return stage(st.getValue(CocoaBlock.AGE), CocoaBlock.MAX_AGE);
        if (st.getBlock() instanceof SweetBerryBushBlock) {
            int age = st.getValue(SweetBerryBushBlock.AGE);
            return new Growth(age, SweetBerryBushBlock.MAX_AGE, age >= 2);  // berries from stage 2 on
        }
        if (st.getBlock() instanceof PitcherCropBlock) {
            if (st.getValue(PitcherCropBlock.HALF) != DoubleBlockHalf.LOWER) return null;  // count each plant once
            return stage(st.getValue(PitcherCropBlock.AGE), PitcherCropBlock.MAX_AGE);
        }
        if (st.getBlock() instanceof CaveVines) {
            boolean berries = CaveVines.hasGlowBerries(st);
            return new Growth(berries ? 1 : 0, 1, berries);
        }
        return null;
    }

    private static Growth stage(int stage, int max) {
        return new Growth(stage, max, stage >= max);
    }
}
