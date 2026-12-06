package dev.yamc.mcp.tools;

import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.platform.Settings;
import dev.yamc.mcp.mcp.Tool;

/** The config switches tools are gated on. */
final class Gates {
    private Gates() {}

    static final Tool.Gate ACTIONS = new Tool.Gate(() -> Settings.ENABLE_ACTIONS.get(),
            "Action tools are disabled (config: tools.enableActions=false).");
    static final Tool.Gate INTEGRATED_SERVER = new Tool.Gate(() -> Settings.ENABLE_INTEGRATED_SERVER_TOOLS.get(),
            "Integrated-server tools are disabled (config: tools.enableIntegratedServerTools=false).");
    static final Tool.Gate LOCATE = new Tool.Gate(() -> Settings.ENABLE_LOCATE.get(),
            "Locate tools are disabled (config: tools.enableLocate=false).");

    static final Tool.Gate MOD_CONFIGS = new Tool.Gate(() -> YamcMcp.platform().hasModConfigs(),
            "This mod loader has no shared config system (NeoForge only): edit the mod's file under config/ (shown by mod_config) "
                    + "and restart, or use the mod's own reload command if it has one.");

    static final Tool.Gate QUESTS = new Tool.Gate(dev.yamc.mcp.quests.Quests::available,
            "FTB Quests is not installed, or not supported: it needs Minecraft 1.21.1, 1.21.11 or 26.1.2, and a recent "
            + "enough FTB Quests release (the game log says which).");

    /** A tool that acts in the game: gated on tools.enableActions. */
    static Tool.Builder action(Tool.Builder tool) {
        return tool.gate(ACTIONS);
    }
}
