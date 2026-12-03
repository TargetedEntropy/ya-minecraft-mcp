package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.memory.ContainerTracker;
import dev.yamc.mcp.memory.WorldMemory;
import dev.yamc.mcp.memory.WorldStore;
import dev.yamc.mcp.planning.Fetch;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The items in the containers the player has opened (as find_item knows them), for planning with, nearest first. Read
 * on the client thread; then it can be used anywhere.
 */
record StoredItems(List<Box> boxes, int known) {
    static final StoredItems NONE = new StoredItems(List.of(), 0);

    /** A container that is still there, as far as can be seen, and the items it held. */
    record Box(WorldStore.Container container, Map<Item, Integer> items) {}

    /** Client thread. */
    static StoredItems read() {
        WorldStore store = WorldMemory.store();
        record Ranked(Box box, int group, double distance) {}
        Comparator<Ranked> order = Comparator.comparingInt(Ranked::group).thenComparingDouble(Ranked::distance)
                .thenComparing(r -> -r.box.container().seenAt());
        List<Box> boxes = store.containers().stream().filter(c -> !ContainerTracker.gone(c)).map(c -> {
            Double d = c.dimension() == null ? null : MemoryTools.distance(c.dimension(), c.x(), c.y(), c.z());
            // Here first, nearest first; then the ender chest; then other dimensions.
            int group = d != null ? 0 : c.dimension() == null ? 1 : 2;
            return new Ranked(new Box(c, items(c)), group, d == null ? 0 : d);
        }).sorted(order).map(Ranked::box).toList();
        return new StoredItems(boxes, store.containers().size());
    }

    private static Map<Item, Integer> items(WorldStore.Container c) {
        Map<Item, Integer> out = new HashMap<>();
        c.items().forEach((id, n) -> {
            Item item = Mc.value(BuiltInRegistries.ITEM, Args.parseId(id));
            if (item != Items.AIR) out.merge(item, n, Integer::sum); // not an item any more: a mod was removed
        });
        return out;
    }

    Map<Item, Integer> totals() {
        Map<Item, Integer> out = new HashMap<>();
        for (Box b : boxes) b.items.forEach((item, n) -> out.merge(item, n, Integer::sum));
        return out;
    }

    /** Which containers to take the planned items from. Client thread. */
    JsonObject fetch(Map<Item, Integer> needed) {
        long now = System.currentTimeMillis();
        JsonObject o = new JsonObject();
        o.addProperty("containers_known", known);
        o.add("fetch", Json.array(Fetch.plan(needed, boxes, Box::items), v -> {
            JsonObject j = MemoryTools.container(v.container().container(), now);
            Map<String, Integer> take = new TreeMap<>();
            v.take().forEach((item, n) -> take.put(BuiltInRegistries.ITEM.getKey(item).toString(), n));
            j.add("take", PlanJson.counts(take));
            return j;
        }));
        MemoryTools.noteIfNotRemembering(o);
        return o;
    }
}
