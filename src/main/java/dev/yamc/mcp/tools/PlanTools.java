package dev.yamc.mcp.tools;

import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;

/** Planning enchanting and brewing. */
final class PlanTools {
    private PlanTools() {}

    static void register(ToolRegistry r) {
        r.add(Tool.reading("enchant_plan", Tool.From.CLIENT).title("Enchanting plan")
                .desc("The cheapest order to put enchanted books on an item in an anvil, with the levels of each step. Every way of combining the "
                        + "books first is tried, and no step may cost 40 levels or more (Too Expensive!). Refuses enchantments that do not fit the "
                        + "item or each other. The item is the one held in the main hand (with its enchantments and repair cost), or a new one of "
                        + "item. Assumes books with one enchantment each that have not been in an anvil.")
                .schema(Schema.of().strArray("books", "The books, as \"<enchantment id>=<level>\", e.g. [\"minecraft:sharpness=5\", "
                                + "\"minecraft:unbreaking=3\"] (at most 10).")
                        .str("item", "Item id of a new item to plan for, instead of the held one."))
                .handler(a -> ToolResult.json(EnchantPlanner.plan(a))));

        r.add(Tool.reading("brew_plan", Tool.From.BOTH).title("Brewing plan")
                .desc("The fewest brews from a water bottle to a potion, with the ingredient of each brew and how many the player carries. Up to 26.2 "
                        + "the client's brewing rules are used (on servers, mods or plugins there may brew more); from 26.3 brewing recipes are "
                        + "data that only the server has, so it needs singleplayer or a LAN world you host.")
                .schema(Schema.of().reqStr("potion", "Potion id, e.g. minecraft:strong_swiftness (long_ and strong_ ids are the longer and stronger ones).")
                        .enumStr("form", "Drinkable potion (default), splash or lingering.", false, Args.choices(BrewPlanner.Form.class).toArray(String[]::new)))
                .anyThread()
                .handler(a -> ToolResult.json(BrewPlanner.plan(a))));
    }
}
