package dev.yamc.mcp.debug;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ValueHistoryTest {
    @Test
    void onlyChangesAreKeptWithTheirTick() {
        ValueHistory h = new ValueHistory(10);
        h.add(100, Map.of("energy", "5"));
        h.add(100, Map.of("energy", "99")); // the same tick again
        h.add(101, Map.of("energy", "5"));
        h.add(104, Map.of("energy", "6", "lit", "true"));
        h.add(105, Map.of("lit", "true"));
        JsonObject o = h.json();
        assertEquals(5, o.get("ticks").getAsInt());
        assertEquals(4, o.get("samples").getAsInt());
        assertEquals(2, o.get("missed_ticks").getAsInt());
        assertEquals("5", o.getAsJsonObject("start").get("energy").getAsString());
        assertEquals(3, o.getAsJsonArray("changes").size());
        JsonObject gone = o.getAsJsonArray("changes").get(2).getAsJsonObject();
        assertEquals(5, gone.get("tick").getAsInt());
        assertEquals("6", gone.get("from").getAsString());
        assertFalse(gone.has("to"));
    }

    @Test
    void changesAreLimited() {
        ValueHistory h = new ValueHistory(2);
        for (int i = 0; i < 6; i++) h.add(i, Map.of("n", "" + i));
        assertEquals(2, h.json().getAsJsonArray("changes").size());
        assertEquals(3, h.json().get("changes_not_shown").getAsInt());
    }

    @Test
    void valuesAreNamedByPath() {
        var json = JsonParser.parseString("{\"Items\":[{\"id\":\"a:b\",\"count\":2}],\"on\":true}");
        assertEquals(Map.of("nbt.Items[0].id", "a:b", "nbt.Items[0].count", "2", "nbt.on", "true"),
                ValueHistory.flatten("nbt", json, p -> true));
        assertEquals(Map.of("nbt.on", "true"), ValueHistory.flatten("nbt", json, p -> p.contains("on") && !p.contains("count")));
    }
}
