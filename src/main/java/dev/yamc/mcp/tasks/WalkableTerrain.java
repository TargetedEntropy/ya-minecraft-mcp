package dev.yamc.mcp.tasks;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.BasePressurePlateBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Set;

/** Which blocks of a level can be walked through and stood on, as it is now. On the thread of the level. */
public record WalkableTerrain(Level level) implements PathFinder.World {
    /** Harmful, slowing, a likely trap, or leading to another dimension. Nothing to walk through or on. */
    private static final Set<Block> AVOIDED = Set.of(Blocks.MAGMA_BLOCK, Blocks.CACTUS, Blocks.SWEET_BERRY_BUSH, Blocks.WITHER_ROSE,
            Blocks.POWDER_SNOW, Blocks.COBWEB, Blocks.POINTED_DRIPSTONE, Blocks.TRIPWIRE, Blocks.NETHER_PORTAL, Blocks.END_PORTAL, Blocks.END_GATEWAY);

    @Override
    public PathFinder.Cell at(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.isLoaded(pos)) return PathFinder.Cell.BLOCKED;
        BlockState s = level.getBlockState(pos);
        if (avoided(s)) return PathFinder.Cell.BLOCKED;
        if (s.getBlock() instanceof DoorBlock d) return d.type().canOpenByHand() || !isClosedDoor(s) ? PathFinder.Cell.DOOR : PathFinder.Cell.BLOCKED;
        if (s.getBlock() instanceof FenceGateBlock) return PathFinder.Cell.DOOR;
        return shape(s.getCollisionShape(level, pos));
    }

    private static boolean avoided(BlockState s) {
        Block b = s.getBlock();
        return !s.getFluidState().isEmpty() || AVOIDED.contains(b) || b instanceof BaseFireBlock || b instanceof CampfireBlock
                || b instanceof BasePressurePlateBlock;
    }

    private static PathFinder.Cell shape(VoxelShape shape) {
        if (shape.isEmpty()) return PathFinder.Cell.OPEN;
        AABB box = shape.bounds();
        if (box.maxY <= 0.2) return PathFinder.Cell.OPEN; // a carpet: the floor is below it
        boolean wide = box.getXsize() >= 0.87 && box.getZsize() >= 0.87;
        // Not lower ones such as slabs, where the feet would be at half a block; nor fences, which are too high to jump on.
        return wide && box.maxY >= 0.87 && box.maxY <= 1 ? PathFinder.Cell.FLOOR : PathFinder.Cell.BLOCKED;
    }

    /** Whether this is a door or gate that is closed. */
    public static boolean isClosedDoor(BlockState s) {
        return s.getBlock() instanceof DoorBlock && !s.getValue(DoorBlock.OPEN)
                || s.getBlock() instanceof FenceGateBlock && !s.getValue(FenceGateBlock.OPEN);
    }
}
