package dev.yamc.mcp.tools;

import dev.yamc.mcp.YamcMcp;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.datafixers.util.Pair;
import dev.yamc.mcp.json.RecipeJson;
import dev.yamc.mcp.recipe.RecipeView;
import dev.yamc.mcp.json.RegistryJson;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.util.AtomicFiles;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.IdFilter;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.Source;
import dev.yamc.mcp.util.Regs;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;

import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.io.OutputStreamWriter;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Set;

final class ExportTools {
    private ExportTools() {}

    static void register(ToolRegistry r) {
        r.add(Tool.changing("export_data").title("Export data to disk")
                .desc("Dump registries (ids, names, tags, and codec JSON for data-driven entries), tags and recipes to JSON files under <game dir>/yamcmcp-export/<timestamp>/ for offline analysis or grep. Returns the directory and file counts.")
                .schema(Schema.of().strArray("what", "Any of " + String.join(", ", Args.choices(What.class)) + " (default all).")
                        .str("namespace", "Only registries whose id is in this namespace (registries/tags export).")
                        .str("query", "Only registries whose id contains this (registries/tags export)."))
                .anyThread()
                .handler(ExportTools::export));
    }

    private enum What { REGISTRIES, TAGS, RECIPES }

    static ToolResult export(Args a) throws Exception {
        Set<What> what = a.choiceSet("what", What.class);
        if (what.isEmpty()) what = EnumSet.allOf(What.class);
        boolean registries = what.contains(What.REGISTRIES), tags = what.contains(What.TAGS);
        IdFilter f = IdFilter.from(a);
        Path dir = newDirectory(YamcMcp.platform().gameDir().resolve("yamcmcp-export"),
                LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
        JsonObject summary = new JsonObject();
        summary.addProperty("directory", dir.toAbsolutePath().toString());
        if (registries || tags) {
            int files = 0, entries = 0;
            for (var e : ClientThread.call(Regs::all).entrySet()) {
                if (!f.test(e.getKey(), null)) continue;
                Path base = dir.resolve(e.getKey().getNamespace());
                String file = e.getKey().getPath() + ".json";
                if (registries) {
                    JsonObject out = new JsonObject();
                    out.addProperty("registry", e.getKey().toString());
                    out.addProperty("source", e.getValue().source());
                    JsonArray arr = entries(e.getValue().registry(), e.getValue().access());
                    out.add("entries", arr);
                    write(base.resolve("registries").resolve(file), out);
                    files++;
                    entries += arr.size();
                }
                if (tags) {
                    JsonObject t = tags(e.getValue().registry());
                    if (!t.isEmpty()) {
                        write(base.resolve("tags").resolve(file), t);
                        files++;
                    }
                }
            }
            summary.addProperty("registry_files", files);
            summary.addProperty("registry_entries", entries);
        }
        if (what.contains(What.RECIPES)) {
            try {
                RecipeSource src = RecipeSource.of(Source.AUTO);
                JsonArray arr = new JsonArray();
                src.recipes().stream().sorted(Comparator.comparing(RecipeView::id))
                        .forEach(r -> arr.add(RecipeJson.recipe(r, src.regs(), true)));
                write(dir.resolve("recipes.json"), arr);
                summary.addProperty("recipes", arr.size());
                summary.addProperty("recipe_source", src.origin().id());
                if (!src.origin().limits().isEmpty()) summary.add("recipe_limits", Json.strings(src.origin().limits()));
            } catch (InterruptedException ex) {
                throw ex;
            } catch (Exception ex) {
                YamcMcp.LOGGER.warn("export_data: recipes could not be exported", ex);
                summary.addProperty("recipes_error", ex.toString());
            }
        }
        return ToolResult.json(summary);
    }

    private static <T> JsonArray entries(Registry<T> reg, RegistryAccess access) {
        JsonArray arr = new JsonArray();
        Regs.holders(reg).sorted(Comparator.comparing((Holder.Reference<T> h) -> Regs.id(h.key())))
                .forEach(h -> arr.add(RegistryJson.entry(reg, h, access, true, true, true)));
        return arr;
    }

    private static <T> JsonObject tags(Registry<T> reg) {
        JsonObject tags = new JsonObject();
        Regs.tags(reg).sorted(Comparator.comparing((HolderSet.Named<T> s) -> s.key().location())).forEach(set ->
                tags.add("#" + set.key().location(), Json.strings(set.stream().map(Holder::getRegisteredName).sorted().toList())));
        return tags;
    }

    private static final Gson PRETTY = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    private static void write(Path p, JsonElement json) throws Exception {
        AtomicFiles.write(p, out -> {
            Writer w = new OutputStreamWriter(out, StandardCharsets.UTF_8);
            PRETTY.toJson(json, w);
            w.flush();
        });
    }

    /** A new directory named after the time, with a number added if two exports start in the same second. */
    private static Path newDirectory(Path parent, String name) throws Exception {
        Files.createDirectories(parent);
        for (int n = 1; ; n++) {
            try {
                return Files.createDirectory(parent.resolve(n == 1 ? name : name + "-" + n));
            } catch (FileAlreadyExistsException e) {
                // taken: try the next number
            }
        }
    }
}
