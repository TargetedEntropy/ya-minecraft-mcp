package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.planning.ShortestPath;
import dev.yamc.mcp.recipe.Brewing;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The brew_plan tool: the fewest brews from a water bottle to a potion. Not on the client thread. */
final class BrewPlanner {
    private BrewPlanner() {}

    private static final int MAX_STATES = 2000;

    enum Form {
        POTION(Items.POTION), SPLASH(Items.SPLASH_POTION), LINGERING(Items.LINGERING_POTION);

        final Item item;

        Form(Item item) {
            this.item = item;
        }
    }

    /** A potion as far as brewing goes: the bottle and what is in it. */
    private record State(Item item, String potion) {
        static State of(ItemStack s) {
            var contents = s.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).potion();
            return new State(s.getItem(), contents.map(p -> Mc.id(p.unwrapKey().orElseThrow()).toString()).orElse(""));
        }
    }

    static JsonObject plan(Args a) throws Exception {
        var id = Args.parseId(a.reqStr("potion"));
        Holder<Potion> potion = Mc.holder(BuiltInRegistries.POTION, id).orElseThrow(() ->
                new ToolException("Unknown potion '" + id + "'. Use registry_entries registry=minecraft:potion."));
        Form form = a.choice("form", Form.POTION);
        Brewing.Rules rules = Brewing.rules();
        ItemStack water = PotionContents.createItemStack(Items.POTION, Potions.WATER);
        Map<State, ItemStack> stacks = new HashMap<>(Map.of(State.of(water), water));
        State goal = new State(form.item, id.toString());
        List<ShortestPath.Edge<State, Item>> path = ShortestPath.find(State.of(water), s -> rules.next(stacks.get(s)).stream().map(m -> {
            State to = State.of(m.result());
            stacks.putIfAbsent(to, m.result());
            return new ShortestPath.Edge<>(s, m.ingredient(), to);
        }).toList(), goal::equals, MAX_STATES);
        if (path == null)
            throw new ToolException("No way was found to brew " + name(PotionContents.createItemStack(form.item, potion)) + " from a water bottle with "
                    + rules.source() + ". Some potions can only be found or traded for.");

        JsonObject o = new JsonObject();
        o.addProperty("potion", id.toString());
        o.addProperty("form", Args.choices(Form.class).get(form.ordinal()));
        o.addProperty("rules", rules.source());
        o.add("steps", Json.array(path, e -> {
            JsonObject j = new JsonObject();
            j.addProperty("from", name(stacks.get(e.from())));
            j.addProperty("ingredient", BuiltInRegistries.ITEM.getKey(e.by()).toString());
            j.addProperty("makes", name(stacks.get(e.to())));
            return j;
        }));
        Map<String, Integer> ingredients = new LinkedHashMap<>();
        for (var e : path) ingredients.merge(BuiltInRegistries.ITEM.getKey(e.by()).toString(), 1, Integer::sum);
        o.add("ingredients_per_brew", PlanJson.counts(ingredients));
        Map<String, Integer> carried = ClientThread.call(() -> {
            Map<String, Integer> out = new TreeMap<>();
            Inventories.counts(Ctx.player().getInventory(), false).forEach((item, n) -> {
                String key = BuiltInRegistries.ITEM.getKey(item).toString();
                if (ingredients.containsKey(key)) out.put(key, n);
            });
            return out;
        });
        o.add("carried", PlanJson.counts(carried));
        o.addProperty("note", "Each brew turns up to 3 bottles at once, with one of the ingredient: start with up to 3 water bottles. "
                + "The brewing stand needs blaze powder as fuel (one lasts 20 brews).");
        return o;
    }

    private static String name(ItemStack s) {
        return s.getHoverName().getString();
    }
}
