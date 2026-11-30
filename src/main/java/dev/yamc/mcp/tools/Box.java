package dev.yamc.mcp.tools;

import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.ToolException;
import net.minecraft.core.BlockPos;

/** A box of blocks given as two corners, or as a cube around the player. Both corners are inside it. */
record Box(BlockPos min, BlockPos max) {
    static Schema schema(int defaultRadius, int maxRadius) {
        return Schema.of().integer("x1", "Corner 1 X").integer("y1", "Corner 1 Y").integer("z1", "Corner 1 Z")
                .integer("x2", "Corner 2 X").integer("y2", "Corner 2 Y").integer("z2", "Corner 2 Z")
                .integer("radius", "Alternative to corners: cube radius around player (default " + defaultRadius + ", max " + maxRadius + ").");
    }

    /** Client thread. */
    static Box from(Args a, int defaultRadius, int maxRadius, int maxVolume) {
        Box b;
        if (a.has("x1")) {
            BlockPos c1 = new BlockPos(a.reqInt("x1"), a.reqInt("y1"), a.reqInt("z1"));
            BlockPos c2 = new BlockPos(a.reqInt("x2"), a.reqInt("y2"), a.reqInt("z2"));
            b = new Box(new BlockPos(Math.min(c1.getX(), c2.getX()), Math.min(c1.getY(), c2.getY()), Math.min(c1.getZ(), c2.getZ())),
                    new BlockPos(Math.max(c1.getX(), c2.getX()), Math.max(c1.getY(), c2.getY()), Math.max(c1.getZ(), c2.getZ())));
        } else {
            int r = a.integer("radius", defaultRadius, 0, maxRadius);
            BlockPos c = Ctx.player().blockPosition();
            b = new Box(c.offset(-r, -r, -r), c.offset(r, r, r));
        }
        if (b.volume() > maxVolume || b.volume() < 0) throw new ToolException("Box too large (" + b.volume() + " blocks, max " + maxVolume + ").");
        return b;
    }

    int sizeX() {
        return max.getX() - min.getX() + 1;
    }

    int sizeY() {
        return max.getY() - min.getY() + 1;
    }

    int sizeZ() {
        return max.getZ() - min.getZ() + 1;
    }

    long volume() {
        return (long) sizeX() * sizeY() * sizeZ();
    }

    Iterable<BlockPos> blocks() {
        return BlockPos.betweenClosed(min, max);
    }
}
