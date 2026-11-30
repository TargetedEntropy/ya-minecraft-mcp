package dev.yamc.mcp.tools;

import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.platform.ToolGroup;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * A group's tools, and what to tell the model about them.
 *
 * @param instructions lines starting with "- "
 */
record ToolSet(ToolGroup group, String instructions, List<Consumer<ToolRegistry>> tools) {

    /** Adds the tools, available while the group is on. */
    void addTo(ToolRegistry r) {
        Tool.Gate gate = new Tool.Gate(group::isOn, "The '" + group.id + "' tools are turned off (config: tools.toolGroups).");
        r.addAll(gate, g -> tools.forEach(t -> t.accept(g)));
    }

    /** General instructions followed by those of the groups that are on. */
    static String instructions(String general, List<ToolSet> sets, Predicate<ToolGroup> on) {
        StringBuilder s = new StringBuilder(general.strip());
        for (ToolSet set : sets) if (on.test(set.group)) s.append('\n').append(set.instructions.strip());
        return s.toString();
    }
}
