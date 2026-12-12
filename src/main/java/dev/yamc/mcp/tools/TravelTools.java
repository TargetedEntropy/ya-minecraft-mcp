package dev.yamc.mcp.tools;

import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolRegistry;
import net.minecraft.core.Direction;

/** Tasks that get the player somewhere: digging tunnels and stairs. */
final class TravelTools {
    private TravelTools() {}

    private static final TaskTools.Timeout TUNNEL = new TaskTools.Timeout(180, 600);

    static void register(ToolRegistry r) {
        r.add(Gates.action(Tool.destructive("tunnel")).title("Dig a tunnel")
                .desc("Digs a tunnel one block wide and two high, straight ahead from where the player stands, and walks along it: level, "
                        + "or as stairs down or up (one block per step), with the best carried tool for each block. For a branch mine, dig "
                        + "level tunnels side by side. Before each step it looks at what it would open, and stops, saying where, at water or "
                        + "lava (also next to the tunnel), a missing floor (a drop or a cave), open space, a block that holds things (a "
                        + "chest, a spawner), a block that cannot be broken, and when no carried tool gets a block's drops or the tools "
                        + "are worn. Sand and gravel that fall in are dug again. It places a carried torch every torch_every steps, and "
                        + "picks up what it walks over. It does not look for ore: use find_blocks, and mine for veins. end is where the "
                        + "player stands afterwards." + TaskTools.STOPS)
                .schema(TUNNEL.addTo(Schema.of().choice("direction", "Which way (default: the way the player faces).", TunnelTask.Way.class)
                        .choice("slope", "level (default), or stairs down or up.", TunnelTask.Slope.class)
                        .integer("length", "How many steps (default 16, max " + TunnelTask.MAX_LENGTH + ").")
                        .integer("to_y", "With slope down or up: stop when the feet are at this Y.")
                        .integer("min_durability", "Stop when the tool has this many uses left or fewer (default 2; 0 = use it until it breaks).")
                        .integer("torch_every", "Place a torch every this many steps, if carried (default 8; 0 = none).")))
                .anyThread()
                .handler(a -> TUNNEL.run(a, () -> {
                    TunnelTask.Way way = a.optChoice("direction", TunnelTask.Way.class);
                    TunnelTask.Slope slope = a.choice("slope", TunnelTask.Slope.LEVEL);
                    int length = a.integer("length", 16, 1, TunnelTask.MAX_LENGTH), minDurability = a.integer("min_durability", 2, 0, 100000),
                            torchEvery = a.integer("torch_every", 8, 0, TunnelTask.MAX_LENGTH);
                    Integer toY = a.has("to_y") ? a.integer("to_y", 0, -2048, 2048) : null;
                    return guard -> {
                        Direction direction = way != null ? way.direction : Ctx.player().getDirection();
                        return new TunnelTask(guard, direction, slope, length, toY, minDurability, torchEvery);
                    };
                })));
    }
}
