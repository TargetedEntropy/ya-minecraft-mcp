package dev.yamc.mcp.tools;

import dev.yamc.mcp.util.Regs;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.building.Comparison;
import dev.yamc.mcp.building.Region;
import dev.yamc.mcp.building.RegionStore;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Paging;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Saving areas, comparing them with the world, and working out what they are built of. */
final class RegionTools {
    private RegionTools() {}

    private static final int MAX_VOLUME = 262_144; // 64 x 64 x 64

    static void register(ToolRegistry r) {
        r.add(Tool.destructive("region_save").title("Save a region")
                .desc("Saves the blocks of a box (max " + MAX_VOLUME + " blocks, all loaded) under a name, replacing any region with that name, for "
                        + "region_compare and build_materials. Keeps every block's state, but not what is stored in blocks (chest contents, sign "
                        + "text) and no entities: it is not a backup. Saved in <game dir>/yamcmcp-regions.")
                .schema(Box.schema(8, 31).reqStr("name", "The region's name (1-64 letters, digits, _ - ., not starting with a dot)."))
                .anyThread()
                .handler(RegionTools::save));

        r.add(Tool.reading("region_compare", Tool.From.CLIENT).title("Compare with a saved region")
                .desc("Compares a saved region with the world now: counts and positions of blocks that are missing (now air), wrong (another "
                        + "block or state) or extra (was air). Give x, y, z to compare it with a copy somewhere else (not turned). Blocks in chunks that "
                        + "are not loaded are only counted (unloaded).")
                .schema(target().bool("ids_only", "Ignore block states such as facing (default false).")
                        .choice("only", "List only this kind.", Region.Difference.class)
                        .paging(100))
                .anyThread()
                .handler(RegionTools::compare));

        r.add(Tool.reading("build_materials", Tool.From.CLIENT).title("Materials for a region")
                .desc("The items needed to build a saved region, how many the player has and how many are missing (missing ones can go to craft_plan). "
                        + "Estimated from the blocks' usual items: it counts doors, beds and tall plants once, and double slabs and stacked candles as several. Blocks "
                        + "without an item (water, fire, portals) are listed in no_item. With only_remaining, blocks already placed are left out.")
                .schema(target().bool("only_remaining", "Only count blocks that are missing or a different block now (default false).")
                        .bool("use_inventory", "Compare with the player's inventory (default true)."))
                .anyThread()
                .handler(RegionTools::materials));

        r.add(Gates.action(Tool.destructive("build")).title("Build a saved region")
                .desc("Places the blocks of a saved region (region_save) that are missing, from the player's inventory: lowest first, each "
                        + "against a block that is already there, walking to those out of reach (like go_to). Give x, y, z to build a copy "
                        + "somewhere else (not turned). It breaks nothing, so blocks in the way stay (not_placed.in_the_way), and it places "
                        + "blocks as the game does for where the player stands, so stairs, logs and the like may face another way "
                        + "(other_state; see region_compare). It does not climb or build scaffolding: blocks too high stay not_reached. "
                        + "missing_items says what to bring (build_materials shows it beforehand). Meant for small builds, such as a "
                        + "portal frame or a wall." + TaskTools.STOPS)
                .schema(BUILD.addTo(target().integer("max_blocks", "Place at most this many blocks (default 64, max " + BuildTask.MAX_BLOCKS + ").")))
                .anyThread()
                .handler(a -> BUILD.run(a, () -> {
                    Region region = store().load(a.reqStr("name"));
                    BlockPos origin = a.has("x") || a.has("y") || a.has("z") ? Ctx.reqPos(a) : null;
                    int max = a.integer("max_blocks", 64, 1, BuildTask.MAX_BLOCKS);
                    return guard -> new BuildTask(guard, region, origin, max);
                })));
    }

    private static final TaskTools.Timeout BUILD = new TaskTools.Timeout(120, 500);

    private static Schema target() {
        return Schema.of().reqStr("name", "The saved region's name.")
                .integer("x", "Lowest X to use instead of where it was saved (with y and z).").integer("y", "Lowest Y.").integer("z", "Lowest Z.");
    }

    // ------------------------------------------------------------------ files

    static RegionStore store() {
        return new RegionStore(YamcMcp.platform().gameDir().resolve("yamcmcp-regions"));
    }

    private static ToolResult save(Args a) throws Exception {
        String name = a.reqStr("name");
        Path f = store().file(name);
        Region region = ClientThread.call(() -> {
            Box box = Box.from(a, 8, 31, MAX_VOLUME);
            ClientLevel l = Ctx.level();
            Region.Builder b = new Region.Builder((int) box.volume());
            for (BlockPos p : box.blocks()) {
                if (!l.isLoaded(p)) throw new ToolException("The block at " + p.toShortString() + " is not loaded. Move closer, or save a smaller box.");
                b.add(BlockStateParser.serialize(l.getBlockState(p)));
            }
            return b.build(Regs.id(l.dimension()).toString(), box.min().getX(), box.min().getY(), box.min().getZ(), box.sizeX(), box.sizeY(), box.sizeZ());
        });
        boolean replaced = Files.exists(f);
        store().save(name, region);
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("replaced", replaced);
        o.addProperty("blocks", region.blocks().length);
        o.addProperty("different_states", region.palette().size());
        o.addProperty("file", f.toString());
        return ToolResult.json(o);
    }

    // ------------------------------------------------------------------ comparing

    private interface Visitor {
        /** @param now the block's state in the world, or null if it is not loaded */
        void visit(BlockPos pos, String saved, String now);
    }

    private static BlockPos origin(Args a, Region r) {
        return a.has("x") || a.has("y") || a.has("z") ? Ctx.reqPos(a) : new BlockPos(r.x(), r.y(), r.z());
    }

    /** Visits each block of the region and the world's block in its place. */
    private static void visit(Args a, Region r, Visitor v) throws Exception {
        BlockPos min = origin(a, r);
        ClientThread.call(() -> {
            ClientLevel l = Ctx.level();
            String dimension = Regs.id(l.dimension()).toString();
            if (!a.has("x") && !dimension.equals(r.dimension()))
                throw new ToolException("This region was saved in " + r.dimension() + ", but the player is in " + dimension + ". Give x, y and z to compare it here.");
            int i = 0;
            for (BlockPos p : BlockPos.betweenClosed(min, min.offset(r.sizeX() - 1, r.sizeY() - 1, r.sizeZ() - 1)))
                v.visit(p, r.state(i++), l.isLoaded(p) ? BlockStateParser.serialize(l.getBlockState(p)) : null);
            return null;
        });
    }

    private static ToolResult compare(Args a) throws Exception {
        Region r = store().load(a.reqStr("name"));
        boolean idsOnly = a.bool("ids_only", false);
        Region.Difference only = a.optChoice("only", Region.Difference.class);
        record Found(BlockPos pos, Region.Difference kind, String saved, String now) {}
        List<Found> found = new ArrayList<>();
        Comparison comparison = new Comparison(idsOnly);
        visit(a, r, (pos, saved, now) -> {
            Region.Difference d = comparison.add(saved, now);
            if (d != null && (only == null || only == d)) found.add(new Found(pos.immutable(), d, saved, now));
        });
        JsonObject o = Paging.page(found, a, f -> {
            JsonObject j = Json.pos(f.pos);
            j.addProperty("difference", Args.name(f.kind));
            j.addProperty("saved", f.saved);
            j.addProperty("now", f.now);
            return j;
        });
        for (Region.Difference d : Region.Difference.values()) o.addProperty(Args.name(d), comparison.count(d));
        o.addProperty("unloaded", comparison.unloaded());
        o.addProperty("compared", r.blocks().length - comparison.unloaded());
        o.addProperty("same", comparison.same());
        return ToolResult.json(o);
    }

    private static ToolResult materials(Args a) throws Exception {
        Region r = store().load(a.reqStr("name"));
        Map<String, Integer> states = new TreeMap<>();
        Comparison remaining = new Comparison(true);
        if (a.bool("only_remaining", false)) {
            visit(a, r, (pos, saved, now) -> {
                if (remaining.add(saved, now) != null || now == null) states.merge(saved, 1, Integer::sum);
            });
        } else {
            for (int i = 0; i < r.blocks().length; i++) states.merge(r.state(i), 1, Integer::sum);
        }
        Map<Item, Integer> needed = new HashMap<>();
        Map<String, Integer> noItem = new TreeMap<>();
        states.forEach((state, n) -> {
            if (Region.isAir(state)) return;
            var id = Args.parseId(Region.id(state));
            Item item = BuiltInRegistries.BLOCK.containsKey(id) ? Regs.value(BuiltInRegistries.BLOCK, id).asItem() : Items.AIR;
            if (item == Items.AIR) noItem.merge(id.toString(), n, Integer::sum);
            else if (Region.itemsFor(state) > 0) needed.merge(item, n * Region.itemsFor(state), Integer::sum);
        });
        boolean useInventory = a.bool("use_inventory", true);
        Map<Item, Integer> have = useInventory ? ClientThread.call(() -> Inventories.counts(Ctx.player().getInventory(), false)) : Map.of();
        JsonArray items = new JsonArray();
        int[] missing = {0};
        needed.entrySet().stream().sorted(Comparator.comparingInt((Map.Entry<Item, Integer> e) -> -e.getValue())).forEach(e -> {
            int has = have.getOrDefault(e.getKey(), 0), lacks = Math.max(0, e.getValue() - has);
            missing[0] += lacks;
            JsonObject j = new JsonObject();
            j.addProperty("item", Regs.name(e.getKey()));
            j.addProperty("needed", e.getValue());
            if (useInventory) j.addProperty("have", has);
            j.addProperty("missing", lacks);
            items.add(j);
        });
        JsonObject o = new JsonObject();
        o.addProperty("complete", missing[0] == 0);
        o.add("items", items);
        if (!noItem.isEmpty()) {
            JsonObject n = new JsonObject();
            noItem.forEach(n::addProperty);
            o.add("no_item", n);
        }
        if (remaining.unloaded() > 0) o.addProperty("note", remaining.unloaded() + " blocks are not loaded and were counted as not placed.");
        return ToolResult.json(o);
    }
}
