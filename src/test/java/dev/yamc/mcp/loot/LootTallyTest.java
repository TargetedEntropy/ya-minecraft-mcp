package dev.yamc.mcp.loot;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LootTallyTest {
    @Test
    void chancesAndAmountsArePerRoll() {
        LootTally t = new LootTally();
        t.add(Map.of("a", 2, "b", 1));
        t.add(Map.of("a", 4));
        t.add(Map.of());
        t.add(Map.of("a", 3));
        JsonObject o = new JsonObject();
        t.addTo(o);
        assertEquals(4, o.get("rolls").getAsInt());
        assertEquals(0.25, o.get("empty_chance").getAsDouble());
        JsonObject a = o.getAsJsonArray("items").get(0).getAsJsonObject();
        assertEquals("a", a.get("item").getAsString());
        assertEquals(0.75, a.get("chance").getAsDouble());
        assertEquals(2.25, a.get("average_per_roll").getAsDouble());
        assertEquals(2, a.get("min_when_dropped").getAsInt());
        assertEquals(4, a.get("max_when_dropped").getAsInt());
    }
}
