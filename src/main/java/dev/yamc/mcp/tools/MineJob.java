package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.client.Ticker;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Breaks one block with the held tool: looks at it and mines until it breaks or time runs out, and then waits until the
 * server had time to put it back. Client thread.
 */
final class MineJob implements Ticker.Job<JsonObject> {
    private final Minecraft mc = Ctx.mc();
    private final BlockPos pos;
    private final BlockState state;
    private final String blockId;
    private final Direction face;
    private final long deadline;
    private int ticks;
    /** Ticks left to see whether the server puts the block back; -1 while mining. */
    private int settle = -1;

    /** Starts to mine, or fails if the block is air or out of reach. */
    MineJob(BlockPos pos, int timeoutSeconds) {
        this.pos = pos;
        LocalPlayer p = Ctx.player();
        Ctx.requireUnpaused();
        state = Ctx.level().getBlockState(pos);
        if (state.isAir()) throw new ToolException("Block at " + pos.toShortString() + " is already air.");
        if (!inReach(p, pos)) throw new ToolException("Block is out of reach (" + Json.round(distance(p, pos)) + " > " + p.blockInteractionRange() + ").");
        blockId = Regs.name(state.getBlock());
        p.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(pos));
        face = Interaction.faceToward(p, pos);
        mc.gameMode.startDestroyBlock(pos, face);
        deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
    }

    private static double distance(LocalPlayer p, BlockPos pos) {
        return p.getEyePosition().distanceTo(Vec3.atCenterOf(pos));
    }

    static boolean inReach(LocalPlayer p, BlockPos pos) {
        return distance(p, pos) <= p.blockInteractionRange() + 0.5;
    }

    @Override
    public JsonObject step() {
        LocalPlayer pl = mc.player;
        if (pl == null || mc.level == null) return result(false, "left world");
        BlockState now = mc.level.getBlockState(pos);
        if (settle >= 0) {
            // Sand or gravel from above can fall into its place at once: that is not the server putting it back.
            if (now.is(state.getBlock()) && !(state.getBlock() instanceof net.minecraft.world.level.block.FallingBlock))
                return result(false, "the server put the block back (protected area, or out of reach?)");
            return settle-- > 0 ? null : result(true, "broken");
        }
        ticks++;
        // Not always air: water flows in, and ice turns into it.
        if (!now.is(state.getBlock())) {
            mc.gameMode.stopDestroyBlock();
            settle = Effects.settleTicks();
            return null;
        }
        if (System.currentTimeMillis() > deadline) return result(false, "timeout (wrong tool or unbreakable?)");
        pl.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(pos));
        mc.gameMode.continueDestroyBlock(pos, face);
        Mc.swing(pl, InteractionHand.MAIN_HAND);
        return null;
    }

    @Override
    public void end(boolean completed) {
        if (mc.gameMode != null) mc.gameMode.stopDestroyBlock();
    }

    private JsonObject result(boolean ok, String message) {
        JsonObject o = new JsonObject();
        o.addProperty("success", ok);
        o.addProperty("input_sent", true);
        o.addProperty("confirmed", ok);
        o.addProperty("message", message);
        o.addProperty("block", blockId);
        o.addProperty("ticks", ticks);
        return o;
    }
}
