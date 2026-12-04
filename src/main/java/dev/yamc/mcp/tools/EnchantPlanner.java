package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.planning.AnvilPlanner;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

import java.util.ArrayList;
import java.util.List;

/** The enchant_plan tool: the cheapest order to put enchanted books on an item. Client thread. */
final class EnchantPlanner {
    private EnchantPlanner() {}

    /** A wanted book: one enchantment at a level. */
    private record Wanted(Holder<Enchantment> enchantment, int level) {
        String name() {
            return Enchantment.getFullname(enchantment, level).getString();
        }
    }

    static JsonObject plan(Args a) {
        var p = Ctx.player();
        ItemStack target = a.has("item") ? Ctx.item(a.reqStr("item")).getDefaultInstance() : p.getMainHandItem().copy();
        if (target.isEmpty()) throw new ToolException("The player holds nothing. Hold the item, or give item.");
        Registry<Enchantment> registry = Mc.registryOrThrow(p.registryAccess(), Registries.ENCHANTMENT);
        List<Wanted> wanted = wanted(a.strList("books"), registry);
        List<String> notes = new ArrayList<>();
        check(target, wanted, notes);
        List<AnvilPlanner.Book<Wanted>> books = new ArrayList<>();
        // On a book, an enchantment costs half (at least 1) of what it costs on an item, for each level.
        for (Wanted w : wanted) books.add(new AnvilPlanner.Book<>(w, w.level * Math.max(1, w.enchantment.value().getAnvilCost() / 2)));
        int repairCost = target.getOrDefault(DataComponents.REPAIR_COST, 0);
        AnvilPlanner.Plan<Wanted> plan = AnvilPlanner.plan(repairCost, books);

        JsonObject o = new JsonObject();
        o.addProperty("item", BuiltInRegistries.ITEM.getKey(target.getItem()).toString());
        o.addProperty("repair_cost_before", repairCost);
        if (plan == null) {
            o.addProperty("possible", false);
            o.addProperty("note", "Every order has a step of " + AnvilPlanner.TOO_EXPENSIVE + " levels or more, which the anvil refuses (Too Expensive!) "
                    + "outside creative mode. Use fewer books, or an item that has been in an anvil less often.");
        } else {
            o.addProperty("possible", true);
            o.addProperty("total_levels", plan.totalCost());
            o.addProperty("repair_cost_after", plan.finalRepairCost());
            o.add("steps", Json.array(plan.steps(), s -> {
                JsonObject j = new JsonObject();
                j.addProperty("left", s.ontoItem() ? s.left().isEmpty() ? "the item" : "the item with " + names(s.left()) : "book: " + names(s.left()));
                j.addProperty("right", "book: " + names(s.right()));
                j.addProperty("levels", s.cost());
                return j;
            }));
        }
        notes.add("Costs are vanilla's rules for books with one enchantment each, made at an enchanting table or found (no repair cost), "
                + "without renaming (+1 level). Mods can change the rules.");
        o.add("notes", Json.strings(notes));
        return o;
    }

    private static List<Wanted> wanted(List<String> specs, Registry<Enchantment> registry) {
        if (specs.isEmpty()) throw new ToolException("Give books, e.g. [\"minecraft:sharpness=5\", \"minecraft:unbreaking=3\"].");
        if (specs.size() > AnvilPlanner.MAX_BOOKS) throw new ToolException("At most " + AnvilPlanner.MAX_BOOKS + " books.");
        List<Wanted> out = new ArrayList<>();
        for (String spec : specs) {
            int eq = spec.lastIndexOf('=');
            String id = eq < 0 ? spec : spec.substring(0, eq);
            int level;
            try {
                level = eq < 0 ? 1 : Integer.parseInt(spec.substring(eq + 1).trim());
            } catch (NumberFormatException e) {
                throw new ToolException("'" + spec + "' should look like minecraft:sharpness=5.");
            }
            var rl = Args.parseId(id.trim());
            Holder<Enchantment> e = Mc.holder(registry, rl).orElseThrow(() ->
                    new ToolException("Unknown enchantment '" + rl + "'. Use registry_entries registry=minecraft:enchantment."));
            if (level < 1 || level > 255) throw new ToolException("The level in '" + spec + "' must be 1 to 255.");
            for (Wanted w : out) if (w.enchantment.equals(e)) throw new ToolException(rl + " is given twice. Combining books of one enchantment is not planned.");
            out.add(new Wanted(e, level));
        }
        return out;
    }

    /** Refuses what the anvil would refuse, and notes what it would change. */
    private static void check(ItemStack target, List<Wanted> wanted, List<String> notes) {
        for (Wanted w : wanted) {
            if (!w.enchantment.value().canEnchant(target))
                throw new ToolException(w.name() + " cannot go on " + target.getHoverName().getString() + ".");
            if (w.level > w.enchantment.value().getMaxLevel())
                notes.add(w.name() + " is above the highest level (" + w.enchantment.value().getMaxLevel() + ") that the game makes.");
            for (var on : EnchantmentHelper.getEnchantmentsForCrafting(target).keySet()) {
                if (on.equals(w.enchantment)) throw new ToolException("The item already has " + w.name() + ". Combining levels is not planned.");
                if (!Enchantment.areCompatible(on, w.enchantment))
                    throw new ToolException(w.name() + " cannot go together with " + Enchantment.getFullname(on, 1).getString() + ", which the item has.");
            }
            for (Wanted other : wanted)
                if (other != w && !Enchantment.areCompatible(other.enchantment, w.enchantment))
                    throw new ToolException(w.name() + " cannot go together with " + other.name() + ".");
        }
    }

    private static String names(List<Wanted> books) {
        return String.join(" + ", books.stream().map(Wanted::name).toList());
    }
}
