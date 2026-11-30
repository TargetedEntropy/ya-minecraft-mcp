package dev.yamc.mcp.debug;

import dev.yamc.mcp.util.Mc;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** The most recent sounds the client played. Client thread. */
public final class SoundLog {
    private SoundLog() {}

    private static final int MAX = 500;

    /**
     * @param pos      where it played in the world, or null for one that is not in the world (music, menu clicks)
     * @param subtitle the sound's subtitle, or null if it has none
     */
    public record Played(long time, ResourceLocation id, String category, @Nullable Vec3 pos, float range, @Nullable String subtitle) {}

    private static final ArrayDeque<Played> RECENT = new ArrayDeque<>();

    /** Starts listening. Call once, when the game has loaded. */
    public static void start() {
        Minecraft.getInstance().getSoundManager().addListener((sound, events, range) -> {
            if (RECENT.size() >= MAX) RECENT.removeFirst();
            RECENT.addLast(new Played(System.currentTimeMillis(), Mc.soundId(sound), sound.getSource().getName(), position(sound), range,
                    events.getSubtitle() == null ? null : events.getSubtitle().getString()));
        });
    }

    @Nullable
    private static Vec3 position(SoundInstance s) {
        return s.isRelative() ? null : new Vec3(s.getX(), s.getY(), s.getZ());
    }

    /** Oldest first. */
    public static List<Played> recent() {
        return new ArrayList<>(RECENT);
    }
}
