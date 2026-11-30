package dev.yamc.mcp.packs;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TagFilesTest {
    private static JsonObject json(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }

    @Test
    void entriesKeepEveryPackThatAddsThem() {
        TagFiles t = new TagFiles();
        t.add("vanilla", json("{\"values\":[\"stone\",\"#minecraft:logs\"]}"));
        t.add("mod", json("{\"values\":[{\"id\":\"minecraft:stone\",\"required\":false},{\"id\":\"#c:ores\",\"required\":false}]}"));
        assertEquals(Map.of("minecraft:stone", List.of("vanilla", "mod"), "#minecraft:logs", List.of("vanilla"), "#c:ores", List.of("mod")), t.entries());
    }

    @Test
    void replaceAndRemoveTakeOutWhatCameBefore() {
        TagFiles t = new TagFiles();
        t.add("vanilla", json("{\"values\":[\"a:a\",\"a:b\"]}"));
        t.add("pack", json("{\"replace\":true,\"values\":[\"a:c\",\"a:d\"]}"));
        t.add("top", json("{\"values\":[],\"remove\":[\"a:d\"]}"));
        assertEquals(Map.of("a:c", List.of("pack")), t.entries());
        assertEquals(2, t.files().get(1).getAsJsonObject().get("dropped").getAsInt());
        assertEquals("a:d", t.files().get(2).getAsJsonObject().getAsJsonArray("removes").get(0).getAsString());
    }
}
