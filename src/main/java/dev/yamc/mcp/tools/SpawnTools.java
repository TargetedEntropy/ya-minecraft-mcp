package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import dev.yamc.mcp.util.Paging;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Where hostile mobs might spawn. */
final class SpawnTools {
    private SpawnTools() {}

    static void register(ToolRegistry r) {
        r.add(Tool.reading("spawn_check", Tool.From.CLIENT).title("Find dark spots")
                .desc("Spots in a box (max 32768 blocks) where hostile mobs might spawn, nearest first: room for a zombie-sized mob on a block mobs "
                        + "can spawn on, with block light low enough for this dimension. when=always, or night for spots under the sky. These are "
                        + "likely spots, not certain ones: mobs also have rules of their own (biome, height, slime chunks, distance to the player), "
                        + "and mods can change them. Show spots to the player with highlight.")
                .schema(Box.schema(12, 15).paging(50))
                .handler(a -> ToolResult.json(spawnCheck(a))));
    }

    private static JsonObject spawnCheck(Args a) {
        Box box = Box.from(a, 12, 15, 32_768);
        ClientLevel l = Ctx.level();
        BlockPos player = Ctx.player().blockPosition();
        int limit = l.dimensionType().monsterSpawnBlockLightLimit();
        record Spot(BlockPos pos, int blockLight, boolean always) {}
        List<Spot> spots = new ArrayList<>();
        int unloaded = 0;
        for (BlockPos p : box.blocks()) {
            if (!l.isLoaded(p)) {
                unloaded++;
                continue;
            }
            BlockPos below = p.below();
            if (!l.getBlockState(below).isValidSpawn(l, below, Mc.zombie()) || !empty(l, p) || !empty(l, p.above())) continue;
            int light = l.getBrightness(LightLayer.BLOCK, p);
            if (light <= limit) spots.add(new Spot(p.immutable(), light, l.getBrightness(LightLayer.SKY, p) == 0));
        }
        spots.sort(Comparator.comparingDouble(s -> s.pos.distSqr(player)));
        JsonObject o = Paging.page(spots, a, s -> {
            JsonObject j = Json.pos(s.pos);
            j.addProperty("block_light", s.blockLight);
            j.addProperty("when", s.always ? "always" : "night");
            return j;
        });
        o.addProperty("max_block_light_for_spawning", limit);
        o.addProperty("always", spots.stream().filter(Spot::always).count());
        if (unloaded > 0) o.addProperty("unloaded_blocks", unloaded);
        return o;
    }

    private static boolean empty(ClientLevel l, BlockPos p) {
        BlockState s = l.getBlockState(p);
        return NaturalSpawner.isValidEmptySpawnBlock(l, p, s, s.getFluidState(), Mc.zombie());
    }
}
