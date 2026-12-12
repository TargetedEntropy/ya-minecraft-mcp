package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.client.Ticker;
import dev.yamc.mcp.gear.Gear;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Breaks one block within reach with the best carried tool for it: takes the tool in the hand, unless the hand is as
 * good, and mines ({@link MineJob}). It does not mine a block whose drops need a tool that is not carried, nor with a tool
 * that is about to break. The result is the mine job's, with {@code tool}, and {@code problem} if it did not start.
 * Client thread.
 */
final class DigJob implements Ticker.Job<JsonObject> {
    /** Why a block was not mined at all: no carried tool gets its drops, the tools for it are worn, or it is out of reach. */
    enum Problem { NO_TOOL, WORN_TOOLS, NOT_IN_REACH }

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final BlockPos pos;
    private final int minDurability, seconds;
    private @Nullable String tool;
    /** Ticks until mining starts, so that the server knows what is in the hand; -1 before the tool is chosen. */
    private int wait = -1;
    private @Nullable MineJob mining;

    /** @param minDurability a tool with this many uses left or fewer is not used; 0 to use them until they break */
    DigJob(BlockPos pos, int minDurability, int seconds) {
        this.pos = pos;
        this.minDurability = minDurability;
        this.seconds = seconds;
    }

    /** Whether a result says that the block was not mined for this reason. */
    static boolean failedFor(JsonObject result, Problem problem) {
        return result.has("problem") && result.get("problem").getAsString().equals(problem.name());
    }

    @Override
    public JsonObject step() {
        if (mining == null && wait < 0) {
            JsonObject refused = takeTool();
            if (refused != null) return refused;
        }
        if (mining == null) {
            if (wait-- > 0) return null;
            try {
                mining = new MineJob(pos, seconds);
            } catch (ToolException e) {
                return refused(Problem.NOT_IN_REACH, e.getMessage());
            }
            return null;
        }
        JsonObject result = mining.step();
        if (result != null && tool != null) result.addProperty("tool", tool);
        return result;
    }

    /** Takes the best carried tool for the block in the hand. Returns why not, or null. */
    @Nullable
    private JsonObject takeTool() {
        BlockState state = Ctx.level().getBlockState(pos);
        String block = Regs.name(state.getBlock());
        boolean needsTool = state.requiresCorrectToolForDrops();
        List<Gear.Candidate<ItemStack>> ranked = Gear.rank(Inventories.main(player.getInventory()).stream().filter(s -> !s.isEmpty())
                .map(s -> new Gear.Candidate<>(s, s.isCorrectToolForDrops(state), s.getDestroySpeed(state), SurvivalTools.level(s, Enchantments.EFFICIENCY)))
                .toList(), needsTool);
        if (needsTool && (ranked.isEmpty() || !ranked.get(0).correctForDrops()))
            return refused(Problem.NO_TOOL, "nothing carried gets the drops of " + block + ": it needs the right tool (see gear_check)");
        List<ItemStack> usable = ranked.stream().filter(c -> c.correctForDrops() || !needsTool).map(Gear.Candidate::item).filter(this::lasts).toList();
        if (!ranked.isEmpty() && usable.isEmpty())
            return refused(Problem.WORN_TOOLS, "the tools for " + block + " are about to break (min_durability " + minDurability + ")");
        wait = 0;
        if (usable.isEmpty()) return null; // a hand is as good as anything carried
        ItemStack best = usable.get(0);
        tool = Regs.name(best.getItem());
        Hands.Brought brought = Hands.bring(mc, player, s -> s == best);
        if (brought instanceof Hands.Brought.Missing) return refused(Problem.NO_TOOL, "the tool could not be taken in the hand");
        // From the inventory, the server needs a moment to know what is in the hand.
        if (brought instanceof Hands.Brought.Swapped) wait = 2;
        return null;
    }

    private boolean lasts(ItemStack s) {
        return !s.isDamageableItem() || minDurability == 0 || s.getMaxDamage() - s.getDamageValue() > minDurability;
    }

    private static JsonObject refused(Problem problem, String message) {
        JsonObject o = new JsonObject();
        o.addProperty("input_sent", false);
        o.addProperty("confirmed", false);
        o.addProperty("message", message);
        o.addProperty("problem", problem.name());
        return o;
    }

    @Override
    public void end(boolean completed) {
        if (mining != null) mining.end(completed);
    }
}
