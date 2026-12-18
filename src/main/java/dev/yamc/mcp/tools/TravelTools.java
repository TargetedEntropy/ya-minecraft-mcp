package dev.yamc.mcp.tools;

import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.tasks.Guard;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Tasks that get the player somewhere: travelling far and through portals, and digging tunnels and stairs. */
final class TravelTools {
    private TravelTools() {}

    private static final TaskTools.Timeout TUNNEL = new TaskTools.Timeout(180, 500), TRAVEL = new TaskTools.Timeout(180, 500),
            SAIL = new TaskTools.Timeout(120, 500);

    static void register(ToolRegistry r) {
        r.add(Gates.action(Tool.destructive("travel")).title("Travel")
                .desc("Goes to a place that may be far away, like go_to but in parts: each part goes as near as there is a way in the "
                        + "chunks that are loaded, and the next goes on from there. It stops when two parts in a row get no nearer; "
                        + "position and left say where the player is then, and dig and place (as in go_to) may get it further. A place where "
                        + "the way was shut is gone around in the next part; under water it comes up first (with dig through a roof over the water: dug_up_out_of_water), and with defend goes back to where it had air when the air runs low (went_back_for_air), or else swims through the water around to the nearest air (swam_to_air); with dig, where no way is found "
                        + "from a height, it digs stairs down towards the place (stairs_dug_down). With "
                        + "into_portal=true, x, y, z is a block of a Nether or End portal: it walks into the portal and waits until "
                        + "the player has arrived in the other dimension (dimension, position). If the player stands in the portal already, it steps out first. Light a Nether portal first; check where "
                        + "it leads with portal_link. After the End's exit portal the credits show: close_screen. With defend=true it fights "
                        + "each monster that comes within 8 blocks (or that hits the player from up to 16) as attack does, then goes on; "
                        + "damage then only stops it at min_health. Endermen, piglins and zombified piglins are left alone unless they "
                        + "attack. With defend it swims out of lava and runs out of a cloud that hurts (a dragon's breath), then goes on. With eat=true it eats as eat does when food is at " + Care.HUNGRY
                        + " or less, or when hurt and too hungry to heal. killed, ate and "
                        + "monsters_not_reached say what happened; when it stops, monsters_near lists what is around. It does not sleep: "
                        + "with until_night=true it stops at nightfall, when monsters come out, for the caller to sleep; "
                        + "and without defend any damage stops it." + TaskTools.STOPS)
                .schema(TRAVEL.addTo(TaskTools.way(Schema.of().reqInt("x", "X.").integer("y", "Y of the feet. Leave it out to go by x and z only, at whatever height the way "
                                + "ends: for a place whose height is not known, such as a structure that was located.").reqInt("z", "Z.")
                        .integer("range", "How close is close enough, in blocks (default 2, max 16).")
                        .bool("into_portal", "Walk into the portal block at x, y, z and wait for the other dimension (default false).")
                        .bool("defend", "Fight monsters that come near, then go on (default false).")
                        .bool("eat", "Eat carried food when hungry (default false).")
                        .bool("until_night", "Stop when night falls in the Overworld, so that the player can sleep or shelter before going on (default false).")
                        .number("min_health", "With defend: stop when the player's health is at or below this (default 8 = 4 hearts)."))))
                .anyThread()
                .handler(a -> TRAVEL.run(a, seconds -> a.bool("defend", false) ? Guard.downTo(seconds, (float) HandTools.minHealth(a)) : new Guard(seconds), () -> {
                    Care care = new Care(a.bool("defend", false), a.bool("eat", false), (float) HandTools.minHealth(a));
                    if (a.has("min_health") && !care.defend()) throw new dev.yamc.mcp.mcp.ToolException("min_health needs defend=true.");
                    boolean anyHeight = !a.has("y"), intoPortal = a.bool("into_portal", false), untilNight = a.bool("until_night", false);
                    if (anyHeight && intoPortal) throw new dev.yamc.mcp.mcp.ToolException("into_portal needs y: the portal block's position.");
                    int x = a.reqInt("x"), z = a.reqInt("z"), range = a.integer("range", 2, 0, 16);
                    Integer y = anyHeight ? null : a.reqInt("y");
                    return guard -> {
                        BlockPos to = new BlockPos(x, y != null ? y : Ctx.player().blockPosition().getY(), z);
                        WalkTask.Options options = TaskTools.options(a, true, intoPortal ? to : null);
                        return new TravelTask(guard, to, range, anyHeight ? options.atAnyHeight() : options, care, untilNight);
                    };
                })));

        r.add(Gates.action(Tool.destructive("sail")).title("Sail a boat")
                .desc("Sails a boat to x, z across water. If the player is not in a boat it gets into an empty one within 4 blocks, or "
                        + "puts a carried boat or raft on water within 4 blocks and gets in. Then it steers straight at the place and rows; "
                        + "it does not find a way around land, and stops when the boat gets no nearer (left says how far it still is: "
                        + "sail to a point around the land first). With get_off=true the player gets out on arrival; the boat stays "
                        + "there (break it with attack to take it along). To steer by hand use move: left and right turn a boat." + TaskTools.STOPS)
                .schema(SAIL.addTo(Schema.of().reqNumber("x", "X to sail to.").reqNumber("z", "Z to sail to.")
                        .number("range", "How close is close enough, in blocks (default 3).")
                        .bool("get_off", "Get out of the boat on arrival (default false).")))
                .anyThread()
                .handler(a -> SAIL.run(a, () -> {
                    double x = a.reqDbl("x"), z = a.reqDbl("z"), range = a.dbl("range", 3);
                    if (range < 1 || range > 64) throw new dev.yamc.mcp.mcp.ToolException("range must be 1 to 64.");
                    boolean getOff = a.bool("get_off", false);
                    return guard -> new SailTask(guard, x, z, range, getOff);
                })));

        r.add(Gates.action(Tool.destructive("tunnel")).title("Dig a tunnel")
                .desc("Digs a tunnel one block wide and two high, straight ahead from where the player stands, and walks along it: level, "
                        + "or as stairs down or up (one block per step), with the best carried tool for each block. For a branch mine, dig "
                        + "level tunnels side by side. Before each step it looks at what it would open, and stops, saying where, at water or "
                        + "lava (also next to the tunnel), a missing floor (a drop or a cave), open space, a block that holds things (a "
                        + "chest, a spawner), a block that cannot be broken, and when no carried tool gets a block's drops or the tools "
                        + "are worn. Sand and gravel that fall in are dug again. It places a carried torch every torch_every steps, and "
                        + "picks up what it walks over. It does not look for ore: use find_blocks, and mine for veins. end is where the "
                        + "player stands afterwards. With defend=true it fights monsters that come near as travel does, then goes back "
                        + "into the tunnel and digs on; damage then only stops it at min_health. With eat=true it eats when hungry, as "
                        + "travel does. killed and ate say what happened; when it stops, monsters_near lists what is around. Without "
                        + "defend any damage stops it." + TaskTools.STOPS)
                .schema(TUNNEL.addTo(Schema.of().choice("direction", "Which way (default: the way the player faces).", TunnelTask.Way.class)
                        .choice("slope", "level (default), or stairs down or up.", TunnelTask.Slope.class)
                        .integer("length", "How many steps (default 16, max " + TunnelTask.MAX_LENGTH + ").")
                        .integer("to_y", "With slope down or up: stop when the feet are at this Y.")
                        .integer("min_durability", "Stop when the tool has this many uses left or fewer (default 2; 0 = use it until it breaks).")
                        .integer("torch_every", "Place a torch every this many steps, if carried (default 8; 0 = none).")
                        .bool("defend", "Fight monsters that come near, then dig on (default false).")
                        .bool("eat", "Eat carried food when hungry (default false).")
                        .number("min_health", "With defend: stop when the player's health is at or below this (default 8 = 4 hearts).")))
                .anyThread()
                .handler(a -> TUNNEL.run(a, seconds -> a.bool("defend", false) ? Guard.downTo(seconds, (float) HandTools.minHealth(a)) : new Guard(seconds), () -> {
                    Care care = new Care(a.bool("defend", false), a.bool("eat", false), (float) HandTools.minHealth(a));
                    if (a.has("min_health") && !care.defend()) throw new dev.yamc.mcp.mcp.ToolException("min_health needs defend=true.");
                    TunnelTask.Way way = a.optChoice("direction", TunnelTask.Way.class);
                    TunnelTask.Slope slope = a.choice("slope", TunnelTask.Slope.LEVEL);
                    int length = a.integer("length", 16, 1, TunnelTask.MAX_LENGTH), minDurability = a.integer("min_durability", 2, 0, 100000),
                            torchEvery = a.integer("torch_every", 8, 0, TunnelTask.MAX_LENGTH);
                    Integer toY = a.has("to_y") ? a.integer("to_y", 0, -2048, 2048) : null;
                    return guard -> {
                        Direction direction = way != null ? way.direction : Ctx.player().getDirection();
                        return new TunnelTask(guard, direction, slope, length, toY, minDurability, torchEvery, care);
                    };
                })));
    }
}
