package dev.yamc.mcp.util;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/** Version differences of the client: screens, the HUD, chat, mouse and keys, and images. See {@link Mc}. */
public final class McClient {
    private McClient() {}

    // ------------------------------------------------------------------ client

    /** The open screen, or null in game (moved from Minecraft to Gui in 26.2). */
    @Nullable
    public static net.minecraft.client.gui.screens.Screen screen(Minecraft mc) {
        //? if >=26.2 {
        /*return mc.gui.screen();
        *///?} else
        return mc.screen;
    }

    public static void setScreen(Minecraft mc, @Nullable net.minecraft.client.gui.screens.Screen s) {
        //? if >=26.2 {
        /*mc.gui.setScreen(s);
        *///?} else
        mc.setScreen(s);
    }

    /** Leaves the world like the pause menu's Save and Quit (or Disconnect) button, and shows the screen it would. */
    public static void quitWorld(Minecraft mc) {
        //? if >=1.21.9 {
        /*mc.disconnectFromWorld(net.minecraft.client.multiplayer.ClientLevel.DEFAULT_QUIT_MESSAGE);
        *///?} else {
        //? if >=1.21.8 {
        /*net.minecraft.client.gui.screens.PauseScreen.disconnectFromWorld(mc, net.minecraft.client.multiplayer.ClientLevel.DEFAULT_QUIT_MESSAGE);
        *///?} else {
        boolean local = mc.isLocalServer();
        var server = mc.getCurrentServer();
        if (mc.level != null) mc.level.disconnect();
        if (local) mc.disconnect(new net.minecraft.client.gui.screens.GenericMessageScreen(Component.translatable("menu.savingLevel")));
        else mc.disconnect();
        var title = new net.minecraft.client.gui.screens.TitleScreen();
        mc.setScreen(local ? title : server != null && server.isRealm() ? new com.mojang.realmsclient.RealmsMainScreen(title)
                : new net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen(title));
        //?}
        //?}
    }

    /** Whether a screen only shows that the game is loading, saving or connecting. */
    public static boolean waitingScreen(@Nullable net.minecraft.client.gui.screens.Screen s) {
        //? if <1.21.9 {
        if (s instanceof net.minecraft.client.gui.screens.ReceivingLevelScreen) return true;
        //?}
        return s instanceof net.minecraft.client.gui.screens.LevelLoadingScreen || s instanceof net.minecraft.client.gui.screens.GenericMessageScreen
                || s instanceof net.minecraft.client.gui.screens.ProgressScreen || s instanceof net.minecraft.client.gui.screens.ConnectScreen;
    }

    /** Whether the HUD (and the hand) is hidden, as with F1. */
    public static boolean hudHidden(Minecraft mc) {
        //? if >=26.2 {
        /*return mc.gui.hud.isHidden();
        *///?} else
        return mc.options.hideGui;
    }

    public static void setHudHidden(Minecraft mc, boolean hidden) {
        //? if >=26.2 {
        /*if (mc.gui.hud.isHidden() != hidden) mc.gui.hud.toggle();
        *///?} else
        mc.options.hideGui = hidden;
    }

    public static net.minecraft.client.Camera camera(Minecraft mc) {
        //? if >=26.2 {
        /*return mc.gameRenderer.mainCamera();
        *///?} else
        return mc.gameRenderer.getMainCamera();
    }

    /** A chat line (or action-bar text) shown only to this player. */
    public static void message(net.minecraft.world.entity.player.Player p, Component c, boolean actionBar) {
        //? if >=26.1 {
        /*if (actionBar) p.sendOverlayMessage(c);
        else p.sendSystemMessage(c);
        *///?} else
        p.displayClientMessage(c, actionBar);
    }

    /** Clicks a container slot; type is a click type name like "pickup" or "quick_move". */
    public static void containerClick(Minecraft mc, net.minecraft.world.entity.player.Player p, int containerId, int slot, int button, String type) {
        //? if >=26.1 {
        /*mc.gameMode.handleContainerInput(containerId, slot, button, net.minecraft.world.inventory.ContainerInput.valueOf(type.toUpperCase(Locale.ROOT)), p);
        *///?} else
        mc.gameMode.handleInventoryMouseClick(containerId, slot, button, net.minecraft.world.inventory.ClickType.valueOf(type.toUpperCase(Locale.ROOT)), p);
    }

    public static net.minecraft.network.chat.HoverEvent showText(Component text) {
        //? if >=1.21.5 {
        /*return new net.minecraft.network.chat.HoverEvent.ShowText(text);
        *///?} else
        return new net.minecraft.network.chat.HoverEvent(net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT, text);
    }

    public static net.minecraft.network.chat.ClickEvent copyToClipboard(String text) {
        //? if >=1.21.5 {
        /*return new net.minecraft.network.chat.ClickEvent.CopyToClipboard(text);
        *///?} else
        return new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.COPY_TO_CLIPBOARD, text);
    }

    /** Captures the main framebuffer. Since 1.21.5 the image arrives later (GPU readback), possibly after a frame. */
    public static void screenshot(Minecraft mc, java.util.function.Consumer<NativeImage> done) {
        //? if >=26.2 {
        /*net.minecraft.client.Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), done);
        *///?} elif >=1.21.5 {
        /*net.minecraft.client.Screenshot.takeScreenshot(mc.getMainRenderTarget(), done);
        *///?} else
        done.accept(net.minecraft.client.Screenshot.takeScreenshot(mc.getMainRenderTarget()));
    }

    public static void toast(Minecraft mc, Component title, Component text) {
        //? if >=26.2 {
        /*net.minecraft.client.gui.components.toasts.SystemToast.addOrUpdate(mc.gui.toastManager(),
                net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId.PERIODIC_NOTIFICATION, title, text);
        *///?} elif >=1.21.2 {
        /*net.minecraft.client.gui.components.toasts.SystemToast.addOrUpdate(mc.getToastManager(),
                net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId.PERIODIC_NOTIFICATION, title, text);
        *///?} else
        net.minecraft.client.gui.components.toasts.SystemToast.addOrUpdate(mc.getToasts(), net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId.PERIODIC_NOTIFICATION, title, text);
    }

    /** A pixel as 0xAARRGGBB (before 1.21.2 images store ABGR). */
    public static int argb(NativeImage img, int x, int y) {
        //? if >=1.21.2 {
        /*return img.getPixel(x, y);
        *///?} else
        return abgrToArgb(img.getPixelRGBA(x, y));
    }

    public static void setArgb(NativeImage img, int x, int y, int argb) {
        //? if >=1.21.2 {
        /*img.setPixel(x, y, argb);
        *///?} else
        img.setPixelRGBA(x, y, abgrToArgb(argb));
    }

    /** Swaps the red and blue channels (the conversion is its own inverse). */
    private static int abgrToArgb(int c) {
        return (c & 0xFF00FF00) | ((c & 0xFF) << 16) | ((c >> 16) & 0xFF);
    }

    /** PNG bytes of an image. */
    public static byte[] png(NativeImage img) throws java.io.IOException {
        //? if >=1.21.2 {
        /*Path tmp = Files.createTempFile("yamcmcp", ".png");
        try {
            img.writeToFile(tmp);
            return Files.readAllBytes(tmp);
        } finally {
            Files.deleteIfExists(tmp);
        }
        *///?} else
        return img.asByteArray();
    }

    // ------------------------------------------------------------------ input

    /** A key binding's category as shown in the controls screen (a translation key before 1.21.9, a record since). */
    public static String keyCategory(net.minecraft.client.KeyMapping k) {
        //? if >=1.21.9 {
        /*return k.getCategory().label().getString();
        *///?} else
        return Component.translatable(k.getCategory()).getString();
    }

    /**
     * A click (press and release) at GUI coordinates, dispatched through the screen with the mouse moved there first, as a
     * player's would be: some widgets check that it is over them. Returns whether the press was handled.
     *
     * @param button an {@code InputConstants.MOUSE_BUTTON_*} value: they differ between versions (left is 1 from 26.3)
     */
    public static boolean click(Minecraft mc, net.minecraft.client.gui.screens.Screen s, double x, double y, int button) {
        moveMouse(mc, s, x, y);
        //? if >=1.21.9 {
        /*var e = new net.minecraft.client.input.MouseButtonEvent(x, y, new net.minecraft.client.input.MouseButtonInfo(button, 0));
        boolean handled = s.mouseClicked(e, false);
        s.mouseReleased(e);
        *///?} else {
        boolean handled = s.mouseClicked(x, y, button);
        s.mouseReleased(x, y, button);
        //?}
        return handled;
    }

    /** Scrolls the mouse wheel at GUI coordinates, with the mouse moved there first. Returns whether the screen handled it. */
    public static boolean scroll(Minecraft mc, net.minecraft.client.gui.screens.Screen s, double x, double y, double horizontal, double vertical) {
        moveMouse(mc, s, x, y);
        return s.mouseScrolled(x, y, horizontal, vertical);
    }

    /**
     * Puts the mouse at GUI coordinates, where the game draws hover effects and tooltips, and tells the screen. Moving the
     * real mouse afterwards moves it again.
     */
    public static void moveMouse(Minecraft mc, net.minecraft.client.gui.screens.Screen s, double x, double y) {
        var window = mc.getWindow();
        mc.mouseHandler.xpos = x * window.getScreenWidth() / window.getGuiScaledWidth();
        mc.mouseHandler.ypos = y * window.getScreenHeight() / window.getGuiScaledHeight();
        s.mouseMoved(x, y);
    }

    /** A screen's class name for results, or "none". */
    public static String screenName(@Nullable net.minecraft.client.gui.screens.Screen s) {
        return s == null ? "none" : s.getClass().getName();
    }
}
