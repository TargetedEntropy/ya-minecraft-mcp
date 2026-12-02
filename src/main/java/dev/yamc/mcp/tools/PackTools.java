package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.yamc.mcp.packs.PackFile;
import dev.yamc.mcp.packs.TagFiles;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.IntegratedServer;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Mc;
import dev.yamc.mcp.util.Paging;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Where the game's assets and data come from: which packs (mods, resource packs, datapacks) provide them. */
final class PackTools {
    private PackTools() {}

    static void register(ToolRegistry r) {
        r.add(Tool.reading("resource_trace").title("Trace a file to its packs")
                .desc("Every pack (mod, resource pack or datapack) that has a file, in load order: the last one is the one used (used=true). "
                        + "Some files are merged instead, so all of them count: lang files, sounds.json, atlases and tags (use tag_trace for tags). "
                        + "kind=assets: the client's files (textures, models, lang). kind=data: recipes, loot tables and so on (singleplayer only). "
                        + "Shows the files as the packs have them, so not changes made by code or scripts while loading (KubeJS, loot modifiers).")
                .schema(Schema.of().reqStr("path", "The file's id with its folder and extension, e.g. minecraft:textures/block/stone.png or mymod:recipe/gear.json, "
                                + "or its full path in a pack, e.g. assets/minecraft/textures/block/stone.png.")
                        .choice("kind", "assets or data (default: from a full path, else assets).", PackFile.Kind.class)
                        .bool("include_content", "Include the text of each version of the file (default false; text files only, cut at " + MAX_CONTENT + " bytes)."))
                .anyThread()
                .handler(PackTools::resourceTrace));

        r.add(Tool.reading("tag_trace").title("Trace a tag to its packs")
                .desc("Singleplayer only. Which packs (mods or datapacks) put each entry in a tag: the tag's files in load order, with replace "
                        + "and (NeoForge) removes applied, and for each entry the packs that add it. Entries starting with # are other tags: trace "
                        + "those too. It reads files, so it includes optional entries that do not exist, and not changes made by code or scripts; "
                        + "tag_members shows what is really in the tag.")
                .schema(Schema.of().reqStr("tag", "Tag id, e.g. #c:ingots or minecraft:mineable/pickaxe.")
                        .str("registry", "Registry id (default minecraft:item).")
                        .str("entry", "Only entries whose id contains this.")
                        .paging(100))
                .gate(Gates.INTEGRATED_SERVER)
                .anyThread()
                .handler(PackTools::tagTrace));
    }

    private static final int MAX_CONTENT = 20_000;

    private static List<Resource> serverFiles(ResourceLocation path) throws Exception {
        return IntegratedServer.call(s -> s.getResourceManager().getResourceStack(path));
    }

    private static ToolResult resourceTrace(Args a) throws Exception {
        PackFile file = PackFile.parse(a.reqStr("path"), a.has("kind") ? a.choice("kind", PackFile.Kind.ASSETS) : null);
        ResourceLocation path = Args.parseId(file.id());
        ResourceManager client = ClientThread.call(() -> Ctx.mc().getResourceManager());
        List<Resource> found = file.kind() == PackFile.Kind.DATA ? serverFiles(path) : client.getResourceStack(path);
        JsonArray files = new JsonArray();
        for (int i = 0; i < found.size(); i++) {
            JsonObject o = new JsonObject();
            o.addProperty("pack", found.get(i).sourcePackId());
            o.addProperty("used", i == found.size() - 1);
            if (a.bool("include_content", false)) content(found.get(i), o);
            files.add(o);
        }
        JsonObject o = new JsonObject();
        o.addProperty("path", path.toString());
        o.addProperty("kind", file.kind().name().toLowerCase(Locale.ROOT));
        o.addProperty("found", !files.isEmpty());
        o.add("files", files);
        if (files.isEmpty())
            o.addProperty("note", "No pack has this file. The path needs its folder and extension, as in textures/item/x.png or recipe/x.json.");
        return ToolResult.json(o);
    }

    private static void content(Resource r, JsonObject o) {
        try (InputStream in = r.open()) {
            byte[] b = in.readNBytes(MAX_CONTENT + 1);
            boolean cut = b.length > MAX_CONTENT;
            if (!cut) {
                o.addProperty("content", StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString());
                return;
            }
            o.addProperty("content", new String(b, 0, MAX_CONTENT, StandardCharsets.UTF_8));
            o.addProperty("content_cut", true);
        } catch (CharacterCodingException e) {
            o.addProperty("content_note", "not a text file");
        } catch (IOException e) {
            o.addProperty("content_note", "could not be read: " + e);
        }
    }

    private static ToolResult tagTrace(Args a) throws Exception {
        ResourceLocation tag = a.reqId("tag");
        ResourceLocation registry = a.has("registry") ? a.reqId("registry") : Mc.id(Registries.ITEM);
        String dir = Registries.tagsDirPath(ResourceKey.createRegistryKey(registry));
        ResourceLocation file = ResourceLocation.fromNamespaceAndPath(tag.getNamespace(), dir + "/" + tag.getPath() + ".json");
        List<Resource> found = serverFiles(file);
        if (found.isEmpty())
            throw new ToolException("No pack has " + file + ". Check the tag and registry with tags_list. A tag without a file was added by code or a script.");
        TagFiles files = new TagFiles();
        for (Resource r : found) {
            try (var reader = r.openAsReader()) {
                files.add(r.sourcePackId(), JsonParser.parseReader(reader).getAsJsonObject());
            } catch (Exception e) {
                files.addUnreadable(r.sourcePackId(), e.toString());
            }
        }
        String filter = a.str("entry", "").trim();
        List<Map.Entry<String, List<String>>> entries = new ArrayList<>(files.entries().entrySet());
        entries.removeIf(e -> !e.getKey().contains(filter));
        JsonObject o = Paging.page(entries, a, e -> {
            JsonObject j = new JsonObject();
            j.addProperty("id", e.getKey());
            j.add("added_by", Json.strings(e.getValue()));
            return j;
        }, 100);
        o.addProperty("tag", "#" + tag);
        o.addProperty("registry", registry.toString());
        o.add("files", files.files());
        return ToolResult.json(o);
    }
}
