package dev.yamc.mcp.tools;

import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.tasks.Guard;
import net.minecraft.world.item.Item;

/** Tasks that keep a player going between the others: making room in the inventory, healing, and shutting themselves in. */
final class SafetyTools {
    private SafetyTools() {}

    private static final TaskTools.Timeout DROP = new TaskTools.Timeout(20, 60), HEAL = new TaskTools.Timeout(120, 600),
            SHELTER = new TaskTools.Timeout(30, 120);

    static void register(ToolRegistry r) {
        r.add(Gates.action(Tool.destructive("drop_items")).title("Drop items")
                .desc("Throws carried items of a kind away, out of the inventory, to make room: whole stacks while more than a stack is to "
                        + "go, then one at a time. keep says how many to keep (default none); count caps how many go. They land a few blocks in "
                        + "front of the player and are picked up again after two seconds by a player who walks over them: look away or move on. "
                        + "dropped is how many left the inventory. Works with no screen open or in a container's screen (from the player's own "
                        + "slots)." + TaskTools.STOPS)
                .schema(DROP.addTo(Schema.of().reqStr("item", "Item id, or #tag, e.g. #minecraft:saplings.")
                        .integer("keep", "How many to keep (default 0).")
                        .integer("count", "At most this many to drop (default: all but those kept).")))
                .anyThread()
                .handler(a -> DROP.run(a, () -> {
                    String spec = a.reqStr("item");
                    int keep = a.integer("keep", 0, 0, 100000);
                    Integer count = a.has("count") ? a.integer("count", 0, 1, 100000) : null;
                    return guard -> new DropTask(guard, DropTask.matcher(spec), DropTask.name(spec), keep, count);
                })));

        r.add(Gates.action(Tool.destructive("heal")).title("Heal")
                .desc("Waits until the player's health is back at a level, eating when the food is too low for health to come back (below "
                        + HealTask.HEALS_FROM + "; the food eaten is chosen as eat does). Stops if the player is hurt again, or if monsters_stop and a "
                        + "monster comes near: then fight, get away or shelter first. Use it in a safe place: after shelter, or when nothing is near. "
                        + "Health comes back half a heart every few seconds at best, so a long wait needs a long timeout. Also stops if a screen "
                        + "opens or closes, the game pauses or time runs out. Off on multiplayer servers unless the player allows it "
                        + "(tools.tasksOnMultiplayer).")
                .schema(HEAL.addTo(Schema.of().number("until_health", "The health to wait for, 1 to the maximum (default: the maximum, 20 = 10 hearts).")
                        .bool("monsters_stop", "Stop when a monster comes near (default true).")))
                .anyThread()
                .handler(a -> HEAL.run(a, () -> {
                    double target = a.dbl("until_health", 1000);
                    if (target < 1) throw new ToolException("until_health must be at least 1.");
                    boolean watch = a.bool("monsters_stop", true);
                    return guard -> new HealTask(guard, (float) target, watch);
                })));

        r.add(Gates.action(Tool.destructive("shelter")).title("Shelter")
                .desc("Shuts the player in, as a player in trouble does: digs down " + ShelterTask.DEPTH + " blocks where that is safe (not over "
                        + "a drop or a cave, not beside water or lava), then places a carried block in every place around the feet and the head, "
                        + "and over the head, that is open. mode=dig only digs (and covers the hole), mode=wall only places blocks where the player "
                        + "stands. The blocks are the commonest carried ones (cobblestone, netherrack, dirt, stone, ..., then planks and logs) or "
                        + "block. confirmed says whether the player is shut in; still_open lists the places that are not. Then heal or wait; the "
                        + "way on (go_to or travel with dig) digs out. It goes on when the player is hurt, until health is at or below min_health. "
                        + "Also stops if a screen opens or closes, the game pauses or time runs out. Off on multiplayer servers unless the player "
                        + "allows it (tools.tasksOnMultiplayer).")
                .schema(SHELTER.addTo(Schema.of().choice("mode", "auto (default: dig where safe, then wall), dig or wall.", ShelterTask.Mode.class)
                        .str("block", "Block item id to wall in with (default: the commonest carried).")
                        .number("min_health", "Stop when the player's health is at or below this (default 0: only dying stops it).")))
                .anyThread()
                .handler(a -> SHELTER.run(a, seconds -> Guard.downTo(seconds, (float) a.dbl("min_health", 0)), () -> {
                    ShelterTask.Mode mode = a.choice("mode", ShelterTask.Mode.AUTO);
                    Item block = a.has("block") ? Ctx.item(a.reqStr("block")) : null;
                    double min = a.dbl("min_health", 0);
                    if (min < 0 || min > 40) throw new ToolException("min_health must be 0 to 40.");
                    return guard -> new ShelterTask(guard, mode, block);
                })));
    }
}
