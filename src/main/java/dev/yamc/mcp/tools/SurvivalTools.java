package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.client.EventLog;
import dev.yamc.mcp.client.GameEvent;
import dev.yamc.mcp.gear.Gear;
import dev.yamc.mcp.json.Stacks;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.util.Bearing;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** The player's own survival: where they last died, and the gear they carry. Client thread. */
final class SurvivalTools {
    private SurvivalTools() {}

    /** How far from the death position to look for dropped items. */
    private static final int DROP_RADIUS = 8;
    private static final int MAX_DROPS_LISTED = 30;

    static void register(ToolRegistry r) {
        r.add(Tool.reading("death_info").title("Last death")
                .desc("Where the player last died (the server keeps it, also between sessions): position, dimension, and from "
                        + "here the distance and the way to face (yaw, as look_at and move take it). If that place is loaded, the "
                        + "items and experience lying near it; otherwise whether they are still there is not known. Only the latest "
                        + "death. Dropped items disappear after 5 minutes in loaded chunks; time while nobody is near does not count.")
                .handler(a -> ToolResult.json(deathInfo())));

        r.add(Tool.reading("gear_check").title("Check gear")
                .desc("The tools, weapons and armor the player carries: durability left (with warnings when low), enchantments, "
                        + "attack damage and speed from the item's attributes (without enchantments), and armor points. With block "
                        + "(an id) or x, y, z (a block in the world), the carried items worth using on it, best first: those that "
                        + "get its drops, then the fastest (with Efficiency; Haste, water and flying are not counted). Modded "
                        + "abilities may not show in these numbers.")
                .schema(Schema.of().str("block", "A block id, e.g. minecraft:obsidian.")
                        .integer("x", "X of a block in the world, instead of block.").integer("y", "Y").integer("z", "Z")
                        .integer("low_percent", "Warn at this much durability left or less, in percent (default 10)."))
                .handler(a -> ToolResult.json(gearCheck(a))));
    }

    // ------------------------------------------------------------------ death_info

    private static JsonObject deathInfo() {
        LocalPlayer p = Ctx.player();
        GlobalPos death = p.getLastDeathLocation().orElse(null);
        JsonObject o = new JsonObject();
        if (death == null) {
            o.addProperty("died", false);
            o.addProperty("note", "The server knows no death of this player in this world.");
            return o;
        }
        BlockPos pos = death.pos();
        o.addProperty("died", true);
        o.add("pos", Json.pos(pos));
        o.addProperty("dimension", Mc.id(death.dimension()).toString());
        lastDeathEvent(pos).ifPresent(e -> o.addProperty("seconds_ago", (System.currentTimeMillis() - e.time()) / 1000));
        boolean here = death.dimension() == p.level().dimension();
        o.addProperty("same_dimension", here);
        if (!here) return o;
        Bearing way = Bearing.of(pos.getX() + 0.5 - p.getX(), pos.getZ() + 0.5 - p.getZ());
        o.addProperty("distance", Json.round(way.distance()));
        o.addProperty("dy", pos.getY() - p.getBlockY());
        o.addProperty("direction", way.direction());
        o.addProperty("yaw", way.yaw());
        boolean loaded = p.level().isLoaded(pos);
        o.addProperty("loaded", loaded);
        if (loaded) o.add("nearby", drops(p, pos));
        else o.addProperty("note", "That place is not loaded here, so its items cannot be seen. Go closer and ask again.");
        return o;
    }

    /** The death of this session at that position, as the event log saw it; only it says when. */
    private static Optional<EventLog.Event> lastDeathEvent(BlockPos pos) {
        List<EventLog.Event> deaths = EventLog.since(0, Set.of(GameEvent.DEATH), Integer.MAX_VALUE, false);
        if (deaths.isEmpty()) return Optional.empty();
        EventLog.Event last = deaths.get(deaths.size() - 1);
        return Optional.of(last).filter(e -> Json.pos(pos).equals(e.data().get("pos")));
    }

    /** Items and experience lying near a position, as the client sees them. */
    private static JsonObject drops(LocalPlayer p, BlockPos pos) {
        AABB box = new AABB(pos).inflate(DROP_RADIUS);
        List<ItemEntity> items = p.level().getEntitiesOfClass(ItemEntity.class, box);
        JsonArray list = new JsonArray();
        int total = 0;
        for (ItemEntity e : items) {
            total += e.getItem().getCount();
            if (list.size() < MAX_DROPS_LISTED) list.add(Stacks.json(e.getItem(), false, p.registryAccess()));
        }
        int xp = 0;
        for (ExperienceOrb orb : p.level().getEntitiesOfClass(ExperienceOrb.class, box)) xp += orb.getValue();
        JsonObject o = new JsonObject();
        o.addProperty("radius", DROP_RADIUS);
        o.addProperty("item_stacks", items.size());
        o.addProperty("items", total);
        o.add("stacks", list);
        o.addProperty("experience", xp);
        return o;
    }

    // ------------------------------------------------------------------ gear_check

    /** A carried item and where it is. */
    private record Carried(String slot, ItemStack stack) {}

    private static List<Carried> carried(LocalPlayer p) {
        List<Carried> out = new ArrayList<>();
        List<ItemStack> main = Inventories.main(p.getInventory());
        for (int i = 0; i < main.size(); i++) out.add(new Carried((i < 9 ? "hotbar " : "main ") + i, main.get(i)));
        for (EquipmentSlot s : Inventories.ARMOR) out.add(new Carried(s.getName(), p.getItemBySlot(s)));
        out.add(new Carried("offhand", p.getOffhandItem()));
        return out.stream().filter(c -> !c.stack().isEmpty()).toList();
    }

    private static JsonObject gearCheck(Args a) {
        LocalPlayer p = Ctx.player();
        int lowPercent = a.integer("low_percent", 10, 1, 100);
        List<Carried> carried = carried(p);
        JsonArray items = new JsonArray(), warnings = new JsonArray();
        for (Carried c : carried) {
            ItemStack s = c.stack();
            Attack attack = Attack.of(p, s);
            if (!s.isDamageableItem() && attack == null) continue;
            JsonObject o = Stacks.json(s, false, p.registryAccess());
            o.addProperty("slot", c.slot());
            if (s.isDamageableItem()) {
                Gear.Wear wear = new Gear.Wear(s.getDamageValue(), s.getMaxDamage());
                o.addProperty("durability_left", wear.left());
                o.addProperty("durability_percent", wear.percentLeft());
                if (wear.low(lowPercent))
                    warnings.add(s.getHoverName().getString() + " (" + c.slot() + ") has " + wear.left() + " of " + wear.maxDamage() + " uses left.");
            }
            if (attack != null) {
                o.addProperty("attack_damage", Json.round(attack.damage()));
                o.addProperty("attack_speed", Json.round(attack.speed()));
            }
            items.add(o);
        }
        JsonObject out = new JsonObject();
        out.add("items", items);
        JsonObject armor = new JsonObject();
        armor.addProperty("points", p.getArmorValue());
        armor.addProperty("toughness", Json.round(p.getAttributeValue(Attributes.ARMOR_TOUGHNESS)));
        JsonArray empty = new JsonArray();
        for (EquipmentSlot s : Inventories.ARMOR) if (p.getItemBySlot(s).isEmpty()) empty.add(s.getName());
        if (!empty.isEmpty()) armor.add("empty_slots", empty);
        out.add("armor", armor);
        if (a.has("block") || a.has("x")) out.add("for_block", forBlock(a, p, carried));
        out.add("warnings", warnings);
        return out;
    }

    /**
     * What an item does when hitting with it in the main hand: the player's base values plus the item's own modifiers that
     * add a value (those that multiply are rare on items, and not counted).
     */
    private record Attack(double damage, double speed) {
        @Nullable
        static Attack of(LocalPlayer p, ItemStack s) {
            double damage = p.getAttributeBaseValue(Attributes.ATTACK_DAMAGE), speed = p.getAttributeBaseValue(Attributes.ATTACK_SPEED);
            boolean any = false;
            for (ItemAttributeModifiers.Entry e : s.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY).modifiers()) {
                if (!e.slot().test(EquipmentSlot.MAINHAND) || e.modifier().operation() != AttributeModifier.Operation.ADD_VALUE) continue;
                if (e.attribute().value() == Attributes.ATTACK_DAMAGE.value()) damage += e.modifier().amount();
                else if (e.attribute().value() == Attributes.ATTACK_SPEED.value()) speed += e.modifier().amount();
                else continue;
                any = true;
            }
            return any ? new Attack(damage, speed) : null;
        }
    }

    private static JsonObject forBlock(Args a, LocalPlayer p, List<Carried> carried) {
        BlockState state;
        if (a.has("block")) {
            var id = Args.parseId(a.reqStr("block"));
            Block b = Mc.value(BuiltInRegistries.BLOCK, id);
            if (b == Blocks.AIR && !id.getPath().equals("air")) throw new ToolException("Unknown block '" + id + "'.");
            state = b.defaultBlockState();
        } else {
            state = p.level().getBlockState(Ctx.reqPos(a));
        }
        boolean needsTool = state.requiresCorrectToolForDrops();
        Map<String, ItemStack> bySlot = new HashMap<>();
        List<Gear.Candidate> candidates = new ArrayList<>();
        for (Carried c : carried) bySlot.put(c.slot(), c.stack());
        for (Carried c : carried)
            candidates.add(new Gear.Candidate(c.slot(), BuiltInRegistries.ITEM.getKey(c.stack().getItem()).toString(),
                    c.stack().isCorrectToolForDrops(state), c.stack().getDestroySpeed(state), level(c.stack(), Enchantments.EFFICIENCY)));
        JsonObject o = new JsonObject();
        o.addProperty("block", BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
        o.addProperty("needs_correct_tool", needsTool);
        JsonArray best = new JsonArray();
        for (Gear.Candidate c : Gear.rank(candidates, needsTool)) {
            JsonObject x = new JsonObject();
            x.addProperty("slot", c.slot());
            x.addProperty("item", c.item());
            x.addProperty("gets_drops", c.correctForDrops() || !needsTool);
            x.addProperty("speed", Json.round(c.effectiveSpeed()));
            ItemStack stack = bySlot.get(c.slot());
            int silk = level(stack, Enchantments.SILK_TOUCH), fortune = level(stack, Enchantments.FORTUNE);
            if (silk > 0) x.addProperty("silk_touch", true);
            if (fortune > 0) x.addProperty("fortune", fortune);
            best.add(x);
        }
        o.add("best", best);
        if (best.isEmpty()) o.addProperty("note", needsTool ? "Nothing carried gets this block's drops." : "Nothing carried is faster than a hand.");
        return o;
    }

    private static int level(ItemStack s, ResourceKey<Enchantment> enchantment) {
        ItemEnchantments e = s.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        for (var entry : e.entrySet()) if (entry.getKey().is(enchantment)) return entry.getIntValue();
        return 0;
    }
}
