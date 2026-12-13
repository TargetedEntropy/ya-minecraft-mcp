package dev.yamc.mcp.tools;

import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

/** Tasks at the open enchanting table, anvil and brewing stand. */
final class StationTools {
    private StationTools() {}

    private static final TaskTools.Timeout ENCHANT = new TaskTools.Timeout(30, 120), ANVIL = new TaskTools.Timeout(30, 120), BREW = new TaskTools.Timeout(60, 180);

    static void register(ToolRegistry r) {
        r.add(Gates.action(Tool.destructive("enchant")).title("Enchant at the table")
                .desc("Enchants at the open enchanting table: puts in the item and up to 3 carried lapis lazuli, reads the three options "
                        + "(options: the levels the player must have, the levels and lapis each takes, and the one enchantment it "
                        + "shows), picks one, and takes the item and the lapis that is left back. Without option, the highest the "
                        + "player can pay for. What else the item gets is not known beforehand. Bookshelves around the table raise "
                        + "the options (15 for the highest)." + TaskTools.STOPS)
                .schema(ENCHANT.addTo(Schema.of().str("item", "Item id to enchant, from the inventory (default: what is in the table).")
                        .integer("option", "Which option, 1 to 3 (default: the highest the player can pay for).")))
                .anyThread()
                .handler(a -> ENCHANT.run(a, () -> {
                    Item item = a.has("item") ? Ctx.item(a.reqStr("item")) : null;
                    Integer option = a.has("option") ? a.integer("option", 1, 1, 3) : null;
                    return guard -> new EnchantTask(guard, item, option);
                })));

        r.add(Gates.action(Tool.destructive("anvil")).title("Combine at the anvil")
                .desc("Combines two carried items in the open anvil, or renames one: puts them in, reads what it costs (levels), and "
                        + "takes the result if the player has the levels; otherwise would_make shows it and the items go back. One "
                        + "step of enchant_plan: do its steps in order, each with the result of the one before. To pick one of several "
                        + "books or items, name an enchantment it has. The right item is used up; an anvil can break." + TaskTools.STOPS)
                .schema(ANVIL.addTo(Schema.of().reqStr("left", "Item id of the first item: the one that is kept.")
                        .str("left_enchantment", "An enchantment id the first item must have, e.g. minecraft:sharpness.")
                        .str("right", "Item id of the second item: a book, the same kind of item, or its repair material.")
                        .str("right_enchantment", "An enchantment id the second item must have.")
                        .str("name", "A new name for the result (up to 50 characters).")))
                .anyThread()
                .handler(a -> ANVIL.run(a, () -> {
                    AnvilTask.Pick left = pick(a, "left"), right = a.has("right") ? pick(a, "right") : null;
                    if (right == null && a.has("right_enchantment")) throw new ToolException("right_enchantment needs right.");
                    String name = a.has("name") ? a.reqStr("name") : null;
                    if (name != null && (name.isBlank() || name.length() > 50)) throw new ToolException("name must be 1 to 50 characters.");
                    if (right == null && name == null) throw new ToolException("Give right to combine, or name to rename.");
                    return guard -> new AnvilTask(guard, left, right, name);
                })));

        r.add(Gates.action(Tool.destructive("brew")).title("Brew")
                .desc("Brews one step in the open brewing stand: if the stand has no bottles, puts in up to 3 carried bottles of potion "
                        + "(default water bottles); adds blaze powder if it is out of fuel; puts in one of the ingredient; and waits the "
                        + "20 seconds until it is brewed (bottles_after). Do the steps of brew_plan in order, leaving the bottles in "
                        + "the stand, and use take=true with the last. It stops if the ingredient does nothing to these bottles." + TaskTools.STOPS)
                .schema(BREW.addTo(Schema.of().reqStr("ingredient", "Item id of the ingredient, e.g. minecraft:nether_wart.")
                        .str("potion", "Which carried bottles to put in if the stand is empty: the potion they hold (default minecraft:water).")
                        .bool("take", "Take the bottles out when it is brewed (default false).")))
                .anyThread()
                .handler(a -> BREW.run(a, () -> {
                    Item ingredient = Ctx.item(a.reqStr("ingredient"));
                    var potion = a.has("potion") ? a.reqId("potion") : Args.parseId("minecraft:water");
                    boolean take = a.bool("take", false);
                    return guard -> new BrewTask(guard, ingredient, potion, take);
                })));
    }

    @Nullable
    private static AnvilTask.Pick pick(Args a, String side) {
        return new AnvilTask.Pick(Ctx.item(a.reqStr(side)), a.has(side + "_enchantment") ? a.reqId(side + "_enchantment") : null);
    }
}
