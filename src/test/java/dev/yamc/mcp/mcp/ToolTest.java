package dev.yamc.mcp.mcp;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolTest {
    private static final Tool TOOL = Tool.reading("t", Tool.From.LOCAL).schema(Schema.of().str("name", "").paging(5)).handler(a -> null);

    private static JsonObject check(Tool t, String args) {
        JsonObject o = JsonParser.parseString(args).getAsJsonObject();
        t.checkArguments(o);
        return o;
    }

    private enum Mode { SUMMARY, LIST }

    private static final Tool MODES = Tool.reading("m", Tool.From.LOCAL).schema(Schema.of().choice("mode", "", Mode.class)
            .enumStr("level", "", false, "INFO", "WARN")).handler(a -> null);

    @Test
    void valuesOutsideAnEnumAreRefusedAndCaseIsNormalized() {
        String message = assertThrows(ToolException.class, () -> check(MODES, "{\"mode\":\"lst\"}")).getMessage();
        assertTrue(message.contains("'lst'") && message.contains("summary, list"), message);
        assertEquals("list", check(MODES, "{\"mode\":\" LIST\"}").get("mode").getAsString());
        assertEquals("WARN", check(MODES, "{\"level\":\"warn\"}").get("level").getAsString());
        assertEquals(Mode.LIST, new Args(check(MODES, "{\"mode\":\"List\"}")).choice("mode", Mode.SUMMARY));
    }

    @Test
    void defaultsAreFilledInSoHandlersAndSchemaAgree() {
        assertEquals(5, check(TOOL, "{}").get("page_size").getAsInt());
        assertEquals(7, check(TOOL, "{\"page_size\":7}").get("page_size").getAsInt());
        assertEquals(5, check(TOOL, "{\"page_size\":null}").get("page_size").getAsInt());
    }

    @Test
    void requiredAndOptionalChoices() {
        Args none = new Args(new JsonObject());
        assertNull(none.optChoice("mode", Mode.class));
        assertThrows(ToolException.class, () -> none.reqChoice("mode", Mode.class));
        assertEquals(Mode.SUMMARY, new Args(JsonParser.parseString("{\"mode\":\"summary\"}").getAsJsonObject()).reqChoice("mode", Mode.class));
    }

    @Test
    void unknownArgumentsAreRefused() {
        assertDoesNotThrow(() -> check(TOOL, "{\"name\":\"x\",\"cursor\":null}"));
        String message = assertThrows(ToolException.class, () -> check(TOOL, "{\"nmae\":\"x\"}")).getMessage();
        assertTrue(message.contains("'nmae'") && message.contains("name, page_size, cursor"), message);
        assertThrows(ToolException.class, () -> check(Tool.reading("none", Tool.From.LOCAL).handler(a -> null), "{\"x\":1}"));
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

    @Test
    void aReadingToolSaysWhereItsDataComesFrom() {
        Tool client = Tool.reading("c", Tool.From.CLIENT).desc("Reads something").handler(a -> null);
        assertTrue(client.description().startsWith("Reads something. Data: the client's view"), client.description());
        Tool server = Tool.reading("s", Tool.From.SERVER).desc("Reads it.").handler(a -> null);
        assertTrue(server.description().startsWith("Reads it. Data: the world's own server"), server.description());
        assertEquals("Does it.", Tool.changing("x").desc("Does it.").handler(a -> null).description());
    }
}
