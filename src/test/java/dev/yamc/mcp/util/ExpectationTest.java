package dev.yamc.mcp.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExpectationTest {
    private static final JsonElement RESULT = JsonParser.parseString(
            "{\"confirmed\":true,\"count\":3,\"pos\":{\"x\":1.5},\"items\":[{\"id\":\"minecraft:stone\"},{\"id\":\"minecraft:dirt\"}]}");

    private static JsonObject expect(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    @Test
    void findsValuesByPath() {
        assertEquals("minecraft:dirt", Expectation.at(RESULT, "items.1.id").getAsString());
        assertEquals(1.5, Expectation.at(RESULT, "pos.x").getAsDouble());
        assertNull(Expectation.at(RESULT, "items.2.id"));
        assertNull(Expectation.at(RESULT, "confirmed.more"));
        assertNull(Expectation.at(RESULT, "items.x"));
    }

    @Test
    void comparesNumbersAsNumbers() {
        assertTrue(Expectation.differences(expect("{\"count\":3.0,\"confirmed\":true,\"items.0.id\":\"minecraft:stone\",\"pos\":{\"x\":1.5}}"), RESULT).isEmpty());
    }

    @Test
    void saysWhatDiffers() {
        assertEquals(List.of("confirmed should be false, and is true", "stopped should be \"x\", and is missing", "count should be \"3\", and is 3"),
                Expectation.differences(expect("{\"confirmed\":false,\"stopped\":\"x\",\"count\":\"3\"}"), RESULT));
    }
}
