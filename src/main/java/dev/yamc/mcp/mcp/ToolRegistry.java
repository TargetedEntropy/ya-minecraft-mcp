package dev.yamc.mcp.mcp;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public final class ToolRegistry {
    private final Map<String, Tool> tools = new LinkedHashMap<>();

    public ToolRegistry add(Tool t) {
        if (tools.put(t.name(), t) != null) throw new IllegalStateException("Duplicate tool " + t.name());
        return this;
    }

    /** Adds the tools that {@code register} adds, each also behind this gate. */
    public ToolRegistry addAll(Tool.Gate gate, Consumer<ToolRegistry> register) {
        ToolRegistry group = new ToolRegistry();
        register.accept(group);
        for (Tool t : group.all()) add(t.gatedBy(gate));
        return this;
    }

    public Tool get(String name) {
        return tools.get(name);
    }

    public Collection<Tool> all() {
        return tools.values();
    }

    /** Tools advertised in tools/list (tools disabled by config are hidden). */
    public List<Tool> visible() {
        return tools.values().stream().filter(t -> t.gateReason() == null).toList();
    }
}
