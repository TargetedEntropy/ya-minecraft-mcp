package dev.yamc.mcp.util;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Block;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

import java.util.stream.Collectors;
import java.util.Set;
import net.minecraft.world.item.Item;
import net.minecraft.core.Holder;
import dev.yamc.mcp.YamcMcp;
import com.mojang.serialization.Codec;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.ToolException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.storage.loot.LootDataType;

import org.jetbrains.annotations.Nullable;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Resolves registries across the three places a client can find them:
 * <ul>
 *   <li>static  - BuiltInRegistries (vanilla + modded), available even on the title screen</li>
 *   <li>synced  - data-driven registries the server sent to this client (biome, damage_type, enchantment, ...)</li>
 *   <li>integrated_server - every registry of the singleplayer/LAN-host server, incl. structures, worldgen and loot tables</li>
 * </ul>
 */
public final class Regs {
    private Regs() {}

    /** A registry, where it was read from, and the registry access to encode its entries with. */
    public record Resolved<T>(Registry<T> registry, String source, RegistryAccess access) {}

    private static volatile Map<ResourceKey<?>, Codec<?>> codecs;

    @Nullable
    public static ClientPacketListener connection() {
        return Minecraft.getInstance().getConnection();
    }

    @Nullable
    public static RegistryAccess clientAccess() {
        ClientPacketListener c = connection();
        return c == null ? null : c.registryAccess();
    }

    /**
     * Parses {@code "id"} or {@code "#tag"} against a registry into a holder set.
     * Throws a ToolException naming the registry if the entry or tag does not exist.
     */
    public static <T> HolderSet<T> holderSet(Registry<T> reg, String spec) {
        ResourceLocation id = Args.parseId(spec);
        String r = Regs.id(reg.key()).toString();
        if (spec.trim().startsWith("#"))
            return Regs.tag(reg, TagKey.create(reg.key(), id))
                    .orElseThrow(() -> new ToolException("Unknown tag #" + id + " in registry " + r + ". Use tags_list registry=" + r + "."));
        return Regs.holder(reg, id).<HolderSet<T>>map(HolderSet::direct)
                .orElseThrow(() -> new ToolException("Unknown entry '" + id + "' in registry " + r + ". Use registry_entries registry=" + r + " query=... to search."));
    }

    @Nullable
    /** The items named by an item id or #tag, or a ToolException. */
    public static Set<Item> items(String spec) {
        return holderSet(BuiltInRegistries.ITEM, spec).stream().map(Holder::value).collect(Collectors.toSet());
    }

    public static RegistryAccess serverAccess() {
        MinecraftServer s = IntegratedServer.get();
        if (s == null) return null;
        return Regs.serverRegistries(s);
    }

    /** Registry access used for codec encoding: the richest one available. */
    public static RegistryAccess bestAccess() {
        RegistryAccess s = serverAccess();
        if (s != null) return s;
        RegistryAccess c = clientAccess();
        if (c != null) return c;
        return RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    public static boolean isStatic(ResourceKey<? extends Registry<?>> key) {
        return BuiltInRegistries.REGISTRY.containsKey(Regs.id(key));
    }

    /** All known registries: id -> resolved (preferring client view for synced ones). */
    public static Map<ResourceLocation, Resolved<?>> all() {
        Map<ResourceLocation, Resolved<?>> out = new TreeMap<>();
        RegistryAccess server = serverAccess();
        if (server != null) server.registries().forEach(e -> out.put(Regs.id(e.key()), new Resolved<>(e.value(), sourceFor(e.key(), false), server)));
        RegistryAccess client = clientAccess();
        if (client != null) client.registries().forEach(e -> out.put(Regs.id(e.key()), new Resolved<>(e.value(), sourceFor(e.key(), true), client)));
        RegistryAccess stat = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        for (Registry<?> r : BuiltInRegistries.REGISTRY) out.putIfAbsent(Regs.id(r.key()), new Resolved<>(r, "static", stat));
        return out;
    }

    private static String sourceFor(ResourceKey<? extends Registry<?>> key, boolean client) {
        if (isStatic(key)) return "static";
        return client ? "synced" : "integrated_server";
    }

    /** AUTO: client view first, then integrated server, then static. CLIENT: never the server. SERVER: only the server. */
    public static Resolved<?> resolve(ResourceLocation id, Source pref) {
        ResourceKey<Registry<Object>> key = ResourceKey.createRegistryKey(id);
        RegistryAccess client = clientAccess();
        if (pref == Source.SERVER) {
            RegistryAccess server = requireServerAccess();
            return Regs.<Object>registry(server, key).map(r -> new Resolved<>(r, sourceFor(key, false), server))
                    .orElseThrow(() -> new ToolException("Registry '" + id + "' not found on the integrated server."));
        }
        RegistryAccess server = serverAccess();
        if (client != null) {
            var r = Regs.<Object>registry(client, key);
            if (r.isPresent()) return new Resolved<>(r.get(), sourceFor(key, true), client);
        }
        if (pref == Source.AUTO && server != null) {
            var r = Regs.<Object>registry(server, key);
            if (r.isPresent()) return new Resolved<>(r.get(), sourceFor(key, false), server);
        }
        Registry<?> stat = Regs.staticRegistry(id);
        if (stat != null) return new Resolved<>(stat, "static", RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
        String hint = client == null ? " Not in a world, so only static registries are available." :
                (server == null ? " This may be a server-only registry (structures, worldgen, loot tables): those are only readable in singleplayer/LAN-host." : "");
        throw new ToolException("Unknown registry '" + id + "'." + hint + " Use registry_list to see available registries.");
    }

    private static RegistryAccess requireServerAccess() {
        IntegratedServer.require();
        return serverAccess();
    }

    /** Element codec for a data-driven registry, or null for static registries without one. */
    @SuppressWarnings("unchecked")
    @Nullable
    public static <T> Codec<T> elementCodec(ResourceKey<? extends Registry<T>> key) {
        Map<ResourceKey<?>, Codec<?>> m = codecs;
        if (m == null) {
            m = new HashMap<>(YamcMcp.platform().dataPackCodecs());
            //? if >=26.3 {
            /*for (var d : net.minecraft.resources.RegistryDataLoader.RELOADABLE_REGISTRIES) m.put(d.key(), d.elementCodec());
            *///?} else
            for (var lt : LootDataType.values().toList()) m.put(lt.registryKey(), lt.codec());
            codecs = m;
        }
        return (Codec<T>) m.get(key);
    }

    // ------------------------------------------------------------------ registries and loot tables (version differences)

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

    @Nullable
    public static ResourceLocation lootTable(Block b) {
        //? if >=1.21.2 {
        /*return b.getLootTable().map(Regs::id).orElse(null);
        *///?} else
        return b.getLootTable().location();
    }

    @Nullable
    public static ResourceLocation lootTable(EntityType<?> e) {
        //? if >=1.21.2 {
        /*return e.getDefaultLootTable().map(Regs::id).orElse(null);
        *///?} else
        return e.getDefaultLootTable().location();
    }

    // ------------------------------------------------------------------ ids as text

    /** An item's id as text, as results show it: minecraft:oak_log. */
    public static String name(net.minecraft.world.item.Item item) {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }

    public static String name(net.minecraft.world.level.block.Block block) {
        return BuiltInRegistries.BLOCK.getKey(block).toString();
    }

    public static String name(net.minecraft.world.entity.EntityType<?> type) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(type).toString();
    }
}
