package dev.yamc.mcp.loot;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LootContentsTest {
    @Test
    void findsItemsTagsAndNestedTables() {
        LootContents c = LootContents.of(JsonParser.parseString("""
                {"pools":[{"entries":[
                  {"type":"minecraft:item","name":"minecraft:bone"},
                  {"type":"minecraft:tag","name":"minecraft:logs"},
                  {"type":"minecraft:loot_table","value":"minecraft:chests/igloo"},
                  {"type":"minecraft:loot_table","name":"minecraft:old_style"},
                  {"type":"minecraft:loot_table","value":{"pools":[{"entries":[{"type":"minecraft:item","name":"minecraft:apple"}]}]}}
                ]}]}"""));
        assertEquals(List.of("minecraft:apple", "minecraft:bone"), List.copyOf(c.items()));
        assertEquals(List.of("#minecraft:logs"), List.copyOf(c.tags()));
        assertEquals(List.of("minecraft:chests/igloo", "minecraft:old_style"), List.copyOf(c.tables()));
    }

    @Test
    void aTypeThatIsNotTextIsSkipped() {
        LootContents c = LootContents.of(JsonParser.parseString("""
                {"type":{"modded":true},"value":"x","entries":[{"type":"minecraft:item","name":"minecraft:stick"}]}"""));
        assertEquals(List.of("minecraft:stick"), List.copyOf(c.items()));
        assertEquals(List.of(), List.copyOf(c.tables()));
    }
}
