package dev.yamc.mcp.util;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CropTallyTest {
    @Test
    void countsByStageAndListsReadyOnesNearestFirst() {
        CropTally<String> t = new CropTally<>();
        t.add("wheat", 7, 7, true, "far", 9);
        t.add("wheat", 3, 7, false, "growing", 1);
        t.add("wheat", 7, 7, true, "near", 2);
        t.add("berries", 2, 3, true, "bush", 5);
        CropTally.Crop<String> wheat = t.crops().get("wheat");
        assertEquals(3, wheat.total());
        assertEquals(2, wheat.ready());
        assertEquals(7, wheat.max());
        assertEquals(Map.of(3, 1, 7, 2), wheat.byStage());
        assertEquals("near", wheat.nearestReady().pos());
        assertEquals(List.of("berries", "wheat"), List.copyOf(t.crops().keySet()));
        assertEquals(List.of("near", "bush", "far"), t.readyNearestFirst().stream().map(CropTally.Spot::pos).toList());
    }

    @Test
    void aCropWithNoneReadyHasNoNearest() {
        CropTally<String> t = new CropTally<>();
        t.add("carrots", 1, 7, false, "x", 1);
        assertNull(t.crops().get("carrots").nearestReady());
    }
}
