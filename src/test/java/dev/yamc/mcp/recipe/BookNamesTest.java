package dev.yamc.mcp.recipe;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookNamesTest {
    private static String path(String json) {
        return BookNames.path("stick", JsonParser.parseString(json));
    }

    @Test
    void theStationDecidesTheType() {
        assertEquals(Optional.of("minecraft:crafting"), BookNames.type("minecraft:crafting_shaped", "minecraft:crafting_table"));
        assertEquals(Optional.of("minecraft:smelting"), BookNames.type("minecraft:furnace", "minecraft:furnace"));
        assertEquals(Optional.of("minecraft:blasting"), BookNames.type("minecraft:furnace", "minecraft:blast_furnace"));
        assertEquals(Optional.of("minecraft:campfire_cooking"), BookNames.type("minecraft:furnace", "minecraft:campfire"));
    }

    @Test
    void machinesOfModsAreNotVanillaTypes() {
        assertEquals(Optional.empty(), BookNames.type("minecraft:crafting_shaped", "mod:big_table"));
        assertEquals(Optional.empty(), BookNames.type("minecraft:furnace", "mod:kiln"));
        assertEquals(Optional.empty(), BookNames.type("mod:display", "minecraft:furnace"));
    }

    @Test
    void idsOnlyDependOnWhatTheRecipeIs() {
        String id = path("{\"a\": 1, \"b\": {\"c\": 2, \"d\": [1, 2]}}");
        assertEquals(id, path("{\"b\": {\"d\": [1, 2], \"c\": 2}, \"a\": 1}"));
        assertNotEquals(id, path("{\"a\": 1, \"b\": {\"c\": 2, \"d\": [2, 1]}}"));
        assertNotEquals(id, path("{\"a\": 2, \"b\": {\"c\": 2, \"d\": [1, 2]}}"));
        assertTrue(id.matches("stick/\\d{1,15}"), id);
    }
}
