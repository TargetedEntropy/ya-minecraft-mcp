package dev.yamc.mcp.platform;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsTest {
    @Test
    void everySettingIsInAll() throws Exception {
        List<Object> declared = new ArrayList<>();
        for (Field f : Settings.class.getFields()) if (Setting.class.isAssignableFrom(f.getType())) declared.add(f.get(null));
        assertEquals(declared, Settings.ALL); // in the order declared, so that each section is written once
    }

    @Test
    void toolGroups() {
        assertTrue(ToolGroup.DEV.isOn(List.of()));
        assertTrue(ToolGroup.DEV.isOn(List.of("player", " DEV ")));
        assertFalse(ToolGroup.DEV.isOn(List.of("player")));
        assertFalse(ToolGroup.DEV.isOn(List.of("player", "typo")));
        assertTrue(ToolGroup.DEV.isOn(List.of("typo"))); // no valid name: all are on
    }
}
