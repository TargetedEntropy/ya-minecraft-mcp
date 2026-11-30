package dev.yamc.mcp.memory;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/** What tells the world being played from every other. */
final class WorldId {
    private WorldId() {}

    /** The id, or null when nothing tells this world apart: the address of a LAN game or a Realm can change. Client thread. */
    @Nullable
    static String current() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return null;
        MinecraftServer local = mc.getSingleplayerServer();
        // The seed tells a new world from an old one in the same folder.
        if (local != null) return "singleplayer:" + local.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName()
                + ":" + local.overworld().getSeed();
        ServerData server = mc.getCurrentServer();
        if (server == null || server.isLan() || server.isRealm()) return null;
        return "server:" + server.ip.trim().toLowerCase(Locale.ROOT);
    }
}
