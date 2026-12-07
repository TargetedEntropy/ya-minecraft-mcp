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

/**
 * Small Minecraft API differences between versions, behind one stable name each. Version conditions
 * for anything outside recipes ({@link dev.yamc.mcp.recipe.Recipes}) and rendering belong here, not in the tools.
 */
public final class Mc {
    private Mc() {}

    // ------------------------------------------------------------------ registries

    /** The id of a resource key (ResourceKey.location() was renamed identifier() in 1.21.11). */
    public static ResourceLocation id(ResourceKey<?> key) {
        //? if >=1.21.11 {
        /*return key.identifier();
        *///?} else
        return key.location();
    }

    public static <T> Optional<Holder.Reference<T>> holder(Registry<T> reg, ResourceLocation id) {
        //? if >=1.21.2 {
        /*return reg.get(id);
        *///?} else
        return reg.getHolder(id);
    }

    /** By numeric (network) id. */
    public static <T> Optional<Holder.Reference<T>> holder(Registry<T> reg, int id) {
        //? if >=1.21.2 {
        /*return reg.get(id);
        *///?} else
        return reg.getHolder(id);
    }

    @Nullable
    public static <T> T value(Registry<T> reg, ResourceLocation id) {
        //? if >=1.21.2 {
        /*return reg.getValue(id);
        *///?} else
        return reg.get(id);
    }

    public static <T> Optional<HolderSet.Named<T>> tag(Registry<T> reg, TagKey<T> tag) {
        //? if >=1.21.2 {
        /*return reg.get(tag);
        *///?} else
        return reg.getTag(tag);
    }

    public static <T> Stream<HolderSet.Named<T>> tags(Registry<T> reg) {
        //? if >=1.21.2 {
        /*return reg.getTags();
        *///?} else
        return reg.getTags().map(com.mojang.datafixers.util.Pair::getSecond);
    }

    public static <T> Stream<Holder.Reference<T>> holders(Registry<T> reg) {
        //? if >=1.21.2 {
        /*return reg.listElements();
        *///?} else
        return reg.holders();
    }

    public static long tagCount(Registry<?> reg) {
        //? if >=1.21.2 {
        /*return reg.getTags().count();
        *///?} else
        return reg.getTagNames().count();
    }

    public static <T> Optional<Registry<T>> registry(RegistryAccess access, ResourceKey<? extends Registry<? extends T>> key) {
        //? if >=1.21.2 {
        /*return access.lookup(key);
        *///?} else
        return access.registry(key);
    }

    public static <T> Registry<T> registryOrThrow(RegistryAccess access, ResourceKey<? extends Registry<? extends T>> key) {
        //? if >=1.21.2 {
        /*return access.lookupOrThrow(key);
        *///?} else
        return access.registryOrThrow(key);
    }

    /** The static registry with this id, or null. */
    @Nullable
    public static Registry<?> staticRegistry(ResourceLocation id) {
        return value(net.minecraft.core.registries.BuiltInRegistries.REGISTRY, id);
    }

    /**
     * The integrated server's richest registry access. Before 1.21.2 the reloadable registries (loot tables,
     * predicates, item modifiers) are a full RegistryAccess; later they are separate from it.
     */
    public static RegistryAccess serverRegistries(MinecraftServer s) {
        //? if >=1.21.2 {
        /*return s.registryAccess();
        *///?} else {
        try {
            return s.reloadableRegistries().get();
        } catch (Throwable t) {
            return s.registryAccess();
        }
        //?}
    }

    /** The JSON of an item modifier of the integrated server, or null if there is none with this id. */
    @Nullable
    public static com.google.gson.JsonElement itemModifier(MinecraftServer s, ResourceLocation id) {
        var registry = net.minecraft.core.registries.Registries.ITEM_MODIFIER;
        var modifier = s.reloadableRegistries().lookup().lookup(registry).flatMap(l -> l.get(ResourceKey.create(registry, id))).map(Holder::value).orElse(null);
        if (modifier == null) return null;
        //? if >=26.3 {
        /*var codec = net.minecraft.world.level.storage.loot.functions.LootItemFunctions.DIRECT_CODEC;
        *///?} else
        var codec = net.minecraft.world.level.storage.loot.functions.LootItemFunctions.ROOT_CODEC;
        return Json.encode(codec, modifier, serverRegistries(s));
    }

    /** A loot table of the integrated server, or null if there is none with this id. */
    @Nullable
    public static net.minecraft.world.level.storage.loot.LootTable lootTable(MinecraftServer s, ResourceLocation id) {
        var key = ResourceKey.create(net.minecraft.core.registries.Registries.LOOT_TABLE, id);
        //? if >=1.21.6 {
        /*return s.reloadableRegistries().lookup().lookup(net.minecraft.core.registries.Registries.LOOT_TABLE)
                .flatMap(l -> l.get(key)).map(Holder::value).orElse(null);
        *///?} elif >=1.21.2 {
        /*return s.reloadableRegistries().getKeys(net.minecraft.core.registries.Registries.LOOT_TABLE).contains(id) ? s.reloadableRegistries().getLootTable(key) : null;
        *///?} else
        return registryOrThrow(serverRegistries(s), net.minecraft.core.registries.Registries.LOOT_TABLE).get(key);
    }

    // ------------------------------------------------------------------ game objects

    public static Component itemName(Item i) {
        return new ItemStack(i).getHoverName();
    }

    public static ItemStack craftingRemainder(Item i) {
        //? if >=26.1 {
        /*var t = i.getCraftingRemainder();
        return t == null ? ItemStack.EMPTY : t.create();
        *///?} elif >=1.21.2 {
        /*return i.getCraftingRemainder();
        *///?} else
        return i.hasCraftingRemainingItem() ? new ItemStack(i.getCraftingRemainingItem()) : ItemStack.EMPTY;
    }

    @Nullable
    public static ResourceLocation lootTable(Block b) {
        //? if >=1.21.2 {
        /*return b.getLootTable().map(Mc::id).orElse(null);
        *///?} else
        return b.getLootTable().location();
    }

    @Nullable
    public static ResourceLocation lootTable(EntityType<?> e) {
        //? if >=1.21.2 {
        /*return e.getDefaultLootTable().map(Mc::id).orElse(null);
        *///?} else
        return e.getDefaultLootTable().location();
    }

    public static ResourceLocation soundId(net.minecraft.client.resources.sounds.SoundInstance s) {
        //? if >=1.21.11 {
        /*return s.getIdentifier();
        *///?} else
        return s.getLocation();
    }

    public static ResourceLocation soundId(SoundEvent e) {
        //? if >=1.21.2 {
        /*return e.location();
        *///?} else
        return e.getLocation();
    }

    /** Lowest buildable Y. */
    public static int minY(LevelHeightAccessor l) {
        //? if >=1.21.2 {
        /*return l.getMinY();
        *///?} else
        return l.getMinBuildHeight();
    }

    /** One above the highest buildable Y (exclusive bound). */
    public static int maxBuildHeight(LevelHeightAccessor l) {
        //? if >=1.21.2 {
        /*return l.getMaxY() + 1;
        *///?} else
        return l.getMaxBuildHeight();
    }

    public static Direction nearestDirection(double x, double y, double z) {
        //? if >=1.21.2 {
        /*return Direction.getApproximateNearest(x, y, z);
        *///?} else
        return Direction.getNearest(x, y, z);
    }

    // ------------------------------------------------------------------ advancements

    public static java.util.Collection<net.minecraft.advancements.AdvancementNode> advancementNodes(net.minecraft.client.multiplayer.ClientAdvancements a) {
        //? if >=26.3 {
        /*return a.tree().nodes();
        *///?} else
        return a.getTree().nodes();
    }

    public static Component title(net.minecraft.advancements.DisplayInfo d) {
        //? if >=26.3 {
        /*return d.title();
        *///?} else
        return d.getTitle();
    }

    public static Component description(net.minecraft.advancements.DisplayInfo d) {
        //? if >=26.3 {
        /*return d.description();
        *///?} else
        return d.getDescription();
    }

    public static String frame(net.minecraft.advancements.DisplayInfo d) {
        //? if >=26.3 {
        /*return d.type().getSerializedName();
        *///?} else
        return d.getType().getSerializedName();
    }

    // ------------------------------------------------------------------ interaction

    /** Right-click an entity, as the crosshair would. */
    public static InteractionResult interact(Minecraft mc, net.minecraft.world.entity.player.Player p, net.minecraft.world.entity.Entity target, net.minecraft.world.InteractionHand hand) {
        //? if >=26.1 {
        /*return mc.gameMode.interact(p, target, new net.minecraft.world.phys.EntityHitResult(target), hand);
        *///?} else
        return mc.gameMode.interact(p, target, hand);
    }

    /** Whether the client should swing the arm for this result. */
    public static boolean swings(InteractionResult r) {
        //? if >=26.3 {
        /*return r instanceof InteractionResult.Success s && s.swingSource() == InteractionResult.SwingSource.PREDICTED;
        *///?} elif >=1.21.2 {
        /*return r instanceof InteractionResult.Success s && s.swingSource() == InteractionResult.SwingSource.CLIENT;
        *///?} else
        return r.shouldSwing();
    }

    public static void swing(net.minecraft.world.entity.LivingEntity e, net.minecraft.world.InteractionHand hand) {
        //? if >=26.3 {
        /*e.swing(hand, net.minecraft.world.item.component.SwingAnimation.DEFAULT, false);
        *///?} else
        e.swing(hand);
    }

    /** Drops the selected stack (or one item of it); true if something was dropped. */
    public static boolean dropSelected(Minecraft mc, net.minecraft.client.player.LocalPlayer p, boolean fullStack) {
        //? if >=26.3 {
        /*if (p.getMainHandItem().isEmpty()) return false;
        mc.gameMode.dropItem(p, fullStack);
        return true;
        *///?} else
        return p.drop(fullStack);
    }

    /** A short lower-case name for the result: success, consume, pass, fail, ... */
    public static String name(InteractionResult r) {
        //? if >=1.21.2 {
        /*if (r instanceof InteractionResult.Success s) return s.swingSource() == InteractionResult.SwingSource.NONE ? "consume" : s.swingSource().name().startsWith("SERVER") ? "success_server" : "success";
        return r.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        *///?} else
        return r.name().toLowerCase(Locale.ROOT);
    }

    /** Time of day in ticks, counting days (26.1 replaced level day time with world clocks). */
    public static long dayTime(net.minecraft.world.level.Level l) {
        //? if >=26.1 {
        /*return l.getOverworldClockTime();
        *///?} else
        return l.getDayTime();
    }

    public static boolean isDay(net.minecraft.world.level.Level l) {
        //? if >=1.21.5 {
        /*return l.isBrightOutside();
        *///?} else
        return l.isDay();
    }

    public static String name(com.mojang.authlib.GameProfile g) {
        //? if >=1.21.9 {
        /*return g.name();
        *///?} else
        return g.getName();
    }

    public static java.util.UUID id(com.mojang.authlib.GameProfile g) {
        //? if >=1.21.9 {
        /*return g.id();
        *///?} else
        return g.getId();
    }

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

    // ------------------------------------------------------------------ commands

    /** The source with full (owner) permission, for commands the mod runs itself in singleplayer. */
    public static net.minecraft.commands.CommandSourceStack asOwner(net.minecraft.commands.CommandSourceStack s) {
        //? if >=1.21.11 {
        /*return s.withPermission(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER);
        *///?} else
        return s.withPermission(4);
    }

    /** The zombie (entity type constants moved to EntityTypes in 26.2). */
    public static EntityType<?> zombie() {
        //? if >=26.2 {
        /*return net.minecraft.world.entity.EntityTypes.ZOMBIE;
        *///?} else
        return EntityType.ZOMBIE;
    }

    // ------------------------------------------------------------------ NBT

    /** The keys of a compound tag (getAllKeys() was renamed keySet() in 1.21.5). */
    public static java.util.Set<String> keys(net.minecraft.nbt.CompoundTag t) {
        //? if >=1.21.5 {
        /*return t.keySet();
        *///?} else
        return t.getAllKeys();
    }

    /** An entity's saved data, as written to disk, without its type id. */
    public static net.minecraft.nbt.CompoundTag entityTag(net.minecraft.world.entity.Entity e) {
        //? if >=1.21.6 {
        /*var out = net.minecraft.world.level.storage.TagValueOutput.createWithContext(net.minecraft.util.ProblemReporter.DISCARDING, e.registryAccess());
        e.saveWithoutId(out);
        return out.buildResult();
        *///?} else
        return e.saveWithoutId(new net.minecraft.nbt.CompoundTag());
    }

    // ------------------------------------------------------------------ resources

    /**
     * Whether the block or item texture atlas holds this sprite. Some sprites are made at load time rather than read
     * from a file (armor trim palettes), so a missing file alone does not mean a missing texture.
     */
    public static boolean atlasHasSprite(Minecraft mc, ResourceLocation texture) {
        //? if >=1.21.9 {
        /*for (String atlas : java.util.List.of("blocks", "items")) {
            try {
                if (hasSprite(mc.getAtlasManager().getAtlasOrThrow(ResourceLocation.withDefaultNamespace(atlas)), texture)) return true;
            } catch (RuntimeException e) {
                // no such atlas in this version
            }
        }
        return false;
        *///?} else
        return hasSprite(mc.getModelManager().getAtlas(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS), texture);
    }

    private static boolean hasSprite(net.minecraft.client.renderer.texture.TextureAtlas atlas, ResourceLocation texture) {
        return !atlas.getSprite(texture).contents().name().equals(net.minecraft.client.renderer.texture.MissingTextureAtlasSprite.getLocation());
    }

    /** A team's color, as /team takes it (e.g. "red"), or "reset" for none. */
    public static String teamColor(net.minecraft.world.scores.PlayerTeam t) {
        //? if >=26.2 {
        /*return t.getColor().map(net.minecraft.world.scores.TeamColor::getSerializedName).orElse("reset");
        *///?} else
        return t.getColor().getName();
    }
}
