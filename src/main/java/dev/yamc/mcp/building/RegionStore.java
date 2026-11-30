package dev.yamc.mcp.building;

import com.google.gson.JsonParser;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.util.AtomicFiles;
import dev.yamc.mcp.util.Json;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Saved regions, each in a compressed file named after it. */
public record RegionStore(Path dir) {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,63}");
    private static final String EXTENSION = ".json.gz";

    /** The file of a region, which may not exist; a ToolException if the name cannot be used. */
    public Path file(String name) {
        if (!NAME.matcher(name).matches()) throw new ToolException("Region names are 1-64 letters, digits, '_', '-' or '.', not starting with a dot.");
        return dir.resolve(name + EXTENSION);
    }

    public void save(String name, Region region) throws IOException {
        AtomicFiles.write(file(name), out -> {
            try (Writer w = new OutputStreamWriter(new GZIPOutputStream(out), StandardCharsets.UTF_8)) {
                Json.GSON.toJson(region.json(), w);
            }
        });
    }

    /** A saved region, or a ToolException. */
    public Region load(String name) throws IOException {
        Path f = file(name);
        if (!Files.isRegularFile(f)) throw new ToolException("No region '" + name + "'. " + saved());
        try (var in = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(f)), StandardCharsets.UTF_8))) {
            return Region.read(JsonParser.parseReader(in).getAsJsonObject());
        } catch (IOException | RuntimeException e) {
            throw new ToolException("Region '" + name + "' could not be read (" + e.getMessage() + "). Save it again with region_save.");
        }
    }

    private String saved() throws IOException {
        if (!Files.isDirectory(dir)) return "None are saved: use region_save.";
        try (var files = Files.list(dir)) {
            List<String> names = files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(EXTENSION))
                    .map(n -> n.substring(0, n.length() - EXTENSION.length())).sorted().limit(50).toList();
            return names.isEmpty() ? "None are saved: use region_save." : "Saved: " + String.join(", ", names) + ".";
        }
    }
}
