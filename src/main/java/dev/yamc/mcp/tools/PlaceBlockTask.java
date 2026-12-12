package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.client.EventLog;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * Places an item's block at a position, like a player: selects the item, looks at a block next to the position, sneaks
 * (so that a chest or a door there is not used instead) and clicks it. Then checks what is there. Client thread.
 */
final class PlaceBlockTask extends PhasedTask {
    /** Longest to wait for the player to sneak: normally one or two ticks. */
    private static final int SNEAK_TICKS = 20;

    /** A block next to the position, and the side of it to click. */
    private record Support(BlockPos pos, Direction face, Vec3 point, double distance, boolean seen) {
        BlockHitResult hit() {
            return new BlockHitResult(point, face, pos, false);
        }
    }

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final Level level = Ctx.level();
    private final BlockPos pos;
    private final Item item;
    private final int slot;
    private final Support support;
    private final BlockState before;
    private final int countBefore;
    private final long seq = EventLog.latest();
    private final JsonObject result = new JsonObject();
    private @Nullable HeldKeys sneak;

    /** @param item what to place, or null for what the player holds */
    PlaceBlockTask(Guard guard, BlockPos pos, @Nullable Item item) {
        super(guard);
        this.pos = pos;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        if (item == null && player.getMainHandItem().isEmpty()) throw new ToolException("The main hand is empty. Give item, or select one (select_slot).");
        this.item = item == null ? player.getMainHandItem().getItem() : item;
        before = level.getBlockState(pos);
        if (this.item instanceof BlockItem b && before.is(b.getBlock())) throw new ToolException("There is already " + Regs.name(before.getBlock()) + " at " + pos.toShortString() + ".");
        if (!before.canBeReplaced()) throw new ToolException("There is " + Regs.name(before.getBlock()) + " at " + pos.toShortString() + ". Break it first (mine_block).");
        slot = hotbarSlot();
        support = support();
        countBefore = count();
    }

    /** The hotbar slot with the item, the selected one first. */
    private int hotbarSlot() {
        Inventory inv = player.getInventory();
        List<ItemStack> main = Inventories.main(inv);
        int selected = Inventories.selected(inv);
        if (main.get(selected).is(item)) return selected;
        for (int i = 0; i < 9; i++) if (main.get(i).is(item)) return i;
        for (int i = 9; i < main.size(); i++)
            if (main.get(i).is(item)) throw new ToolException("The " + Regs.name(item) + " is in inventory slot " + i + ", not in the hotbar. Move it there first: "
                    + "container_click with slot=" + i + ", click_type=swap and button=<hotbar slot 0-8>.");
        throw new ToolException("The player carries no " + Regs.name(item) + ".");
    }

    private int count() {
        return Inventories.main(player.getInventory()).stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    /** The side of a neighbouring block to click: one the player can see if there is one, and of those the nearest. */
    private Support support() {
        Vec3 eye = player.getEyePosition();
        double reach = player.blockInteractionRange();
        List<Support> all = Stream.of(Direction.values()).map(d -> {
            BlockPos next = pos.relative(d);
            if (level.getBlockState(next).canBeReplaced()) return Optional.<Support>empty(); // air, water, grass: nothing to click
            Direction face = d.getOpposite();
            Vec3 point = Vec3.atCenterOf(next).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
            return Optional.of(new Support(next, face, point, eye.distanceTo(point), sees(eye, point, next, face)));
        }).flatMap(Optional::stream).toList();
        if (all.isEmpty()) throw new ToolException("There is no block next to " + pos.toShortString() + " to place it against: blocks cannot be placed in mid-air. "
                + "Place one next to an existing block first.");
        return all.stream().filter(s -> s.distance <= reach).min(Comparator.comparing((Support s) -> !s.seen).thenComparingDouble(Support::distance))
                .orElseThrow(() -> new ToolException("It is out of reach: the nearest block to place it against is "
                        + Json.round(all.stream().mapToDouble(Support::distance).min().orElse(0)) + " blocks away and the player reaches " + reach + ". Go closer (go_to)."));
    }

    /** Whether a line from the eyes to the point on that side of the block reaches it first. */
    private boolean sees(Vec3 eye, Vec3 point, BlockPos block, Direction face) {
        Vec3 inside = point.subtract(face.getStepX() * 0.01, face.getStepY() * 0.01, face.getStepZ() * 0.01);
        BlockHitResult hit = level.clip(new ClipContext(eye, inside, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(block) && hit.getDirection() == face;
    }

    @Override
    protected Phase begin() {
        Inventories.select(player.getInventory(), slot);
        player.lookAt(EntityAnchorArgument.Anchor.EYES, support.point);
        // Riding, sneaking would make the player get off.
        if (!player.isPassenger()) sneak = HeldKeys.hold(List.of(mc.options.keyShift));
        return () -> click(SNEAK_TICKS); // the next tick: the server then knows the item, the view and the sneaking
    }

    private Phase click(int left) {
        if (sneak != null && !player.isShiftKeyDown()) {
            if (left <= 0) return stop("the player did not start to sneak");
            sneak.press();
            return () -> click(left - 1);
        }
        if (!player.getMainHandItem().is(item)) return stop("the item is no longer in the hand");
        InteractionResult onBlock = mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, support.hit());
        // Like the game: an item that does nothing to the block is then used by itself. A bucket is emptied that way,
        // where the player looks.
        boolean byItself = onBlock == InteractionResult.PASS && !player.getMainHandItem().isEmpty();
        Interaction.result(player, InteractionHand.MAIN_HAND, byItself ? mc.gameMode.useItem(player, InteractionHand.MAIN_HAND) : onBlock, result);
        result.addProperty("input_sent", true);
        return done();
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> {
            if (sneak != null) sneak.close();
            return false;
        };
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        BlockState after = level.getBlockState(pos);
        boolean placed = item instanceof BlockItem b ? after.is(b.getBlock()) : !after.equals(before);
        result.addProperty("item", Regs.name(item));
        result.add("pos", Json.pos(pos));
        result.add("against", Json.pos(support.pos));
        result.addProperty("face", support.face.getName());
        if (!support.seen) result.addProperty("face_seen", false);
        result.addProperty("block_before", Regs.name(before.getBlock()));
        result.addProperty("block_after", Regs.name(after.getBlock()));
        if (mc.player == player) result.addProperty("used", countBefore - count());
        if (!result.has("input_sent")) result.addProperty("input_sent", false);
        result.addProperty("confirmed", placed);
        if (stopped != null) result.addProperty("stopped", stopped);
        else if (!placed) result.addProperty("note", "The block is not there. Something may be in the way (an entity, or the player standing there), "
                + "the item may not be placeable there, or the server refused it"
                + (support.seen ? "." : ": the player could not see the side that was clicked, which some servers refuse. Stand where it can be seen."));
        result.addProperty("seq", seq);
        return result;
    }
}
