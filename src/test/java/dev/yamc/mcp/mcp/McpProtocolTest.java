package dev.yamc.mcp.mcp;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class McpProtocolTest {
    private final McpProtocol protocol = new McpProtocol(new ToolRegistry(), () -> "");

    private JsonObject handle(String json) {
        return protocol.handle(JsonParser.parseString(json).getAsJsonObject(), null);
    }

    @Test
    void aMethodThatIsNotTextIsAnInvalidRequest() {
        JsonObject r = handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":{\"x\":1}}");
        assertEquals(-32600, r.getAsJsonObject("error").get("code").getAsInt());
        assertNull(handle("{\"jsonrpc\":\"2.0\",\"method\":[1]}"));  // a notification gets no reply
    }

    @Test
    void clientFieldsOfTheWrongKindReadAsAbsent() {  // initialize reads protocolVersion and clientInfo this way
        JsonObject o = JsonParser.parseString("{\"protocolVersion\":5,\"clientInfo\":[],\"name\":\"x\"}").getAsJsonObject();
        assertNull(McpProtocol.str(o, "protocolVersion"));
        assertNull(McpProtocol.str(o, "missing"));
        assertEquals("x", McpProtocol.str(o, "name"));
        assertEquals(new JsonObject(), McpProtocol.object(o, "clientInfo"));
    }

    @Test
    void aToolNameThatIsNotTextIsRefused() {
        JsonObject r = handle("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":7}}");
        assertEquals(-32602, r.getAsJsonObject("error").get("code").getAsInt());
    }
}
