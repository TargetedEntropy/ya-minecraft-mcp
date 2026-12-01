package dev.yamc.mcp.platform;

import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Settings from a plain properties file, for loaders without a config system (Fabric). Missing or invalid values fall
 * back to the defaults. The file is written with every setting and its description on first start. Those that are
 * missing later, such as new ones after an update, are added at its end, and the rest of it stays as it is. Read once
 * at startup: changes need a game restart. Uses no Minecraft classes, not even for its log.
 */
public final class FileSettings implements Settings.Source {
    /** Gets what the log should say. */
    @FunctionalInterface
    public interface Log {
        /** @param problem what went wrong, or null if this is not a problem */
        void add(String message, @Nullable Exception problem);
    }

    private final Properties p = new Properties();

    private FileSettings() {}

    public static FileSettings load(Path file, Log log) {
        FileSettings s = new FileSettings();
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                s.p.load(r);
            } catch (IOException e) {
                log.add("Could not read " + file + "; using defaults", e);
                return s; // what is missing is not known
            }
            s.addMissing(file, log);
        } else {
            try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                w.write(template());
            } catch (IOException e) {
                log.add("Could not write " + file, e);
            }
        }
        return s;
    }

    @Override
    public <T> T get(Setting<T> setting) {
        return setting.parse(p.getProperty(setting.propertiesKey()));
    }

    /** Only adds to the file, so that nothing the player wrote can change. */
    private void addMissing(Path file, Log log) {
        List<Setting<?>> missing = new ArrayList<>();
        for (Setting<?> s : Settings.ALL) if (p.getProperty(s.propertiesKey()) == null) missing.add(s);
        if (missing.isEmpty()) return;
        // Two line breaks: the last line may have none, or end in a backslash, which joins the next line to it.
        String text = "\n\n# Added because they were missing, such as after an update. These are the defaults.\n" + describe(missing);
        try {
            Files.writeString(file, text, StandardOpenOption.APPEND);
            log.add("Added missing settings to " + file + ": " + missing.stream().map(Setting::propertiesKey).toList(), null);
        } catch (IOException e) {
            log.add("Could not add missing settings to " + file + "; using their defaults", e);
        }
    }

    private static String template() {
        return "# YAMC MCP settings. Restart the game after editing.\n" + describe(Settings.ALL);
    }

    /** Settings with their descriptions and defaults, in sections. */
    private static String describe(List<Setting<?>> settings) {
        StringBuilder out = new StringBuilder();
        String section = null;
        for (Setting<?> s : settings) {
            if (!s.section().equals(section)) out.append('\n');
            section = s.section();
            String comment = s.comment();
            if (s instanceof Setting.Int i) comment += " Range " + i.min() + "-" + i.max() + ".";
            if (s instanceof Setting.StrList) comment += "\nComma-separated.";
            comment.lines().forEach(line -> out.append("# ").append(line).append('\n'));
            out.append(s.propertiesKey()).append('=').append(s.defText()).append('\n');
        }
        return out.toString();
    }
}
