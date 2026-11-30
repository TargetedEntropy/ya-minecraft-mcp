package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.YamcMcp;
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
import dev.yamc.mcp.util.Mc;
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

        r.add(Tool.reading("region_compare").title("Compare with a saved region")
                .desc("Compares a saved region with the world now: counts and positions of blocks that are missing (now air), wrong (another "
                        + "block or state) or extra (was air). Give x, y, z to compare it with a copy somewhere else (not turned). Blocks in chunks that "
                        + "are not loaded are only counted (unloaded).")
                .schema(target().bool("ids_only", "Ignore block states such as facing (default false).")
                        .choice("only", "List only this kind.", Region.Difference.class)
                        .paging(100))
                .anyThread()
                .handler(RegionTools::compare));

        r.add(Tool.reading("build_materials").title("Materials for a region")
                .desc("The items needed to build a saved region, how many the player has and how many are missing (missing ones can go to craft_plan). "
                        + "Estimated from the blocks' usual items: it counts doors, beds and tall plants once, and double slabs and stacked candles as several. Blocks "
                        + "without an item (water, fire, portals) are listed in no_item. With only_remaining, blocks already placed are left out.")
                .schema(target().bool("only_remaining", "Only count blocks that are missing or a different block now (default false).")
                        .bool("use_inventory", "Compare with the player's inventory (default true)."))
                .anyThread()
                .handler(RegionTools::materials));
    }

    private static Schema target() {
        return Schema.of().reqStr("name", "The saved region's name.")
                .integer("x", "Lowest X to use instead of where it was saved (with y and z).").integer("y", "Lowest Y.").integer("z", "Lowest Z.");
    }

    // ------------------------------------------------------------------ files

    private static RegionStore store() {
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
            return b.build(Mc.id(l.dimension()).toString(), box.min().getX(), box.min().getY(), box.min().getZ(), box.sizeX(), box.sizeY(), box.sizeZ());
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
            String dimension = Mc.id(l.dimension()).toString();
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
        Region.Difference only = a.has("only") ? a.choice("only", Region.Difference.WRONG) : null;
        record Found(BlockPos pos, Region.Difference kind, String saved, String now) {}
        List<Found> found = new ArrayList<>();
        int[] counts = new int[Region.Difference.values().length];
        int[] unloaded = {0};
        visit(a, r, (pos, saved, now) -> {
            if (now == null) {
                unloaded[0]++;
                return;
            }
            Region.Difference d = Region.difference(saved, now, idsOnly);
            if (d == null) return;
            counts[d.ordinal()]++;
            if (only == null || only == d) found.add(new Found(pos.immutable(), d, saved, now));
        });
        JsonObject o = Paging.page(found, a, f -> {
            JsonObject j = Json.pos(f.pos);
            j.addProperty("difference", Args.choices(Region.Difference.class).get(f.kind.ordinal()));
            j.addProperty("saved", f.saved);
            j.addProperty("now", f.now);
            return j;
        }, 100);
        for (Region.Difference d : Region.Difference.values()) o.addProperty(Args.choices(Region.Difference.class).get(d.ordinal()), counts[d.ordinal()]);
        o.addProperty("unloaded", unloaded[0]);
        o.addProperty("compared", r.blocks().length - unloaded[0]);
        o.addProperty("same", unloaded[0] == 0 && counts[0] + counts[1] + counts[2] == 0);
        return ToolResult.json(o);
    }

    private static ToolResult materials(Args a) throws Exception {
        Region r = store().load(a.reqStr("name"));
        Map<String, Integer> states = new TreeMap<>();
        int[] unloaded = {0};
        if (a.bool("only_remaining", false)) {
            visit(a, r, (pos, saved, now) -> {
                if (now == null) unloaded[0]++;
                if (now == null || Region.difference(saved, now, true) != null) states.merge(saved, 1, Integer::sum);
            });
        } else {
            for (int i = 0; i < r.blocks().length; i++) states.merge(r.state(i), 1, Integer::sum);
        }
        Map<Item, Integer> needed = new HashMap<>();
        Map<String, Integer> noItem = new TreeMap<>();
        states.forEach((state, n) -> {
            if (Region.isAir(state)) return;
            var id = Args.parseId(Region.id(state));
            Item item = BuiltInRegistries.BLOCK.containsKey(id) ? Mc.value(BuiltInRegistries.BLOCK, id).asItem() : Items.AIR;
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
            j.addProperty("item", BuiltInRegistries.ITEM.getKey(e.getKey()).toString());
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
        if (unloaded[0] > 0) o.addProperty("note", unloaded[0] + " blocks are not loaded and were counted as not placed.");
        return ToolResult.json(o);
    }
}
