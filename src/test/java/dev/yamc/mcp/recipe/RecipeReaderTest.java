package dev.yamc.mcp.recipe;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecipeReaderTest {
    private static RawRecipe read(RecipeReader reader, String json) {
        return reader.read(JsonParser.parseString(json).getAsJsonObject());
    }

    private static RawRecipe create(String json) {
        return read(new CreateReader(), json);
    }

    private static RawRecipe gregTech(String json) {
        return read(new GregTechReader(), json);
    }

    @Test
    void createBrassNeedsHeat() {
        RawRecipe r = create("""
                {"type":"create:mixing","heat_requirement":"heated","ingredients":[{"tag":"c:ingots/copper"},{"tag":"c:ingots/zinc"}],
                 "results":[{"count":2,"id":"create:brass_ingot"}]}""");
        assertEquals(List.of(), r.gaps());
        assertEquals(2, r.inputs().size());
        assertEquals(2, r.outputs().get(0).amount());
        assertEquals("create:brass_ingot", ((RawRecipe.ItemOutput) r.outputs().get(0)).stack().get("id").getAsString());
        assertEquals("heated", r.requirements().get("heat").getAsString());
    }

    @Test
    void createKeepsEveryOutputAndItsChance() {
        RawRecipe r = create("""
                {"type":"create:crushing","ingredients":[{"item":"minecraft:gravel"}],"processing_time":250,
                 "results":[{"id":"minecraft:sand"},{"chance":0.1,"id":"minecraft:flint"},{"chance":0.05,"id":"minecraft:clay_ball"}]}""");
        assertEquals(List.of(), r.gaps());
        assertEquals(List.of(1.0, 0.1, 0.05), r.outputs().stream().map(RawRecipe.Output::chance).toList());
    }

    @Test
    void createReadsFluids() {
        RawRecipe r = create("""
                {"type":"create:mixing","ingredients":[{"item":"minecraft:sugar"},{"type":"neoforge:tag","amount":250,"tag":"c:milk"}],
                 "results":[{"amount":250,"id":"create:chocolate"}]}""");
        assertEquals(List.of(), r.gaps());
        assertInstanceOf(RawRecipe.FluidInput.class, r.inputs().get(1));
        assertEquals(250, r.inputs().get(1).amount());
        assertInstanceOf(RawRecipe.FluidOutput.class, r.outputs().get(0));
    }

    @Test
    void createReportsWhatItDoesNotKnow() {
        assertFalse(create("{\"type\":\"create:mixing\",\"ingredients\":[],\"results\":[],\"new_field\":1}").gaps().isEmpty());
        assertFalse(new CreateReader().reads(new RecipeReader.RecipeKind("create:sequenced_assembly", "")));
        assertFalse(new CreateReader().reads(new RecipeReader.RecipeKind("create:deploying", ""))); // may keep the held item
    }

    @Test
    void gregTechReadsItemsFluidsEnergyAndCircuits() {
        RawRecipe r = gregTech("""
                {"type":"gtceu:alloy_blast_smelter","duration":187,"data":{"ebf_temp":660},
                 "inputs":{"gtceu:item":[{"content":{"ingredient":{"tag":"c:dusts/lead"},"count":4}},
                   {"content":{"ingredient":{"configuration":5,"type":"gtceu:circuit"},"count":1},"chance":0}]},
                 "outputs":{"gtceu:fluid":[{"content":{"ingredient":{"fluid":"gtceu:battery_alloy"},"amount":720}}]},
                 "tickInputs":{"gtceu:eu":[{"content":16}]}}""");
        assertEquals(List.of(), r.gaps());
        assertEquals(4, r.inputs().get(0).amount());
        assertEquals(1, r.inputs().get(0).chance());
        assertEquals(0, r.inputs().get(1).chance()); // the circuit is not used up
        assertInstanceOf(RawRecipe.FluidOutput.class, r.outputs().get(0));
        assertEquals(720, r.outputs().get(0).amount());
        assertEquals(16, r.requirements().get("energy_in_per_tick").getAsInt());
        assertEquals(660, r.requirements().getAsJsonObject("data").get("ebf_temp").getAsInt());
    }

    @Test
    void gregTechChancesAreOutOfEachEntrysMaximum() {
        RawRecipe r = gregTech("""
                {"type":"gtceu:macerator","outputs":{"gtceu:item":[
                 {"content":{"ingredient":{"item":"a:a"},"count":1}},
                 {"content":{"ingredient":{"item":"a:b"},"count":1},"chance":5000},
                 {"content":{"ingredient":{"item":"a:c"},"count":1},"chance":1,"maxChance":4}]}}""");
        assertEquals(List.of(1.0, 0.5, 0.25), r.outputs().stream().map(RawRecipe.Output::chance).toList());
    }

    @Test
    void gregTechReportsWhatItCannotModel() {
        for (String json : new String[]{
                "{\"outputChanceLogics\":{\"gtceu:item\":\"gtceu:xor\"}}",
                "{\"outputs\":{\"gtceu:item\":[{\"content\":{\"ingredient\":{\"tag\":\"c:dusts\"},\"count\":1}}]}}",
                "{\"inputs\":{\"gtceu:item\":[{\"content\":{\"ingredient\":{\"type\":\"x\",\"count_provider\":{}},\"count\":1}}]}}",
                "{\"inputs\":{\"gtceu:cwu\":[{\"content\":1}]}}",
                "{\"tickInputs\":{\"gtceu:fluid\":[{\"content\":{}}]}}",
                "{\"new_field\":1}"})
            assertFalse(gregTech(json).gaps().isEmpty(), json);
        assertTrue(gregTech("{\"outputChanceLogics\":{\"gtceu:item\":\"gtceu:or\"}}").gaps().isEmpty());
    }

    // The next three are recipes of The Wrecked Coast 1.0.2 (Keel & Crucible 8.0.0-kc.4, a GTCEu Modern fork), as its codec writes them.

    @Test
    void bioChaffHasFourSeparateOutputsOfOneItem() {
        RawRecipe r = gregTech("""
                {"category":"gtceu:macerator","duration":200,"type":"gtceu:macerator",
                 "inputs":{"gtceu:item":[{"content":{"ingredient":{"item":"gtceu:plant_ball"},"count":2}}]},
                 "outputs":{"gtceu:item":[{"content":{"ingredient":{"item":"gtceu:bio_chaff"},"count":1}},
                   {"content":{"ingredient":{"item":"gtceu:bio_chaff"},"count":1}},
                   {"content":{"ingredient":{"item":"gtceu:bio_chaff"},"count":1},"chance":5000},
                   {"content":{"ingredient":{"item":"gtceu:bio_chaff"},"count":1},"chance":2500}]},
                 "tickInputs":{"gtceu:eu":[{"content":4}]}}""");
        assertEquals(List.of(), r.gaps());
        assertEquals(2, r.inputs().get(0).amount());
        assertEquals(List.of(1.0, 1.0, 0.5, 0.25), r.outputs().stream().map(RawRecipe.Output::chance).toList());
    }

    @Test
    void bookshelfRecyclingHasItsInput() {
        RawRecipe r = gregTech("""
                {"category":"gtceu:macerator","duration":100,"type":"gtceu:macerator",
                 "inputs":{"gtceu:item":[{"content":{"ingredient":{"item":"minecraft:chiseled_bookshelf"},"count":1}}]},
                 "outputs":{"gtceu:item":[{"content":{"ingredient":{"item":"gtceu:wood_dust"},"count":6}}]},
                 "tickInputs":{"gtceu:eu":[{"content":2}]}}""");
        assertEquals(List.of(), r.gaps());
        assertEquals("minecraft:chiseled_bookshelf", ((RawRecipe.ItemInput) r.inputs().get(0)).ingredient().getAsJsonObject().get("item").getAsString());
        assertEquals(6, r.outputs().get(0).amount());
    }

    @Test
    void batteryAlloyIsReadInFull() {
        RawRecipe r = gregTech("""
                {"category":"gtceu:alloy_blast_smelter","duration":187,"type":"gtceu:alloy_blast_smelter",
                 "inputs":{"gtceu:item":[{"content":{"ingredient":{"tag":"c:dusts/lead"},"count":4}},
                   {"content":{"ingredient":{"tag":"c:dusts/antimony"},"count":1}},
                   {"content":{"ingredient":{"configuration":5,"type":"gtceu:circuit"},"count":1},"chance":0}]},
                 "outputs":{"gtceu:fluid":[{"content":{"ingredient":{"fluid":"gtceu:battery_alloy"},"amount":720}}]},
                 "tickInputs":{"gtceu:eu":[{"content":16}]},"data":{"ebf_temp":660}}""");
        assertEquals(List.of(), r.gaps());
        assertEquals(List.of(1.0, 1.0, 0.0), r.inputs().stream().map(RawRecipe.Input::chance).toList());
        assertEquals(720, r.outputs().get(0).amount());
    }

    @Test
    void readersAreChosenBySerializerOrClass() {
        assertTrue(new GregTechReader().reads(new RecipeReader.RecipeKind("addon:machine", "com.gregtechceu.gtceu.api.recipe.GTRecipe")));
        assertFalse(new GregTechReader().reads(new RecipeReader.RecipeKind("gtceu:macerator", "other.Recipe")));
        assertTrue(new CreateReader().reads(new RecipeReader.RecipeKind("create:mixing", "any")));
    }
}
