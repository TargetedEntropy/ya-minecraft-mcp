package dev.yamc.mcp.tools;

import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.recipe.RecipeView;
import dev.yamc.mcp.recipe.Recipes;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.IntegratedServer;
import dev.yamc.mcp.util.Mc;
import dev.yamc.mcp.util.Source;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.FutureTask;

/** A recipe set plus the registries to encode it with. */
record RecipeSource(List<RecipeView> recipes, HolderLookup.Provider regs, String source) {
    /** For tools that run on any thread but the client's: reading the recipes of a big pack takes a while. */
    static RecipeSource from(Args a) throws Exception {
        return of(Source.from(a));
    }

    /** AUTO: the integrated server when there is one (it keeps ingredient tags), else the recipes synced to this client. */
    static RecipeSource of(Source pref) throws Exception {
        boolean server = pref == Source.SERVER
                || pref == Source.AUTO && (ClientThread.call(IntegratedServer::get) != null || !Recipes.CLIENT_HAS_RECIPES);
        Captured c = server ? fromServer() : ClientThread.call(RecipeSource::fromClient);
        return new RecipeSource(Recipes.views(c.recipes), c.regs, c.source);
    }

    private record Captured(FutureTask<List<RecipeView>> recipes, HolderLookup.Provider regs, String source) {}

    private static Captured fromServer() throws Exception {
        if (!Recipes.CLIENT_HAS_RECIPES && ClientThread.call(IntegratedServer::get) == null)
            throw new ToolException("Recipes are not sent to clients on this Minecraft version (1.21.2+): recipe tools only work in singleplayer or a LAN world you host.");
        return IntegratedServer.call(s -> {
            HolderLookup.Provider regs = Mc.serverRegistries(s);
            return new Captured(Recipes.capture(s.getRecipeManager(), regs, s.overworld()), regs, "integrated_server");
        });
    }

    private static Captured fromClient() {
        //? if >=1.21.2 {
        /*throw new ToolException("Recipes are not sent to clients on this Minecraft version (1.21.2+): use source=server in singleplayer or a LAN world you host.");
        *///?} else {
        var c = Minecraft.getInstance().getConnection();
        if (c == null) throw new ToolException("Not in a world: recipes are only available after joining a world/server.");
        return new Captured(Recipes.capture(c.getRecipeManager(), c.registryAccess(), c.getLevel()), c.registryAccess(), "client");
        //?}
    }

    Optional<RecipeView> byId(ResourceLocation id) {
        return recipes.stream().filter(r -> r.id().equals(id)).findFirst();
    }
}
