package dev.yamc.mcp.gear;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GearTest {
    private static Gear.Candidate<String> item(String name, boolean correct, float speed, int efficiency) {
        return new Gear.Candidate<>(name, correct, speed, efficiency);
    }

    private static List<String> names(List<Gear.Candidate<String>> ranked) {
        return ranked.stream().map(Gear.Candidate::item).toList();
    }

    @Test
    void efficiencyAddsLevelSquaredPlusOneOnlyToToolsFasterThanAHand() {
        assertEquals(8 + 26, item("a", true, 8, 5).effectiveSpeed());
        assertEquals(1, item("a", false, 1, 5).effectiveSpeed());
        assertEquals(4, item("a", true, 4, 0).effectiveSpeed());
    }

    @Test
    void aBlockThatNeedsTheRightToolPutsToolsThatGetItsDropsFirst() {
        var wood = item("wood", true, 2, 0);
        var fastWrong = item("shears", false, 15, 0);
        var diamond = item("diamond", true, 8, 0);
        assertEquals(List.of("diamond", "wood", "shears"), names(Gear.rank(List.of(wood, fastWrong, diamond), true)));
    }

    @Test
    void anyItemGetsTheDropsOfABlockThatDoesNotNeedTheRightTool() {
        assertTrue(item("a", false, 1, 0).getsDrops(false));
        assertFalse(item("a", false, 1, 0).getsDrops(true));
        assertTrue(item("a", true, 1, 0).getsDrops(true));
    }

    @Test
    void otherwiseTheFastestComesFirst() {
        var shovel = item("shovel", true, 4, 0);
        var pickaxe = item("pickaxe", false, 1, 0); // no faster than a hand: left out
        var fastPickaxe = item("efficient", false, 6, 3);
        assertEquals(List.of("efficient", "shovel"), names(Gear.rank(List.of(shovel, pickaxe, fastPickaxe), false)));
    }

    @Test
    void wearIsLowAtTheThresholdOrWithOneUseLeft() {
        assertFalse(new Gear.Wear(1400, 1561).low(10)); // 161 left: 10.3%
        assertTrue(new Gear.Wear(1405, 1561).low(10)); // 156 left: 9.99%
        assertTrue(new Gear.Wear(90, 100).low(10)); // exactly 10%
        assertTrue(new Gear.Wear(4, 5).low(1)); // one use left, whatever the percent
        assertEquals(9, new Gear.Wear(1405, 1561).percentLeft());
        assertEquals(156, new Gear.Wear(1405, 1561).left());
    }
}
