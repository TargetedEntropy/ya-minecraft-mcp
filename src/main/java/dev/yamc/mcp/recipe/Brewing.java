package dev.yamc.mcp.recipe;

import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.IntegratedServer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Brewing as the game does it: what an ingredient turns a potion into. The only place that knows the brewing API of the
 * Minecraft version being built. Up to 26.2 the client has the rules itself; from 26.3 they are recipes that only the
 * server has.
 */
public final class Brewing {
    private Brewing() {}

    /** Brewing one ingredient into a potion. */
    public record Mix(Item ingredient, ItemStack result) {}

    /** What the game brews. */
    public interface Rules {
        /** Everything one ingredient can brew a potion into. */
        List<Mix> next(ItemStack potion);

        /** Whose rules these are, for the result. */
        String source();
    }

    /** Not on the client thread. */
    public static Rules rules() throws Exception {
        //? if >=26.3 {
        /*if (ClientThread.call(IntegratedServer::get) == null)
            throw new ToolException("From 26.3, brewing recipes are data that only the server has, and servers do not send them. This needs "
                    + "singleplayer or a LAN world you host.");
        record Recipe(net.minecraft.world.item.crafting.BrewingRecipe recipe, List<Item> ingredients) {}
        List<Recipe> recipes = IntegratedServer.call(s -> {
            List<Recipe> out = new ArrayList<>();
            for (var h : s.getRecipeManager().getRecipes())
                if (h.value() instanceof net.minecraft.world.item.crafting.BrewingRecipe r)
                    out.add(new Recipe(r, r.getReagent().ingredient().items().map(net.minecraft.core.Holder::value).distinct().toList()));
            return out;
        });
        return new Rules() {
            @Override
            public List<Mix> next(ItemStack potion) {
                List<Mix> out = new ArrayList<>();
                for (Recipe r : recipes) {
                    if (!r.recipe.getInput().test(potion)) continue;
                    for (Item i : r.ingredients) {
                        var input = new net.minecraft.world.item.crafting.BrewingInput(potion, i.getDefaultInstance());
                        if (r.recipe.matches(input)) out.add(new Mix(i, r.recipe.assemble(input)));
                    }
                }
                return out;
            }

            @Override
            public String source() {
                return "the integrated server's brewing recipes";
            }
        };
        *///?} else {
        var brewing = ClientThread.call(() -> {
            var level = Minecraft.getInstance().level;
            if (level == null) throw new ToolException("Not in a world. Join a world first.");
            return level.potionBrewing();
        });
        List<ItemStack> ingredients = new ArrayList<>();
        for (Item i : BuiltInRegistries.ITEM) {
            ItemStack s = i.getDefaultInstance();
            if (brewing.isIngredient(s)) ingredients.add(s);
        }
        boolean server = ClientThread.call(() -> Minecraft.getInstance().hasSingleplayerServer());
        return new Rules() {
            @Override
            public List<Mix> next(ItemStack potion) {
                List<Mix> out = new ArrayList<>();
                for (ItemStack i : ingredients) if (brewing.hasMix(potion, i)) out.add(new Mix(i.getItem(), brewing.mix(i, potion.copy())));
                return out;
            }

            @Override
            public String source() {
                return server ? "the game's brewing rules" : "the client's brewing rules: a server with mods or plugins may brew more or differently";
            }
        };
        //?}
    }
}
