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
        *///?} else {
        // A client never works out how dark the sky is, so its isDay is always true: by the clock there.
        return l.isClientSide() ? !l.dimensionType().hasFixedTime() && Math.floorMod(l.getDayTime(), 24000L) < 12542 : l.isDay();
        //?}
    }

    public static String profileName(com.mojang.authlib.GameProfile g) {
        //? if >=1.21.9 {
        /*return g.name();
        *///?} else
        return g.getName();
    }

    public static java.util.UUID profileId(com.mojang.authlib.GameProfile g) {
        //? if >=1.21.9 {
        /*return g.id();
        *///?} else
        return g.getId();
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

    /** How many ticks an item burns as fuel in a furnace; 0 if it is no fuel, or if only the server can tell. */
    public static int burnTicks(net.minecraft.world.level.Level level, ItemStack stack) {
        //? if >=26.3 {
        /*var fuel = stack.get(net.minecraft.core.component.DataComponents.COOKING_FUEL);
        if (fuel == null) return 0;
        if (fuel.burnTime() instanceof net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt.Constant c) return c.value();
        // The game's own fuels name a number that only the server has: read it in single player.
        MinecraftServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null || !(fuel.burnTime() instanceof net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt.Reference r)) return 0;
        var registries = server.reloadableRegistries().lookup();
        var provider = registries.lookup(net.minecraft.core.registries.Registries.CONTEXT_INT_PROVIDER).flatMap(l -> l.get(r.key())).map(Holder::value).orElse(null);
        if (provider == null) return 0;
        // It is the time in a furnace, divided by how much faster the block cooks: the time in a furnace is "left".
        var json = Json.encode(net.minecraft.world.level.storage.loot.providers.number.ints.ContextIntProviders.DIRECT_CODEC, provider, registries);
        var time = json.isJsonObject() ? json.getAsJsonObject().get("left") : json;
        return time != null && time.isJsonPrimitive() && time.getAsJsonPrimitive().isNumber() ? time.getAsInt() : 0;
        *///?} elif >=1.21.2 {
        /*return level.fuelValues().burnDuration(stack);
        *///?} elif neoforge {
        /*return stack.getBurnTime(net.minecraft.world.item.crafting.RecipeType.SMELTING);
        *///?} else
        return net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity.getFuel().getOrDefault(stack.getItem(), 0);
    }
}
