package dev.yamc.mcp.memory;

import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.platform.Settings;
import dev.yamc.mcp.util.Mc;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.TreeMap;

/** Works out which block an opened container screen belongs to, and remembers what it holds when it closes. Client thread. */
public final class ContainerTracker {
    private ContainerTracker() {}

    /** A screen that opens later than this after a block was used is not that block's. */
    private static final long OPEN_WITHIN_MS = 5000;

    private record Used(BlockPos pos, long time) {}

    /** The container screen that is open and what it belongs to. */
    private record Open(AbstractContainerScreen<?> screen, String dimension, BlockPos pos, BlockState state) {}

    private static @Nullable Used used;
    private static @Nullable Open open;

    /** The player, or a tool, used a block. */
    public static void blockUsed(BlockPos pos) {
        used = new Used(pos.immutable(), System.currentTimeMillis());
    }

    public static void screenOpening(Screen screen) {
        if (!(screen instanceof AbstractContainerScreen<?> s) || !Settings.REMEMBER_CONTAINERS.get()) return;
        Minecraft mc = Minecraft.getInstance();
        Used u = used;
        used = null; // one use opens one screen
        if (mc.player == null || mc.level == null || s.getMenu() == mc.player.inventoryMenu) return;
        if (u == null || System.currentTimeMillis() - u.time > OPEN_WITHIN_MS || WorldId.current() == null) return;
        // Crafting tables and the like keep nothing. The ender chest does, but not in its block entity.
        if (mc.level.getBlockEntity(u.pos) == null) return;
        BlockState state = mc.level.getBlockState(u.pos);
        open = new Open(s, Mc.id(mc.level.dimension()).toString(), first(u.pos, state), state);
    }

    public static void screenClosing(Screen screen) {
        Open o = open;
        if (o == null || o.screen != screen) return;
        open = null;
        Map<String, Integer> items = contents(o.screen);
        if (items == null) return;
        try {
            WorldStore store = WorldMemory.store();
            store.see(container(o, items));
            store.save().whenComplete((done, e) -> {
                if (e != null) YamcMcp.LOGGER.warn("Could not save a container's contents", e);
            });
        } catch (ToolException e) { // no tool is waiting for it
            YamcMcp.LOGGER.warn("Could not remember a container's contents: {}", e.getMessage());
        }
    }

    public static void loggingOut() {
        used = null;
        open = null;
    }

    /** What is in the container's own slots, or null if it has none. */
    @Nullable
    private static Map<String, Integer> contents(AbstractContainerScreen<?> screen) {
        Map<String, Integer> items = new TreeMap<>();
        boolean any = false;
        // The screen keeps its menu after the player's is reset.
        for (Slot slot : screen.getMenu().slots) {
            if (slot.container instanceof Inventory) continue;
            any = true;
            ItemStack stack = slot.getItem();
            if (!stack.isEmpty()) items.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Integer::sum);
        }
        return any ? items : null;
    }

    private static WorldStore.Container container(Open o, Map<String, Integer> items) {
        String block = BuiltInRegistries.BLOCK.getKey(o.state.getBlock()).toString(), title = o.screen.getTitle().getString();
        long now = System.currentTimeMillis();
        return o.state.is(Blocks.ENDER_CHEST) ? new WorldStore.Container(null, 0, 0, 0, block, title, now, items)
                : new WorldStore.Container(o.dimension, o.pos.getX(), o.pos.getY(), o.pos.getZ(), block, title, now, items);
    }

    /** A double chest counts as one container, at the lower of its two positions. */
    private static BlockPos first(BlockPos pos, BlockState state) {
        if (!(state.getBlock() instanceof ChestBlock) || state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) return pos;
        BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
        return pos.compareTo(other) <= 0 ? pos : other;
    }

    /** Whether a remembered container is certainly gone: its block is loaded and is now another one. */
    public static boolean gone(WorldStore.Container c) {
        Level l = Minecraft.getInstance().level;
        if (l == null || c.dimension() == null || !Mc.id(l.dimension()).toString().equals(c.dimension())) return false;
        BlockPos pos = new BlockPos(c.x(), c.y(), c.z());
        return l.isLoaded(pos) && !BuiltInRegistries.BLOCK.getKey(l.getBlockState(pos).getBlock()).toString().equals(c.block());
    }
}
