package dev.yamc.mcp.tasks;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.BasePressurePlateBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/**
 * Which blocks of a level can be walked through and stood on, as it is now. On the thread of the level.
 *
 * @param portal a portal block that the way may end in, or null: other portals are never walked into
 * @param clouds clouds that may hurt, as they are when the way is planned: it goes around them if it can
 * @param avoid  places the way must not go through: where a walk on the same trip found it shut
 */
public record WalkableTerrain(Level level, @Nullable BlockPos portal, java.util.List<Cloud> clouds, Set<BlockPos> avoid) implements PathFinder.World {
    /** A cloud on the ground that does something to who stands in it: a dragon's breath, a lingering potion. */
    public record Cloud(double x, double y, double z, double radius) {
        /**
         * Whether someone with the feet at a place is in it: it is half a block high, the player nearly two, and wider
         * than a point; and clouds grow.
         */
        public boolean covers(double px, double py, double pz) {
            return near(px, py, pz, 0.7);
        }

        /** Whether a place is in it or within a distance of its edge. */
        public boolean near(double px, double py, double pz, double margin) {
            double dx = px - x, dz = pz - z, reach = radius + margin;
            return py > y - 1.9 && py < y + 0.6 && dx * dx + dz * dz <= reach * reach;
        }
    }

    private static final double IN_CLOUD = 24;

    /** Harmful, slowing, a likely trap, or leading to another dimension. Nothing to walk through or on. */
    private static final Set<Block> AVOIDED = Set.of(Blocks.MAGMA_BLOCK, Blocks.CACTUS, Blocks.SWEET_BERRY_BUSH, Blocks.WITHER_ROSE,
            Blocks.POWDER_SNOW, Blocks.COBWEB, Blocks.POINTED_DRIPSTONE, Blocks.TRIPWIRE, Blocks.NETHER_PORTAL, Blocks.END_PORTAL, Blocks.END_GATEWAY);

    public WalkableTerrain(Level level) {
        this(level, null);
    }

    public WalkableTerrain(Level level, @Nullable BlockPos portal) {
        this(level, portal, java.util.List.of(), Set.of());
    }

    /** Whether this is a portal that takes the player to another dimension by walking into it. */
    public static boolean isPortal(BlockState s) {
        return s.is(Blocks.NETHER_PORTAL) || s.is(Blocks.END_PORTAL);
    }

    @Override
    public PathFinder.Cell at(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.isLoaded(pos) || avoid.contains(pos)) return PathFinder.Cell.BLOCKED;
        BlockState s = level.getBlockState(pos);
        // The portal that was asked for, and the rest of it: the blocks beside and above it.
        if (portal != null && isPortal(s) && s.is(level.getBlockState(portal).getBlock()) && pos.distManhattan(portal) <= 4) return PathFinder.Cell.PORTAL;
        if (s.is(Blocks.WATER)) return PathFinder.Cell.WATER; // not a bubble column, nor a block that only holds water
        if (avoided(s)) return PathFinder.Cell.BLOCKED;
        if (s.getBlock() instanceof DoorBlock d) return d.type().canOpenByHand() || !isClosedDoor(s) ? PathFinder.Cell.DOOR : PathFinder.Cell.BLOCKED;
        if (s.getBlock() instanceof FenceGateBlock) return PathFinder.Cell.DOOR;
        if (s.is(BlockTags.CLIMBABLE) && !s.is(Blocks.SCAFFOLDING)) return PathFinder.Cell.CLIMB;
        // Sand or gravel over air or lava: the next block update (a step, a block dug beside) drops it and who stands on it.
        if (s.getBlock() instanceof FallingBlock && FallingBlock.isFree(level.getBlockState(pos.below()))) return PathFinder.Cell.BLOCKED;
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
        // The frame of an end portal is the lowest that counts.
        return wide && box.maxY >= 0.8 && box.maxY <= 1 ? PathFinder.Cell.FLOOR : PathFinder.Cell.BLOCKED;
    }

    /** As many steps as a player would go around to keep a block away from what hurts. */
    private static final double BESIDE_HARM = 8;

    /** Whether touching this hurts, though it is not in the way: its block reaches the player who stands beside it, off the middle. */
    private static boolean hurtsBeside(BlockState s) {
        return s.getFluidState().is(FluidTags.LAVA) || s.getBlock() instanceof BaseFireBlock || s.is(Blocks.SWEET_BERRY_BUSH)
                || s.is(Blocks.CACTUS) || s.is(Blocks.WITHER_ROSE) || s.getBlock() instanceof CampfireBlock;
    }

    @Override
    public double risk(int x, int y, int z) {
        // A block more than where it hurts: the walker cuts corners, and the cloud may grow on the way.
        for (Cloud c : clouds) if (c.near(x + 0.5, y, z + 0.5, 2)) return IN_CLOUD;
        // Also at the corners: off the middle both ways, the player's corner is in that block. And down to two below the
        // side: on an edge over a lava sea one knock (a fireball, an arrow, a slip) is the player's death.
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                for (int up = -2; up <= 1; up++)
                    if ((dx != 0 || dz != 0) && hurtsBeside(level.getBlockState(new BlockPos(x + dx, y + up, z + dz)))) return BESIDE_HARM;
        return 0;
    }

    /**
     * Whether a block may be dug away to get through: one that breaks, holds nothing, and has no water or lava beside
     * or above it, nor sand or gravel above that would fall.
     */
    @Override
    public boolean canDig(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.isLoaded(pos) || avoid.contains(pos)) return false;
        BlockState s = level.getBlockState(pos);
        if (s.isAir() || !s.getFluidState().isEmpty() || s.hasBlockEntity() || s.getDestroySpeed(level, pos) < 0 || isPortal(s)) return false;
        if (level.getBlockState(pos.above()).getBlock() instanceof FallingBlock) return false;
        for (Direction d : Direction.values())
            if (d != Direction.DOWN && !level.getFluidState(pos.relative(d)).isEmpty()) return false;
        return true;
    }

    /** Whether a block may be placed here to stand on: where there is nothing, or water, and not high over the ground. */
    @Override
    public boolean canPlace(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.isLoaded(pos)) return false;
        BlockState s = level.getBlockState(pos);
        FluidState fluid = s.getFluidState();
        return s.canBeReplaced() && (fluid.isEmpty() || fluid.is(FluidTags.WATER)) && !(s.getBlock() instanceof BaseFireBlock) && worthBridging(pos);
    }

    /** How far below a bridge the ground or a lake may be. */
    private static final int MAX_BRIDGE_HEIGHT = 12;
    /** How far apart the two sides of a chasm may be for a bridge high above its floor. */
    private static final int MAX_BRIDGE_SPAN = 16;

    /**
     * Whether a bridge here is over something near below, over nothing at all (the void), between two sides that are
     * near, or under a roof, as in a cave or the Nether, where ledges are crossed: not high in the open air off a
     * mountain, where the way is down, and a bridge takes every block carried and ends in the sky.
     */
    private boolean worthBridging(BlockPos pos) {
        if (!level.canSeeSky(pos)) return true;
        BlockPos.MutableBlockPos below = pos.mutable();
        int bottom = dev.yamc.mcp.util.Mc.minY(level);
        for (int down = 1; pos.getY() - down >= bottom; down++) {
            below.setY(pos.getY() - down);
            if (!level.getBlockState(below).isAir()) return down <= MAX_BRIDGE_HEIGHT || spans(pos);
        }
        return true;
    }

    /** Whether there is ground at this height on both sides, along x or along z. */
    private boolean spans(BlockPos pos) {
        return sideNear(pos, 1, 0) && sideNear(pos, -1, 0) || sideNear(pos, 0, 1) && sideNear(pos, 0, -1);
    }

    private boolean sideNear(BlockPos pos, int dx, int dz) {
        for (int n = 1; n <= MAX_BRIDGE_SPAN; n++) {
            BlockPos side = pos.offset(dx * n, 0, dz * n);
            if (level.isLoaded(side) && !level.getBlockState(side).canBeReplaced()) return true;
        }
        return false;
    }

    /** Whether this is a door or gate that is closed. */
    public static boolean isClosedDoor(BlockState s) {
        return s.getBlock() instanceof DoorBlock && !s.getValue(DoorBlock.OPEN)
                || s.getBlock() instanceof FenceGateBlock && !s.getValue(FenceGateBlock.OPEN);
    }
}
