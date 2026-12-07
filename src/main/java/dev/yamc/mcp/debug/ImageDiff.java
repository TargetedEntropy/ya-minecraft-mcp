package dev.yamc.mcp.debug;

import dev.yamc.mcp.util.AtomicFiles;
import dev.yamc.mcp.util.McClient;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.util.Json;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * Screenshot baselines for render regression checks: save a screenshot under a name, later compare a new one against
 * it pixel by pixel. Baselines are PNG files in the game folder's yamcmcp-baselines directory.
 */
public final class ImageDiff {
    private ImageDiff() {}

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]{1,64}");
    private static final int DIFF_COLOR = 0xFFFF0000;

    /**
     * @param differing pixels where some channel differs by more than the threshold
     * @param diffPng   the screenshot dimmed to grey with differing pixels in red, or null when nothing differs
     */
    public record Result(int width, int height, long differing, int maxDelta, byte @Nullable [] diffPng) {
        public double ratio() {
            return (double) differing / ((long) width * height);
        }

        JsonObject json(String baseline) {
            JsonObject c = new JsonObject();
            c.addProperty("baseline", baseline);
            c.addProperty("matches", differing == 0);
            c.addProperty("differing_pixels", differing);
            c.addProperty("differing_percent", Json.round(ratio() * 100));
            c.addProperty("max_channel_delta", maxDelta);
            if (diffPng != null) c.addProperty("diff_image", "second image: changed pixels in red over a grey copy of this screenshot");
            return c;
        }
    }

    /**
     * Compares a finished screenshot with a baseline: adds a {@code comparison} object to {@code meta} and, if anything
     * differs, the diff image to the result.
     * @param threshold per-channel difference (0-255) a pixel may have and still match
     */
    public static void addComparison(String name, int threshold, NativeImage img, ToolResult result, JsonObject meta) throws IOException {
        Result d = compare(img, name, threshold);
        meta.add("comparison", d.json(name));
        if (d.diffPng() != null) result.image(Base64.getEncoder().encodeToString(d.diffPng()), "image/png");
    }

    public static Path file(String name) {
        if (!NAME.matcher(name).matches()) throw new ToolException("Baseline names are 1-64 letters, digits, '_', '-' or '.'.");
        return YamcMcp.platform().gameDir().resolve("yamcmcp-baselines").resolve(name + ".png");
    }

    public static Path save(String name, byte[] png) throws IOException {
        Path f = file(name);
        AtomicFiles.write(f, out -> out.write(png));
        return f;
    }

    public static Result compare(NativeImage current, String name, int threshold) throws IOException {
        Path f = file(name);
        if (!Files.isRegularFile(f)) throw new ToolException("No baseline '" + name + "'. Save one first with screenshot_save_baseline.");
        try (InputStream in = Files.newInputStream(f); NativeImage base = NativeImage.read(in)) {
            int w = current.getWidth(), h = current.getHeight();
            if (base.getWidth() != w || base.getHeight() != h)
                throw new ToolException("Baseline '" + name + "' is " + base.getWidth() + "x" + base.getHeight() + " but this screenshot is " + w + "x" + h
                        + ": use the same max_width and window size.");
            long differing = 0;
            int maxDelta = 0;
            try (NativeImage diff = new NativeImage(w, h, false)) {
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int a = McClient.argb(current, x, y), b = McClient.argb(base, x, y);
                        int d = Math.max(Math.abs(((a >> 16) & 255) - ((b >> 16) & 255)),
                                Math.max(Math.abs(((a >> 8) & 255) - ((b >> 8) & 255)), Math.abs((a & 255) - (b & 255))));
                        maxDelta = Math.max(maxDelta, d);
                        if (d > threshold) {
                            differing++;
                            McClient.setArgb(diff, x, y, DIFF_COLOR);
                        } else {
                            int grey = (((a >> 16) & 255) * 3 + ((a >> 8) & 255) * 6 + (a & 255)) / 30; // dimmed luminance
                            McClient.setArgb(diff, x, y, 0xFF000000 | grey << 16 | grey << 8 | grey);
                        }
                    }
                }
                return new Result(w, h, differing, maxDelta, differing == 0 ? null : McClient.png(diff));
            }
        }
    }
}
