package dev.yamc.mcp.mcp;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolTest {
    private static final Tool TOOL = Tool.reading("t").schema(Schema.of().str("name", "").paging(5)).handler(a -> null);

    private static void check(Tool t, String args) {
        t.checkArgumentNames(JsonParser.parseString(args).getAsJsonObject());
    }

    @Test
    void unknownArgumentsAreRefused() {
        assertDoesNotThrow(() -> check(TOOL, "{\"name\":\"x\",\"cursor\":null}"));
        String message = assertThrows(ToolException.class, () -> check(TOOL, "{\"nmae\":\"x\"}")).getMessage();
        assertTrue(message.contains("'nmae'") && message.contains("name, page_size, cursor"), message);
        assertThrows(ToolException.class, () -> check(Tool.reading("none").handler(a -> null), "{\"x\":1}"));
    }

    @Test
    void aGroupGateHidesItsToolsAndKeepsTheirOwnGates() {
        boolean[] on = {true, true};
        ToolRegistry r = new ToolRegistry();
        r.addAll(new Tool.Gate(() -> on[0], "group off"),
                g -> g.add(Tool.changing("a").gate(new Tool.Gate(() -> on[1], "actions off")).handler(a -> null)));
        assertEquals(1, r.visible().size());
        on[1] = false;
        assertEquals("actions off", r.get("a").gateReason());
        on[0] = false;
        assertEquals("group off", r.get("a").gateReason());
        assertTrue(r.visible().isEmpty());
    }
}
