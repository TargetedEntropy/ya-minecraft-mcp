package dev.yamc.mcp.tools;

import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.tasks.Guard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;

/** Tasks done with the player's hands: using an item until it is done, and placing a block. */
final class HandTools {
    private HandTools() {}

    /** The hand arguments of tools. */
    enum Hand {
        MAIN(InteractionHand.MAIN_HAND), OFF(InteractionHand.OFF_HAND);

        final InteractionHand hand;

        Hand(InteractionHand hand) {
            this.hand = hand;
        }
    }

    private static final TaskTools.Timeout USE = new TaskTools.Timeout(40, 60), PLACE = new TaskTools.Timeout(10, 30);

    static void register(ToolRegistry r) {
        r.add(Gates.action(Tool.destructive("use_item")).title("Use the held item")
                .desc("Uses the item in a hand like a player holding the use button (right-click, not on a block): eats or drinks it until it "
                        + "is used up, or holds a bow, crossbow, trident, shield or spyglass for ticks and then lets go (which shoots a bow). Things "
                        + "used at once (an ender pearl, an eye of ender, a snowball) are just used. ended says how it went: used_up, let_go, at_once "
                        + "(used at once, or refused: see result and confirmed) or stopped. For a block, use interact with use_on_block. Unlike "
                        + "other tasks it goes on when the player is hurt. Stops if a screen opens or closes, the game pauses or time runs out. "
                        + "Off on multiplayer servers unless the player allows it (tools.tasksOnMultiplayer).")
                .schema(USE.addTo(Schema.of().choice("hand", "main (default) or off.", Hand.class)
                        .integer("ticks", "How long to hold it, in ticks (1 to " + UseItemTask.MAX_TICKS + "; 20 = 1 second). Default: until it is used up; "
                                + "for items that never are (bow, shield), " + UseItemTask.DEFAULT_HELD_TICKS + ", which fully draws a bow and loads a crossbow.")))
                .anyThread()
                .handler(a -> USE.run(a, seconds -> Guard.downTo(seconds, 0), () -> {
                    InteractionHand hand = a.choice("hand", Hand.MAIN).hand;
                    Integer ticks = a.has("ticks") ? a.integer("ticks", 0, 1, UseItemTask.MAX_TICKS) : null;
                    return guard -> new UseItemTask(guard, hand, ticks);
                })));

        r.add(Gates.action(Tool.destructive("place_block")).title("Place a block")
                .desc("Places an item's block at a position and checks that it is there: selects the item in the hotbar, looks at a block next "
                        + "to the position, sneaks (so that a chest or door there is not used instead) and clicks it. There must be a block next to "
                        + "the position, within reach. Also for other items that are used on a block's side, such as a bucket of water. "
                        + "face_seen=false means the player could not see the side that was clicked, which some servers refuse." + TaskTools.STOPS)
                .schema(PLACE.addTo(Schema.of().reqInt("x", "X.").reqInt("y", "Y.").reqInt("z", "Z.")
                        .str("item", "Item id to place, from the hotbar (default: the item in the main hand).")))
                .anyThread()
                .handler(a -> PLACE.run(a, () -> {
                    BlockPos pos = Ctx.reqPos(a);
                    Item item = a.has("item") ? Ctx.item(a.reqStr("item")) : null;
                    return guard -> new PlaceBlockTask(guard, pos, item);
                })));
    }
}
