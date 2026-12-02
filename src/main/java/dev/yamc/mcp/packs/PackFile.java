package dev.yamc.mcp.packs;

import dev.yamc.mcp.mcp.ToolException;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/** A file in packs: its kind and its id (namespace:path). Uses no Minecraft classes. */
public record PackFile(Kind kind, String id) {
    /** Also the names of the folders in a pack. */
    public enum Kind {
        ASSETS, DATA;

        private String folder() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * @param path an id, or the file's full path in a pack, such as assets/mymod/models/item/gear.json
     * @param kind the kind that was asked for, or null for that of the full path (else assets)
     */
    public static PackFile parse(String path, @Nullable Kind kind) {
        path = path.trim();
        for (Kind k : Kind.values()) {
            String prefix = k.folder() + "/";
            if (!path.startsWith(prefix)) continue;
            String[] parts = path.substring(prefix.length()).split("/", 2);
            if (parts.length < 2 || parts[0].isEmpty() || parts[1].isEmpty())
                throw new ToolException("'" + path + "' needs a namespace and a file, as in " + prefix + "mymod/folder/file.json.");
            if (kind != null && kind != k)
                throw new ToolException("'" + path + "' is in " + prefix + ", but kind is " + kind.folder() + ". Leave out kind, or change one of them.");
            return new PackFile(k, parts[0] + ":" + parts[1]);
        }
        return new PackFile(kind == null ? Kind.ASSETS : kind, path);
    }
}
