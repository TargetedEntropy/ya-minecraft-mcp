package dev.yamc.mcp.loot;

import dev.yamc.mcp.util.Regs;
import dev.yamc.mcp.mcp.ToolException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/** What each kind of loot table is rolled with: as if the player broke, killed, opened or fished it up. Server thread. */
public final class LootContexts {
    private LootContexts() {}

    /**
     * @param block    for block tables: the block's id, or null to find the one with this table
     * @param entityId for entity tables: a loaded entity, or null
     */
    public record Request(ResourceLocation table, ServerLevel level, ServerPlayer player, @Nullable ResourceLocation block, @Nullable Integer entityId) {}

    @FunctionalInterface
    private interface Context {
        void addTo(LootParams.Builder b, Request r);
    }

    /** By the parameters a table takes (their type was renamed in 1.21.2). */
    private static final Map<Object, Context> CONTEXTS = Map.of(
            LootContextParamSets.EMPTY, (b, r) -> {},
            LootContextParamSets.CHEST, (b, r) -> b.withParameter(LootContextParams.ORIGIN, r.player.position())
                    .withParameter(LootContextParams.THIS_ENTITY, r.player),
            LootContextParamSets.FISHING, (b, r) -> b.withParameter(LootContextParams.ORIGIN, r.player.position())
                    .withParameter(LootContextParams.TOOL, r.player.getMainHandItem().copy()),
            LootContextParamSets.BLOCK, LootContexts::block,
            LootContextParamSets.ENTITY, LootContexts::entity);

    /** The parameters to roll a table with, or a ToolException. */
    public static LootParams params(LootTable table, Request r) {
        Context context = CONTEXTS.get(table.getParamSet());
        if (context == null) throw new ToolException("This kind of loot table cannot be simulated. Block, entity, chest and fishing tables can.");
        LootParams.Builder b = new LootParams.Builder(r.level);
        context.addTo(b, r);
        return b.create(table.getParamSet());
    }

    private static void block(LootParams.Builder b, Request r) {
        Block block = r.block == null ? blockWith(r.table) : named(r.block);
        b.withParameter(LootContextParams.BLOCK_STATE, block.defaultBlockState())
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(BlockPos.containing(r.player.position())))
                .withParameter(LootContextParams.TOOL, r.player.getMainHandItem().copy())
                .withParameter(LootContextParams.THIS_ENTITY, r.player);
    }

    private static Block named(ResourceLocation id) {
        if (!BuiltInRegistries.BLOCK.containsKey(id)) throw new ToolException("Unknown block '" + id + "'.");
        return Regs.value(BuiltInRegistries.BLOCK, id);
    }

    private static Block blockWith(ResourceLocation table) {
        List<Block> blocks = BuiltInRegistries.BLOCK.stream().filter(b -> table.equals(Regs.lootTable(b))).limit(2).toList();
        if (blocks.size() != 1)
            throw new ToolException((blocks.isEmpty() ? "No block uses" : "Several blocks use") + " this table. Give block, the id of the block to break.");
        return blocks.get(0);
    }

    private static void entity(LootParams.Builder b, Request r) {
        if (r.entityId == null) throw new ToolException("This is an entity's table: give entity_id, a loaded entity of that kind (from nearby_entities).");
        Entity e = r.level.getEntity(r.entityId);
        if (e == null) throw new ToolException("No entity with that id in this dimension on the server.");
        b.withParameter(LootContextParams.THIS_ENTITY, e).withParameter(LootContextParams.ORIGIN, e.position())
                .withParameter(LootContextParams.DAMAGE_SOURCE, r.level.damageSources().playerAttack(r.player))
                .withOptionalParameter(LootContextParams.ATTACKING_ENTITY, r.player)
                .withOptionalParameter(LootContextParams.DIRECT_ATTACKING_ENTITY, r.player)
                .withOptionalParameter(LootContextParams.LAST_DAMAGE_PLAYER, r.player);
    }
}
