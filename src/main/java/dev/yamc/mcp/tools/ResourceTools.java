package dev.yamc.mcp.tools;

import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

/** Tasks that get things: smelting, harvesting, bartering and trading. */
final class ResourceTools {
    private ResourceTools() {}

    private static final TaskTools.Timeout SMELT = new TaskTools.Timeout(120, 900), HARVEST = new TaskTools.Timeout(120, 480),
            BARTER = new TaskTools.Timeout(90, 600), TRADE = new TaskTools.Timeout(30, 120);

    static void register(ToolRegistry r) {
        r.add(Gates.action(Tool.destructive("smelt")).title("Smelt")
                .desc("Smelts in the open furnace, smoker or blast furnace: takes out what is done, puts in the item and enough fuel for "
                        + "it (the carried fuel that burns longest, up to coal, unless fuel names one), waits until it is cooked and takes "
                        + "the results (taken). A furnace cooks an item in 10 seconds, a smoker or blast furnace in 5: for many items, use "
                        + "wait=false and call smelt without item later, which waits for what is cooking and takes it out. Which items "
                        + "can be smelted is not checked first: it stops when nothing cooks." + TaskTools.STOPS)
                .schema(SMELT.addTo(Schema.of().str("item", "Item id to smelt, from the inventory (default: only take out what is done).")
                        .integer("count", "How many to put in (default and max 64; at most what is carried and fits).")
                        .str("fuel", "Fuel item id (default: the best carried).")
                        .integer("fuel_count", "How many of the fuel to add (default: as many as the items need; 0 = none).")
                        .bool("wait", "Wait until everything is cooked and take it out (default true).")))
                .anyThread()
                .handler(a -> SMELT.run(a, () -> {
                    Item item = a.has("item") ? Ctx.item(a.reqStr("item")) : null, fuel = a.has("fuel") ? Ctx.item(a.reqStr("fuel")) : null;
                    if (item == null && (a.has("count") || a.has("fuel") || a.has("fuel_count"))) throw new ToolException("count, fuel and fuel_count need item.");
                    int count = a.integer("count", 64, 1, 64), fuelCount = a.has("fuel_count") ? a.integer("fuel_count", 0, 0, 64) : -1;
                    boolean wait = a.bool("wait", true);
                    return guard -> new SmeltTask(guard, item, count, fuel, fuelCount, wait);
                })));

        r.add(Gates.action(Tool.destructive("harvest")).title("Harvest crops")
                .desc("Harvests the crops near the player that are ready (as crop_check lists them), nearest first: breaks them, or picks "
                        + "the berries of sweet berry bushes and glow berry vines; walks to those out of reach (like go_to); picks up what "
                        + "dropped; and plants the same crop again where wheat-like crops and nether wart stood, from what is carried. "
                        + "Cocoa and pitcher plants are not replanted. Crops that are not ready are left alone." + TaskTools.STOPS)
                .schema(HARVEST.addTo(Schema.of().integer("radius", "Blocks around the player, sideways (default 8, max " + HarvestTask.MAX_RADIUS + "); up and down 4.")
                        .str("crop", "Only this crop block, e.g. minecraft:wheat.")
                        .integer("max", "At most this many crops (default 64, max " + HarvestTask.MAX_CROPS + ").")
                        .bool("replant", "Plant again what was harvested (default true).")))
                .anyThread()
                .handler(a -> HARVEST.run(a, () -> {
                    int radius = a.integer("radius", 8, 1, HarvestTask.MAX_RADIUS), max = a.integer("max", 64, 1, HarvestTask.MAX_CROPS);
                    Block only = a.has("crop") ? Ctx.block(a.reqStr("crop")) : null;
                    boolean replant = a.bool("replant", true);
                    return guard -> new HarvestTask(guard, radius, only, max, replant);
                })));

        r.add(Gates.action(Tool.destructive("barter")).title("Barter with a piglin")
                .desc("Barters with a piglin: walks near it, drops gold ingots in front of it, waits while it takes them one by one (it "
                        + "looks at each for 6 seconds and then throws something back), and picks up what it gave. Give entity_id, or none "
                        + "for the nearest grown piglin within " + BarterTask.RANGE + " blocks. Piglins attack a player who wears no gold "
                        + "armour: put a piece on first (equip). Other piglins nearby may take some of the gold, and barter too." + TaskTools.STOPS)
                .schema(BARTER.addTo(Schema.of().integer("count", "How many gold ingots to give (default 1, max 64; at most what is carried).")
                        .integer("entity_id", "The piglin's entity id (default: the nearest).")
                        .bool("collect", "Pick up what it gives (default true).")))
                .anyThread()
                .handler(a -> BARTER.run(a, () -> {
                    int count = a.integer("count", 1, 1, 64);
                    boolean collect = a.bool("collect", true);
                    Integer id = a.has("entity_id") ? a.reqInt("entity_id") : null;
                    return guard -> {
                        Entity target = id == null ? null : Ctx.entity(id);
                        return new BarterTask(guard, target, count, collect);
                    };
                })));

        r.add(Gates.action(Tool.destructive("trade")).title("Trade")
                .desc("Makes one of the offers of the open trader (a villager or wandering trader) a number of times, paying from the "
                        + "inventory, and checks what was got and paid. Give the offer's index, from 0 as in the trader's list, or the "
                        + "item it sells; with neither, the error lists the offers. It stops when the offer runs out of stock or the "
                        + "player cannot pay. Prices can change with each trade." + TaskTools.STOPS)
                .schema(TRADE.addTo(Schema.of().integer("index", "Which offer, from 0.")
                        .str("item", "Item id that the offer sells: the first such offer in stock.")
                        .integer("times", "How many times to trade (default 1, max 64).")))
                .anyThread()
                .handler(a -> TRADE.run(a, () -> {
                    Integer index = a.has("index") ? a.integer("index", 0, 0, 1000) : null;
                    Item sells = a.has("item") ? Ctx.item(a.reqStr("item")) : null;
                    int times = a.integer("times", 1, 1, 64);
                    return guard -> new TradeTask(guard, index, sells, times);
                })));
    }
}
