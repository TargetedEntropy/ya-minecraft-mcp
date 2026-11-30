package dev.yamc.mcp.loot;

import com.google.gson.JsonParser;
import dev.yamc.mcp.loot.LootSafety.Kind;
import dev.yamc.mcp.loot.LootSafety.Ref;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class LootSafetyTest {
    private static final String MAP = "{\"function\":\"minecraft:exploration_map\"}";
    private final Map<Ref, String> data = new HashMap<>();

    private void add(Kind kind, String id, String json) {
        data.put(new Ref(kind, id), json);
    }

    private String problem() {
        return LootSafety.problem("a:main", ref -> data.containsKey(ref) ? JsonParser.parseString(data.get(ref)) : null);
    }

    @Test
    void ordinaryTablesMayRefToThemselves() {
        add(Kind.TABLE, "a:main", "{\"pools\":[{\"entries\":[{\"type\":\"minecraft:loot_table\",\"value\":\"a:main\"},{\"type\":\"minecraft:item\",\"name\":\"a:exploration_map\"}]}]}");
        assertNull(problem()); // an item with that name is not the function
    }

    @Test
    void mapsAreFoundInTheTableAndInInlineAndNestedTables() {
        add(Kind.TABLE, "a:main", "{\"functions\":[" + MAP + "]}");
        assertEquals("table a:main makes treasure maps", problem());
        add(Kind.TABLE, "a:main", "{\"pools\":[{\"type\":\"loot_table\",\"value\":{\"functions\":[" + MAP + "]}}]}");
        assertEquals("table a:main makes treasure maps", problem());
        add(Kind.TABLE, "a:main", "{\"pools\":[{\"type\":\"minecraft:loot_table\",\"name\":\"nested\"}]}");
        add(Kind.TABLE, "minecraft:nested", "[" + MAP + "]");
        assertEquals("table minecraft:nested makes treasure maps", problem());
    }

    @Test
    void mapsAreFoundInItemModifiers() {
        add(Kind.TABLE, "a:main", "{\"functions\":[{\"function\":\"minecraft:reference\",\"name\":\"a:first\"}]}");
        add(Kind.ITEM_MODIFIER, "a:first", "[{\"function\":\"reference\",\"name\":\"a:second\"}]");
        add(Kind.ITEM_MODIFIER, "a:second", MAP);
        assertEquals("item modifier a:second makes treasure maps", problem());
    }

    /** From minecraft:chests/shipwreck_map of 26.3, which names functions by type. */
    @Test
    void mapsAreFoundInTheFormatOf263() {
        add(Kind.TABLE, "a:main", """
                {"type":"minecraft:chest","pools":[{"entries":[{"type":"minecraft:item","modifier":[
                  {"type":"minecraft:exploration_map","decoration":"minecraft:red_x","destination":"#minecraft:on_treasure_maps","zoom":1},
                  {"type":"minecraft:filtered","item_filter":{},"on_fail":{"type":"minecraft:discard"}}],
                  "name":"minecraft:buried_treasure_map"}],"rolls":1}]}""");
        assertEquals("table a:main makes treasure maps", problem());
        add(Kind.TABLE, "a:main", "{\"pools\":[{\"modifier\":{\"type\":\"minecraft:filtered\",\"on_fail\":\"a:map\"}}]}");
        add(Kind.ITEM_MODIFIER, "a:map", "{\"type\":\"minecraft:exploration_map\"}");
        assertEquals("item modifier a:map makes treasure maps", problem());
    }

    @Test
    void idsWithoutAReferenceAreFollowedWhereverFunctionsGo() {
        add(Kind.ITEM_MODIFIER, "a:map", MAP);
        for (String field : new String[]{"\"functions\":\"a:map\"", "\"functions\":[\"a:map\"]", "\"functions\":[{\"modifier\":\"a:map\"}]"}) {
            add(Kind.TABLE, "a:main", "{" + field + "}");
            assertEquals("item modifier a:map makes treasure maps", problem(), field);
        }
    }

    @Test
    void whatCannotBeFollowedIsAProblem() {
        add(Kind.TABLE, "a:main", "{\"functions\":[{\"function\":\"minecraft:reference\",\"name\":\"a:gone\"}]}");
        assertEquals("item modifier a:gone could not be checked", problem());
        add(Kind.ITEM_MODIFIER, "a:gone", "\"<encode error: x>\"");
        assertEquals("item modifier a:gone could not be read: <encode error: x>", problem());
        add(Kind.TABLE, "a:main", "{\"functions\":\"#a:tag\"}");
        assertEquals("item modifier #a:tag could not be checked", problem());
        // Predicates have no functions, so they do not matter.
        add(Kind.TABLE, "a:main", "{\"conditions\":[{\"condition\":\"minecraft:reference\",\"name\":\"a:gone\"}]}");
        assertNull(problem());
    }
}
