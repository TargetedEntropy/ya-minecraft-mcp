package dev.yamc.mcp.tools;

import dev.yamc.mcp.util.Regs;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.recipe.Origin;
import dev.yamc.mcp.recipe.RecipeView;
import dev.yamc.mcp.recipe.Recipes;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.IntegratedServer;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Source;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.concurrent.Callable;

/** A recipe set plus the registries to encode it with. */
record RecipeSource(List<RecipeView> recipes, HolderLookup.Provider regs, Origin origin) {
    /** For tools that run on any thread but the client's: reading the recipes of a big pack takes a while. */
    static RecipeSource from(Args a) throws Exception {
        return of(Source.from(a));
    }

    /** AUTO: the integrated server when there is one (it has every recipe, with tags), else what the server sent to this client. */
    static RecipeSource of(Source pref) throws Exception {
        Captured c = pref.readsServer() ? fromServer() : ClientThread.call(RecipeSource::fromClient);
        return new RecipeSource(c.recipes.call(), c.regs, c.origin);
    }

    /** @param recipes makes the views, which can take a while */
    private record Captured(Callable<List<RecipeView>> recipes, HolderLookup.Provider regs, Origin origin) {}

    private static Captured fromServer() throws Exception {
        return IntegratedServer.call(s -> {
            HolderLookup.Provider regs = Regs.serverRegistries(s);
            return new Captured(Recipes.capture(s.getRecipeManager(), regs, s.overworld()), regs, Origin.INTEGRATED_SERVER);
        });
    }

    private static Captured fromClient() {
        var c = Minecraft.getInstance().getConnection();
        if (c == null) throw new ToolException("Not in a world: recipes are only available after joining a world/server.");
        //? if >=1.21.2 {
        /*return new Captured(dev.yamc.mcp.recipe.RecipeBook.capture(Ctx.player()), c.registryAccess(), Origin.RECIPE_BOOK);
        *///?} else
        return new Captured(Recipes.capture(c.getRecipeManager(), c.registryAccess(), c.getLevel()), c.registryAccess(), Origin.SYNCED);
    }

    /** Adds where the recipes are from, and what to know about all of them. */
    void describe(JsonObject o) {
        o.addProperty("source", origin.id());
        if (!origin.limits().isEmpty()) o.add("limits", Json.strings(origin.limits()));
    }

    RecipeView get(ResourceLocation id) {
        return recipes.stream().filter(r -> r.id().equals(id)).findFirst()
                .orElseThrow(() -> notFound("No recipe '" + id + "'. Use recipes_search."));
    }

    /** An error for something that was not found, which says why it may still exist. */
    ToolException notFound(String message) {
        return new ToolException(origin.hasEveryRecipe() ? message : message + " " + String.join(" ", origin.limits()));
    }

    /** Refuses a tool that has to see every recipe, when only some are here. */
    void needsEveryRecipe() {
        if (!origin.hasEveryRecipe()) throw new ToolException("This needs every recipe, so it only works in singleplayer or a LAN world "
                + "you host: the recipe book only has recipes the player has unlocked.");
    }

    /** Refuses arguments about recipe ids if these are not the real ones: they would match nothing, or be ignored. */
    void needsIdsFor(Args a, String... arguments) {
        if (origin.hasRealIds()) return;
        for (String name : arguments)
            if (a.hasValue(name)) throw new ToolException("'" + name + "' needs the server's recipe ids, which the recipe book does not have. "
                    + "Leave it out, and use query, output or input where the tool has them.");
    }
}
