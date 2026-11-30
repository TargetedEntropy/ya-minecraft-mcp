package dev.yamc.mcp.tools;

import dev.yamc.mcp.platform.ToolGroup;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ToolSetTest {
    @Test
    void onlyGroupsThatAreOnAddInstructions() {
        List<ToolSet> sets = List.of(new ToolSet(ToolGroup.PLAYER, "- player\n", List.of()), new ToolSet(ToolGroup.DEV, "- dev\n", List.of()));
        assertEquals("always\n- player\n- dev", ToolSet.instructions("always\n", sets, g -> true));
        assertEquals("always\n- player", ToolSet.instructions("always\n", sets, g -> g != ToolGroup.DEV));
        assertEquals("always", ToolSet.instructions("always\n", sets, g -> false));
    }
}
