package dev.yamc.mcp.tasks;

import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.platform.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** What every task checks each tick: that nothing happened since it started that the player should deal with. Client thread. */
public final class Guard {
    private final Minecraft mc = Minecraft.getInstance();
    private final LocalPlayer player;
    private final Level level;
    private final @Nullable Screen screen;
    private final AbstractContainerMenu menu;
    private final long deadline;
    /** Damage stops the task only once the player's health is at or below this; NaN means any damage does. */
    private final float healthLimit;
    private float health;
    /** Ticks left of the red flash, which the server starts with each hit, even if the player is healed in the same tick. */
    private int hurtTime;

    /** Starts watching, or fails if tasks are not allowed here. Any damage stops the task. */
    public Guard(int timeoutSeconds) {
        this(timeoutSeconds, Float.NaN);
    }

    /**
     * For tasks that go on while the player is hurt, such as eating or fighting: damage only stops the task once the
     * player's health (with absorption) is at or below the limit. 0 means only dying stops it.
     */
    public static Guard downTo(int timeoutSeconds, float healthLimit) {
        return new Guard(timeoutSeconds, healthLimit);
    }

    private Guard(int timeoutSeconds, float healthLimit) {
        this.healthLimit = healthLimit;
        player = mc.player;
        level = mc.level;
        if (player == null || level == null) throw new ToolException("Not in a world. Join a world first.");
        requireAllowed();
        if (mc.isPaused()) throw new ToolException("The game is paused. Close the menu, or press F3+P in game to disable pause-on-focus-loss.");
        if (player.isDeadOrDying()) throw new ToolException("The player is dead.");
        screen = McClient.screen(mc);
        menu = player.containerMenu;
        health = health();
        hurtTime = player.hurtTime;
        deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
    }

    /** Fails if tasks are not allowed here. On the client thread. */
    public static void requireAllowed() {
        if (!Minecraft.getInstance().hasSingleplayerServer() && !Settings.TASKS_ON_MULTIPLAYER.get())
            throw new ToolException("Tasks that act on their own are off on multiplayer servers, because many servers forbid automation "
                    + "(config: tools.tasksOnMultiplayer=false). Only the player can turn this on.");
    }

    private float health() {
        return player.getHealth() + player.getAbsorptionAmount();
    }

    private java.util.function.BooleanSupplier escaping = () -> false;

    /**
     * While this holds, health below the limit does not stop the task: it is getting the player out of what hurts, as
     * out of lava, and stopping there would leave the player in it.
     */
    public void escaping(java.util.function.BooleanSupplier escaping) {
        this.escaping = escaping;
    }

    /** Why the task must stop now, or null if it can go on. */
    @Nullable
    public String stop() {
        String why = stopWithAnyScreen();
        if (why != null) return why;
        return McClient.screen(mc) != screen || player.containerMenu != menu ? "a screen was opened or closed" : null;
    }

    /** Like {@link #stop}, for a task that opens or closes a screen itself, such as the one shown in a bed. */
    @Nullable
    public String stopWithAnyScreen() {
        if (mc.player != player || mc.level != level) return "the player left the world, died or changed dimension";
        if (player.isDeadOrDying()) return "the player died";
        boolean damaged = health() < health || player.hurtTime > hurtTime;
        health = health(); // healing first does not hide damage
        hurtTime = player.hurtTime;
        if (damaged && Float.isNaN(healthLimit)) return "the player took damage";
        if (damaged && health <= healthLimit && !escaping.getAsBoolean()) return "the player's health fell to " + Math.round(health * 10) / 10.0;
        if (mc.isPaused()) return "the game was paused";
        if (System.currentTimeMillis() > deadline) return "it ran out of time";
        return null;
    }

    /**
     * For a task that takes the player through a portal: why it must stop while the player is between dimensions or has
     * just arrived, when the player, the level and the screen are not those it started with. Only time and death.
     */
    @Nullable
    public String stopBetweenDimensions() {
        if (mc.player != null && mc.player.isDeadOrDying()) return "the player died";
        return System.currentTimeMillis() > deadline ? "it ran out of time" : null;
    }

    /** Whether the player is still in the menu the task started with, so its slots can be used. */
    public boolean sameMenu() {
        return mc.player == player && player.containerMenu == menu;
    }
}
