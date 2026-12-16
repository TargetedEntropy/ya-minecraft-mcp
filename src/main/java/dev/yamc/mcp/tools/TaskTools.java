package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.client.Ticker;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.recipe.RecipeView;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.Regs;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;

/** Whole tasks, done and checked over many ticks. Each is watched by a {@link Guard}. */
final class TaskTools {
    private TaskTools() {}

    static final String STOPS = " Stops if the player takes damage, a screen opens or closes, the game pauses or time runs out (stopped says why). "
            + "confirmed is checked after the server had time to answer. Off on multiplayer servers unless the player allows it (tools.tasksOnMultiplayer).";

    /** A task's timeout_seconds argument. The longest must end, with its report, before a job's limit (Ticker.MAX_JOB_MS). */
    record Timeout(int defaultSeconds, int maxSeconds) {
        Schema addTo(Schema s) {
            return s.integer("timeout_seconds", "Default " + defaultSeconds + ", max " + maxSeconds + ".");
        }

        /** Checks that tasks are allowed before anything else, so that the model is not told to fix an argument first. */
        ToolResult run(Args a, Preparation task) throws Exception {
            return run(a, Guard::new, task);
        }

        /** @param guard makes the task's guard from its time limit in seconds, for tasks that go on when the player is hurt */
        ToolResult run(Args a, IntFunction<Guard> guard, Preparation task) throws Exception {
            ClientThread.call(() -> {
                Guard.requireAllowed();
                return null;
            });
            Start start = task.prepare();
            int seconds = a.integer("timeout_seconds", defaultSeconds, 1, maxSeconds);
            // The guard's own limit comes first, so that the task can clean up and report.
            return ToolResult.json(Ticker.run(() -> start.start(guard.apply(seconds)), (seconds + 20) * 1000L));
        }
    }

    /** Reads the arguments and whatever else the task needs. Not on the client thread. */
    interface Preparation {
        Start prepare() throws Exception;
    }

    interface Start {
        Ticker.Job<JsonObject> start(Guard guard);
    }

    private static final int MAX_KEEP = 20, MAX_PLACE = 8;

    private static final Timeout TRANSFER = new Timeout(30, 120), RESTOCK = new Timeout(60, 300), CRAFT = new Timeout(60, 300), WALK = new Timeout(60, 300);

    static void register(ToolRegistry r) {
        r.add(Gates.action(Tool.destructive("transfer_items")).title("Transfer items")
                .desc("Moves a number of an item between the open container and the player's inventory, then checks the result: moved is how many "
                        + "arrived (a machine may use them at once: see taken_from_source). Items go to any slot that accepts them; use "
                        + "container_click for a certain slot." + STOPS)
                .schema(TRANSFER.addTo(Schema.of().reqStr("item", "Item id.")
                        .reqInt("count", "How many (1 to 10000).")
                        .reqChoice("to", "Where to.", TransferTask.To.class)))
                .anyThread()
                .handler(a -> TRANSFER.run(a, () -> {
                    Item item = Ctx.item(a.reqStr("item"));
                    int count = a.reqInt("count");
                    if (count < 1 || count > 10_000) throw new ToolException("count must be 1 to 10000.");
                    TransferTask.To to = a.reqChoice("to", TransferTask.To.class);
                    return guard -> new TransferTask(guard, item, count, to);
                })));

        r.add(Gates.action(Tool.destructive("restock")).title("Restock")
                .desc("Tops up items in the player's inventory (hotbar and main slots) from the open container, e.g. keep=[\"minecraft:torch=64\", "
                        + "\"#c:foods=32\"]: takes what is short, as far as the container has it. With put_away=true, also puts the extras of those "
                        + "items into the container; nothing else is touched. items says what there was before and after; short is what is still "
                        + "missing." + STOPS)
                .schema(RESTOCK.addTo(Schema.of().strArray("keep", "What to keep and how many, as \"<item id or #tag>=<count>\" (count 0 to 2304; at most "
                                + MAX_KEEP + "). Their items must not overlap.")
                        .bool("put_away", "Also put extras of these items into the container (default false).")))
                .anyThread()
                .handler(a -> RESTOCK.run(a, () -> {
                    List<RestockTask.Keep> keeps = keeps(a.strList("keep"));
                    boolean putAway = a.bool("put_away", false);
                    return guard -> new RestockTask(guard, keeps, putAway);
                })));

        r.add(Gates.action(Tool.destructive("craft")).title("Craft")
                .desc("Crafts one recipe in the open crafting table, or in the inventory's 2x2 grid when no screen is open, with items from the "
                        + "inventory, and checks each craft. What an earlier craft left in the grid is put away first (cleared_grid_first). Only takes the result if it is the expected item; what is left over goes "
                        + "back to the inventory. For ingredients that have to be made first, craft the steps of craft_plan in order." + STOPS)
                .schema(CRAFT.addTo(Schema.of().reqStr("recipe", "Recipe id (type minecraft:crafting), e.g. minecraft:chest; find it with recipes_search or craft_plan.")
                        .integer("crafts", "How many times to craft it (default 1, max 64). Each makes as many as the recipe's result says.")
                        .recipeSource()))
                .anyThread()
                .handler(a -> CRAFT.run(a, () -> {
                    RecipeView recipe = RecipeSource.from(a).get(a.reqId("recipe"));
                    if (!recipe.type().equals("minecraft:crafting")) throw new ToolException("Only crafting recipes can be crafted, and this is " + recipe.type() + ".");
                    recipe.blocker().ifPresent(why -> {
                        throw new ToolException("This recipe cannot be crafted automatically: " + why + ".");
                    });
                    return guard -> new CraftTask(guard, recipe, a.integer("crafts", 1, 1, 64));
                })));

        r.add(Gates.action(Tool.destructive("go_to")).title("Go to")
                .desc("Goes to a position on foot and checks that the player got there: walks, jumps up one block and across gaps of "
                        + "one, drops up to 3, opens doors and gates by hand, climbs ladders and vines, and swims at the surface (never "
                        + "under water). With dig=true it also digs through blocks (not next to water or lava, under sand or gravel, or "
                        + "through chests and the like), and with place it bridges gaps and builds up with the listed blocks. Avoids lava, "
                        + "fire and other dangerous blocks, pressure plates, tripwires and portals, but not mobs. Needs loaded chunks; for "
                        + "far places use travel. Doors stay open. Also stops when the player looks around or presses a movement, attack "
                        + "or use key." + STOPS)
                .schema(WALK.addTo(way(Schema.of().reqInt("x", "X.").reqInt("y", "Y of the feet.").reqInt("z", "Z.")
                        .integer("range", "How close is close enough, in blocks (default 0, max 10), e.g. 2 to reach a chest."))))
                .anyThread()
                .handler(a -> WALK.run(a, () -> {
                    BlockPos to = Ctx.reqPos(a);
                    int range = a.integer("range", 0, 0, 10);
                    WalkTask.Options options = options(a, false, null);
                    return guard -> new WalkTask(guard, to, range, options);
                })));
    }

    /** The arguments for what a walk may do besides walking. */
    static Schema way(Schema s) {
        return s.bool("dig", "Dig through blocks that are in the way, with the best carried tools (default false).")
                .strArray("place", "Item ids of blocks that may be placed to cross gaps and to get up, e.g. [\"minecraft:cobblestone\", "
                        + "\"minecraft:dirt\"] (default none; at most " + MAX_PLACE + "). They stay where they are placed.")
                .integer("min_durability", "With dig: do not use a tool with this many uses left or fewer (default 2; 0 = use it until it breaks).");
    }

    static WalkTask.Options options(Args a, boolean partWay, @Nullable BlockPos portal) {
        List<String> ids = a.strList("place");
        if (ids.size() > MAX_PLACE) throw new ToolException("At most " + MAX_PLACE + " items in place.");
        List<Item> place = new ArrayList<>();
        for (String id : ids) {
            Item item = Ctx.item(id);
            if (!(item instanceof BlockItem)) throw new ToolException(id + " is not a block that can be placed.");
            place.add(item);
        }
        return new WalkTask.Options(a.bool("dig", false), List.copyOf(place), a.integer("min_durability", 2, 0, 100000), partWay, portal, false);
    }

    /** Reads "spec=count" entries; refuses items that two of them stand for. */
    private static List<RestockTask.Keep> keeps(List<String> specs) {
        if (specs.isEmpty()) throw new ToolException("Give keep, e.g. [\"minecraft:torch=64\"].");
        if (specs.size() > MAX_KEEP) throw new ToolException("At most " + MAX_KEEP + " entries in keep.");
        List<RestockTask.Keep> keeps = new ArrayList<>();
        Set<Item> seen = new HashSet<>();
        for (String spec : specs) {
            int eq = spec.lastIndexOf('=');
            if (eq < 0) throw new ToolException("'" + spec + "' should look like minecraft:torch=64.");
            String what = spec.substring(0, eq).trim();
            int count;
            try {
                count = Integer.parseInt(spec.substring(eq + 1).trim());
            } catch (NumberFormatException e) {
                throw new ToolException("'" + spec + "' should end with =<count>.");
            }
            if (count < 0 || count > 36 * 64) throw new ToolException("The count in '" + spec + "' must be 0 to 2304.");
            Set<Item> items = Regs.items(what);
            if (items.isEmpty()) throw new ToolException(what + " has no items.");
            for (Item i : items)
                if (!seen.add(i)) throw new ToolException(what + " overlaps another entry (" + BuiltInRegistries.ITEM.getKey(i) + "). Give each item once.");
            keeps.add(new RestockTask.Keep(what, Set.copyOf(items), count));
        }
        return keeps;
    }
}
