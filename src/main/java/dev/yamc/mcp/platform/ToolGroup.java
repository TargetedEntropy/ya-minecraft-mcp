package dev.yamc.mcp.platform;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Names of sets of tools that can be left out (config: tools.toolGroups), so that the model has fewer to choose from.
 * This is not a safety switch: tools have gates of their own for that, whatever groups are on.
 */
public enum ToolGroup {
    /** Reading the game: player, world, blocks, entities, screens, events, screenshots. */
    PLAYER,
    /** Acting in the game. */
    ACTIONS,
    /** Registries, tags, recipes, loot and worldgen data, and where they come from. */
    MODPACK,
    /** Saving, comparing and planning areas. */
    BUILDING,
    /** Places and container contents remembered between sessions. */
    MEMORY,
    /** Logs, inspection, tests and performance, for developing mods. */
    DEV;

    public final String id = name().toLowerCase(Locale.ROOT);

    public static List<String> ids() {
        return Arrays.stream(values()).map(g -> g.id).toList();
    }

    public boolean isOn() {
        return isOn(Settings.TOOL_GROUPS.get());
    }

    /** With none configured, all are on. Names that are no group are ignored, so a typo alone does not turn every tool off. */
    boolean isOn(List<String> configured) {
        List<String> on = configured.stream().map(s -> s.trim().toLowerCase(Locale.ROOT)).filter(ids()::contains).toList();
        return on.isEmpty() || on.contains(id);
    }
}
