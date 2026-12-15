package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;

/** Things done from a distance, for the Nether and the End: shooting, throwing eyes of ender, and watching the dragon. */
final class RangedTools {
    private RangedTools() {}

    private static final TaskTools.Timeout SHOOT = new TaskTools.Timeout(60, 300), EYE = new TaskTools.Timeout(30, 120);
    /** How far around the middle of the End its crystals and exit portal are looked for. */
    private static final int ISLAND = 96;

    /** The reading tool: in the player's group, so that it is there when actions are off. */
    static void registerReading(ToolRegistry r) {
        r.add(Tool.reading("dragon_status", Tool.From.CLIENT).title("Ender dragon status")
                .desc("In the End: the end crystals that are left, nearest first (in_cage: inside iron bars, which have to be broken or "
                        + "shot through a gap), the dragon's health, what it is doing (phase) and whether it sits on the fountain (perched: "
                        + "then arrows do not hurt it, but melee does), and whether the exit portal is open. Only what is loaded around "
                        + "the player is seen: crystals_seen can be fewer than there are. Destroy the crystals first (shoot): they heal "
                        + "the dragon, and one that explodes next to the player hurts.")
                .schema(Schema.of())
                .handler(a -> ToolResult.json(dragonStatus())));
    }

    static void register(ToolRegistry r) {
        r.add(Gates.action(Tool.destructive("shoot")).title("Shoot")
                .desc("Shoots a carried bow or crossbow at a mob or a position: takes it in the hand, draws fully, aims above the target "
                        + "for the arrow's fall and ahead of it for its movement, lets go, and watches whether the target was hurt (hits). "
                        + "Give entity_id (from nearby_entities), or type for the nearest of that kind within " + ShootTask.RANGE
                        + " blocks, or x, y, z (e.g. a block to hit). Up to shots arrows, until the target is dead. It stops when "
                        + "no arrow gets to the target from where the player stands (a wall, a fence, a cage; the flight of the arrow is checked, so a crystal on a pillar is hit from far enough away), does not move the player, "
                        + "and shoots at another player only when given by player (a name) or entity_id and the player has allowed "
                        + "it (tools.attackPlayers, off by default). Like attack it goes on when "
                        + "the player is hurt, until health is at or below min_health. Also stops if a screen opens or closes, the game "
                        + "pauses or time runs out. Off on multiplayer servers unless the player allows it (tools.tasksOnMultiplayer).")
                .schema(SHOOT.addTo(Schema.of().integer("entity_id", "The target's entity id.")
                        .str("type", "Entity type id, e.g. minecraft:blaze or minecraft:end_crystal: the nearest one.")
                        .str("player", "A player's name, if tools.attackPlayers allows it.")
                        .number("x", "Or a position to shoot at: X.").number("y", "Y.").number("z", "Z.")
                        .integer("shots", "How many arrows at most (default 1, max " + ShootTask.MAX_SHOTS + ").")
                        .number("min_health", "Stop when the player's health is at or below this (default 8 = 4 hearts; 0 = go on to the death).")))
                .anyThread()
                .handler(a -> SHOOT.run(a, seconds -> Guard.downTo(seconds, (float) HandTools.minHealth(a)), () -> {
                    float minHealth = (float) HandTools.minHealth(a);
                    int shots = a.integer("shots", 1, 1, ShootTask.MAX_SHOTS);
                    boolean place = a.has("x") || a.has("y") || a.has("z"), mob = a.has("entity_id") || a.has("type") || a.has("player");
                    if (place == mob) throw new ToolException("Give entity_id, or type, or x, y and z.");
                    if (a.has("entity_id") && a.has("type")) throw new ToolException("Give entity_id or type, not both.");
                    Vec3 point = place ? new Vec3(a.reqDbl("x"), a.reqDbl("y"), a.reqDbl("z")) : null;
                    return guard -> new ShootTask(guard, place ? null : target(a), point, shots, minHealth);
                })));

        r.add(Gates.action(Tool.destructive("eye_throw")).title("Throw an eye of ender")
                .desc("Throws a carried eye of ender and watches it: yaw, compass and direction say which way the nearest stronghold "
                        + "is (from, flew_to). With an earlier throw in the same world, from another place (the last few are kept, and the one that crosses at the widest angle is used), stronghold_estimate is "
                        + "where the two directions cross: throw, go a few hundred blocks that way and a little to the side, and throw "
                        + "again. Near the stronghold the eye stops early or goes down (stronghold_near, stronghold_here): dig down "
                        + "there. An eye breaks one time in five (broke); otherwise it is picked up again. thrown=false means that "
                        + "the game found no stronghold: eyes only work in the Overworld." + TaskTools.STOPS)
                .schema(EYE.addTo(Schema.of().bool("collect", "Pick the eye up again if it did not break (default true).")))
                .anyThread()
                .handler(a -> EYE.run(a, () -> {
                    boolean collect = a.bool("collect", true);
                    return guard -> new EyeThrowTask(guard, collect);
                })));
    }

    /** The mob to shoot at: as for attack, but farther away. Client thread. */
    private static Entity target(Args a) {
        return HandTools.target(a, ShootTask.RANGE);
    }

    private static JsonObject dragonStatus() {
        LocalPlayer p = Ctx.player();
        ClientLevel level = Ctx.level();
        if (level.dimension() != Level.END) throw new ToolException("The player is in " + Regs.id(level.dimension()) + ", not in the End.");
        JsonObject o = new JsonObject();
        AABB island = new AABB(-ISLAND, -64, -ISLAND, ISLAND, 320, ISLAND);
        List<EndCrystal> crystals = level.getEntitiesOfClass(EndCrystal.class, island, Entity::isAlive);
        crystals.sort(Comparator.comparingDouble(c -> c.distanceToSqr(p)));
        JsonArray list = new JsonArray();
        for (EndCrystal c : crystals) {
            JsonObject j = Json.vec(c.position());
            j.addProperty("entity_id", c.getId());
            j.addProperty("distance", Json.round(c.distanceTo(p)));
            j.addProperty("in_cage", inCage(level, c.blockPosition()));
            list.add(j);
        }
        o.addProperty("crystals_seen", crystals.size());
        o.add("crystals", list);
        List<EnderDragon> dragons = level.getEntitiesOfClass(EnderDragon.class, island.inflate(160), Entity::isAlive);
        if (dragons.isEmpty()) {
            o.addProperty("dragon_seen", false);
        } else {
            EnderDragon d = dragons.get(0);
            var phase = d.getPhaseManager().getCurrentPhase();
            JsonObject j = Json.vec(d.position());
            j.addProperty("entity_id", d.getId());
            j.addProperty("health", Json.round(d.getHealth()));
            j.addProperty("max_health", Json.round(d.getMaxHealth()));
            j.addProperty("phase", phase.getPhase().toString().replaceFirst(" \\(#\\d+\\)$", ""));
            j.addProperty("perched", phase.isSitting());
            j.addProperty("distance", Json.round(d.distanceTo(p)));
            o.addProperty("dragon_seen", true);
            o.add("dragon", j);
        }
        // The fountain in the middle: its portal blocks are there once the dragon is dead.
        boolean loaded = level.isLoaded(BlockPos.ZERO), open = false;
        Integer top = null;
        for (int y = Mc.maxBuildHeight(level) - 1; loaded && y >= Mc.minY(level) && top == null; y--) {
            if (level.getBlockState(new BlockPos(0, y, 0)).is(Blocks.BEDROCK)) top = y;
        }
        if (top != null) {
            for (BlockPos pos : BlockPos.betweenClosed(-2, top - 5, -2, 2, top, 2)) open |= level.getBlockState(pos).is(Blocks.END_PORTAL);
            JsonObject portal = new JsonObject();
            portal.addProperty("x", 0);
            portal.addProperty("z", 0);
            portal.addProperty("top_y", top);
            portal.addProperty("open", open);
            o.add("exit_portal", portal);
        } else {
            o.addProperty("note", "The fountain in the middle (x 0, z 0) is not loaded: go nearer to see the exit portal.");
        }
        return o;
    }

    /** Whether iron bars stand around a crystal, as on two of the pillars. */
    private static boolean inCage(Level level, BlockPos crystal) {
        for (BlockPos pos : BlockPos.betweenClosed(crystal.offset(-2, -1, -2), crystal.offset(2, 3, 2)))
            if (level.getBlockState(pos).is(Blocks.IRON_BARS)) return true;
        return false;
    }
}
