package dev.yamc.mcp.building;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegionTest {
    private static final String LOG = "minecraft:oak_log[axis=y]", SIDEWAYS = "minecraft:oak_log[axis=x]", AIR = "minecraft:air";

    @Test
    void readsBackWhatItWrites() {
        Region.Builder b = new Region.Builder(4);
        for (String s : new String[]{LOG, AIR, SIDEWAYS, LOG}) b.add(s);
        Region r = b.build("minecraft:overworld", -5, 60, 7, 2, 1, 2);
        Region read = Region.read(r.json());
        assertEquals(r.palette(), read.palette());
        assertArrayEquals(new int[]{0, 1, 2, 0}, read.blocks());
        assertEquals(-5, read.x());
        assertEquals(SIDEWAYS, read.state(2));
    }

    @Test
    void damagedFilesAreRefused() {
        Region.Builder b = new Region.Builder(1);
        b.add(AIR);
        JsonObject json = b.build("d", 0, 0, 0, 1, 1, 1).json();
        JsonObject otherFormat = json.deepCopy();
        otherFormat.addProperty("format", 99);
        assertThrows(RuntimeException.class, () -> Region.read(otherFormat));
        JsonObject outside = json.deepCopy();
        outside.getAsJsonArray("blocks").set(0, new com.google.gson.JsonPrimitive(5));
        assertThrows(RuntimeException.class, () -> Region.read(outside));
        JsonObject tooFew = json.deepCopy();
        tooFew.getAsJsonArray("size").set(0, new com.google.gson.JsonPrimitive(3));
        assertThrows(RuntimeException.class, () -> Region.read(tooFew));
    }

    @Test
    void differences() {
        assertNull(Region.difference(LOG, LOG, false));
        assertNull(Region.difference(AIR, "minecraft:cave_air", false));
        assertEquals(Region.Difference.WRONG, Region.difference(LOG, SIDEWAYS, false));
        assertNull(Region.difference(LOG, SIDEWAYS, true));
        assertEquals(Region.Difference.MISSING, Region.difference(LOG, AIR, true));
        assertEquals(Region.Difference.EXTRA, Region.difference(AIR, LOG, true));
    }

    @Test
    void itemsPerBlock() {
        assertEquals(1, Region.itemsFor(LOG));
        assertEquals(1, Region.itemsFor("minecraft:oak_door[facing=north,half=lower]"));
        assertEquals(0, Region.itemsFor("minecraft:oak_door[facing=north,half=upper]"));
        assertEquals(0, Region.itemsFor("minecraft:red_bed[facing=north,part=head]"));
        assertEquals(1, Region.itemsFor("minecraft:oak_stairs[half=top]")); // not a second half
        assertEquals(2, Region.itemsFor("minecraft:oak_slab[type=double,waterlogged=false]"));
        assertEquals(3, Region.itemsFor("minecraft:candle[candles=3,lit=false]"));
    }

    @Test
    void aComparisonCountsEachKindAndUnloadedBlocks() {
        Comparison c = new Comparison(false);
        assertNull(c.add("minecraft:stone", "minecraft:stone"));
        assertEquals(Region.Difference.WRONG, c.add("minecraft:oak_log[axis=y]", "minecraft:oak_log[axis=x]"));
        assertEquals(Region.Difference.MISSING, c.add("minecraft:stone", "minecraft:cave_air"));
        assertNull(c.add("minecraft:stone", null));
        assertEquals(1, c.count(Region.Difference.WRONG));
        assertEquals(0, c.count(Region.Difference.EXTRA));
        assertEquals(1, c.unloaded());
        assertFalse(c.same());
        Comparison ids = new Comparison(true);
        assertNull(ids.add("minecraft:oak_log[axis=y]", "minecraft:oak_log[axis=x]"));
        assertTrue(ids.same());
    }
}
