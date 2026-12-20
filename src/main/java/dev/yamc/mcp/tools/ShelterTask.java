package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Shuts the player in, as a player in trouble does: digs down a few blocks where it is safe to, then fills with a carried
 * block every place around the feet and the head, and over the head, that is open. Nothing then reaches the player, and
 * there is time to eat, heal or wait for the day. The way on digs out of it. Client thread.
 */
final class ShelterTask extends PhasedTask {
    enum Mode { AUTO, DIG, WALL }

    /** How deep a hole is dug. */
    static final int DEPTH = 3;
    /** Ticks to wait for the player to come down into the block that was dug. */
    private static final int FALL_TICKS = 30;
    /** Blocks used to shut the player in, the commonest first; then planks and logs. */
    private static final List<String> BLOCKS = List.of("minecraft:cobblestone", "minecraft:cobbled_deepslate", "minecraft:netherrack",
            "minecraft:dirt", "minecraft:stone", "minecraft:deepslate", "minecraft:end_stone", "minecraft:blackstone", "minecraft:andesite",
            "minecraft:diorite", "minecraft:granite", "minecraft:tuff", "minecraft:coarse_dirt", "minecraft:sandstone");

    private final LocalPlayer player = Ctx.player();
    private final Level level = Ctx.level();
    private final Mode mode;
    private final @Nullable Item named;
    private final BlockPos start = player.blockPosition();
    private int depth;
    private final List<BlockPos> placed = new ArrayList<>();
    private final List<String> used = new ArrayList<>();
    private @Nullable String whyNotDug;

    /** @param named the block to use, or null for the commonest carried */
    ShelterTask(Guard guard, Mode mode, @Nullable Item named) {
        super(guard);
        this.mode = mode;
        this.named = named;
        if (dev.yamc.mcp.util.McClient.screen(Ctx.mc()) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        if (named != null && !(named instanceof BlockItem)) throw new ToolException(Regs.name(named) + " is not a block.");
        if (named != null && !Hands.carries(player, s -> s.is(named))) throw new ToolException("The player carries no " + Regs.name(named) + ".");
        if (mode == Mode.WALL && block() == null)
            throw new ToolException("The player carries no blocks to wall in with (" + String.join(", ", BLOCKS.subList(0, 4)) + ", planks, ...).");
        if (mode == Mode.DIG && whyNotDig(start) != null) throw new ToolException("Cannot dig down here: " + whyNotDig(start) + ".");
        if (mode == Mode.AUTO && whyNotDig(start) != null && block() == null)
            throw new ToolException("Cannot dig down here (" + whyNotDig(start) + "), and the player carries no blocks to wall in with.");
    }

    /** The block to place next, or null if none is carried. */
    @Nullable
    private Item block() {
        if (named != null) return carried(named) > 0 ? named : null;
        for (String id : BLOCKS) {
            Item item = Ctx.item(id);
            if (carried(item) > 0) return item;
        }
        return Inventories.main(player.getInventory()).stream().filter(s -> s.is(net.minecraft.tags.ItemTags.PLANKS) || s.is(net.minecraft.tags.ItemTags.LOGS))
                .map(ItemStack::getItem).findFirst().orElse(null);
    }

    private int carried(Item item) {
        return Inventories.main(player.getInventory()).stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    /** Why the block under the feet should not be dug, or null. */
    @Nullable
    private String whyNotDig(BlockPos feet) {
        BlockPos below = feet.below();
        BlockState state = level.getBlockState(below);
        if (state.isAir() || !state.getFluidState().isEmpty()) return "there is no block under the feet";
        if (state.getDestroySpeed(level, below) < 0) return Regs.name(state.getBlock()) + " under the feet cannot be broken";
        if (state.hasBlockEntity()) return Regs.name(state.getBlock()) + " under the feet holds something";
        if (!player.onGround()) return "the player is not standing on the ground";
        BlockState under = level.getBlockState(below.below());
        if (under.isAir() || !under.getFluidState().isEmpty())
            return "there is " + (under.isAir() ? "air" : "a fluid") + " under the block under the feet: a drop or a cave";
        // The hole would let water or lava in on the player.
        for (BlockPos p : List.of(below, below.below()))
            for (Direction d : Direction.values())
                if (!level.getFluidState(p.relative(d)).isEmpty()) return "water or lava is beside the block under the feet";
        if (!level.getFluidState(feet).isEmpty()) return "the player is in water or lava";
        return null;
    }

    @Override
    protected Phase begin() {
        if (mode == Mode.WALL) return wall();
        return dig();
    }

    private Phase dig() {
        BlockPos feet = player.blockPosition();
        if (depth >= DEPTH) return wall();
        whyNotDug = whyNotDig(feet);
        if (whyNotDug != null) return depth == 0 && mode == Mode.DIG ? stop("cannot dig down: " + whyNotDug) : wall();
        BlockPos below = feet.below();
        return run(new DigJob(below, 1, 10), result -> {
            if (!result.has("confirmed") || !result.get("confirmed").getAsBoolean()) {
                whyNotDug = result.has("message") ? result.get("message").getAsString() : "the block under the feet did not break";
                return depth == 0 && mode == Mode.DIG ? stop("cannot dig down: " + whyNotDug) : wall();
            }
            return fall(feet.getY(), FALL_TICKS);
        });
    }

    private Phase fall(int from, int ticks) {
        if (player.onGround() && player.getBlockY() < from) {
            depth++;
            return dig();
        }
        if (ticks <= 0) {
            whyNotDug = "the player did not come down into the hole";
            return wall();
        }
        return () -> fall(from, ticks - 1);
    }

    /** Every place around the feet and the head, then over the head, that a monster or an arrow could come through. */
    private List<BlockPos> around() {
        BlockPos feet = player.blockPosition();
        List<BlockPos> out = new ArrayList<>();
        for (int up = 0; up <= 1; up++)
            for (Direction d : Direction.Plane.HORIZONTAL) out.add(feet.above(up).relative(d));
        out.add(feet.above(2));
        return out;
    }

    /**
     * The places to fill, in an order where each has a block beside it to be placed against: around the feet, around the
     * head, then one beside the place over the head if nothing is (out in the open), then over the head.
     */
    private List<BlockPos> toFill() {
        List<BlockPos> out = new ArrayList<>(around());
        BlockPos top = out.remove(out.size() - 1);
        boolean supported = Direction.Plane.HORIZONTAL.stream().anyMatch(d -> !level.getBlockState(top.relative(d)).canBeReplaced());
        if (!supported) out.add(top.relative(Direction.NORTH));
        out.add(top);
        return out;
    }

    private boolean shut(BlockPos p) {
        BlockState s = level.getBlockState(p);
        return s.isCollisionShapeFullBlock(level, p) && s.getFluidState().isEmpty();
    }

    /** Fills the places, worked out once: each one filled changes what the next needs. */
    private Phase wall() {
        return wall(toFill(), 0);
    }

    private Phase wall(List<BlockPos> places, int index) {
        if (index >= places.size()) return done();
        BlockPos p = places.get(index);
        if (shut(p)) return wall(places, index + 1);
        Item item = block();
        if (item == null) return wall(places, index + 1);
        PlaceBlockTask place;
        try {
            place = new PlaceBlockTask(guard, p, item);
        } catch (ToolException e) { // something stands there, nothing to place it against, out of reach
            return wall(places, index + 1);
        }
        return run(place, result -> {
            if (result.get("confirmed").getAsBoolean()) {
                placed.add(p);
                if (!used.contains(Regs.name(item))) used.add(Regs.name(item));
            }
            return wall(places, index + 1);
        });
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> false;
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        o.addProperty("depth", depth);
        if (whyNotDug != null && mode != Mode.WALL) o.addProperty("not_dug_deeper", whyNotDug);
        o.addProperty("blocks_placed", placed.size());
        JsonArray blocks = new JsonArray();
        used.forEach(blocks::add);
        o.add("blocks_used", blocks);
        List<BlockPos> gaps = around().stream().filter(p -> !shut(p)).toList();
        JsonArray left = new JsonArray();
        gaps.forEach(p -> left.add(Json.pos(p)));
        o.add("still_open", left);
        o.add("position", Json.pos(player.blockPosition()));
        o.addProperty("input_sent", depth > 0 || !placed.isEmpty());
        o.addProperty("confirmed", gaps.isEmpty());
        if (stopped != null) o.addProperty("stopped", stopped);
        return o;
    }
}
