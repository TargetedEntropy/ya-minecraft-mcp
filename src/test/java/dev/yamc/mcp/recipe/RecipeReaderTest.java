package dev.yamc.mcp.recipe;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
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

    private static RawRecipe transmute(String fields) {
        return read(new TransmuteReader(), "{\"type\":\"minecraft:crafting_transmute\"," + fields + "}");
    }

    private static void assertMakes(RawRecipe r, String item, long amount) {
        assertEquals(List.of(), r.gaps());
        RawRecipe.ItemOutput out = (RawRecipe.ItemOutput) r.outputs().get(0);
        assertEquals(item, out.stack().get("id").getAsString());
        assertFalse(out.stack().has("count"));
        assertEquals(amount, out.amount());
    }

    @Test
    void transmutingTakesOneMaterialInEveryResultFormat() {
        for (String result : List.of("\"minecraft:red_shulker_box\"", "{\"id\":\"minecraft:red_shulker_box\"}",
                "{\"id\":\"minecraft:red_shulker_box\",\"count\":1}")) {
            RawRecipe r = transmute("\"input\":\"#minecraft:shulker_boxes\",\"material\":\"minecraft:red_dye\",\"result\":" + result);
            assertMakes(r, "minecraft:red_shulker_box", 1);
            assertEquals(2, r.inputs().size());
            assertEquals(new Traits(0, null), r.traits());
            assertTrue(r.requirements().isEmpty());
            assertFalse(r.doubts().none()); // the game refuses some items
            assertTrue(r.doubts().itemsKnown());
        }
    }

    @Test
    void copyingAMapShowsTheAmountsOfOneCraft() {
        RawRecipe r = transmute("""
                "input":"minecraft:filled_map","material":"minecraft:map","material_count":{"min":1,"max":8},
                "result":{"id":"minecraft:filled_map"},"add_material_count_to_result":true""");
        assertMakes(r, "minecraft:filled_map", 2);
        assertEquals(2, r.inputs().size());
        assertEquals(new Traits.Repeat(1, 8, true), r.traits().repeat());
    }

    @Test
    void transmutingWithSeveralMaterialsHasAnInputForEach() {
        String rest = ",\"input\":\"a:a\",\"material\":\"a:b\",\"result\":{\"id\":\"a:c\",\"count\":2}";
        RawRecipe added = transmute("\"material_count\":{\"min\":3},\"add_material_count_to_result\":true" + rest);
        assertMakes(added, "a:c", 5);
        assertEquals(4, added.inputs().size());
        assertTrue(added.inputs().stream().allMatch(i -> i.amount() == 1));
        assertEquals(new Traits.Repeat(3, 8, true), added.traits().repeat());
        RawRecipe exact = transmute("\"material_count\":3" + rest);
        assertMakes(exact, "a:c", 2);
        assertEquals(4, exact.inputs().size());
        assertNull(exact.traits().repeat());
    }

    @Test
    void transmutingReportsWhatItCannotKnow() {
        String inputs = "\"input\":\"#minecraft:clonable_maps\",\"material\":\"minecraft:map\"";
        for (String result : List.of("", ",\"result\":{}", ",\"result\":{\"count\":2}")) {
            RawRecipe r = transmute(inputs + result);
            assertEquals(List.of("the result depends on the items used"), r.gaps());
            assertEquals(List.of(), r.outputs());
        }
        assertEquals(List.of("unknown field 'new'"), transmute(inputs + ",\"result\":\"a:b\",\"new\":1").gaps());
        assertEquals(1, transmute(inputs + ",\"result\":\"a:b\",\"material_count\":{\"min\":4,\"max\":2}").gaps().size());
        assertEquals(1, transmute("\"input\":\"a:a\",\"result\":\"a:b\"").gaps().size());
    }

    @Test
    void upgradingGearKeepsTheDataOfTheBase() {
        String rest = "\"base\":\"minecraft:diamond_sword\",\"addition\":\"minecraft:netherite_ingot\",\"result\":{\"id\":\"minecraft:netherite_sword\"}}";
        RawRecipe full = read(new SmithingReader(), "{\"type\":\"minecraft:smithing_transform\",\"template\":\"a:t\"," + rest);
        assertEquals(new Traits(1, null), full.traits());
        assertTrue(full.doubts().none());
        assertEquals(0, read(new SmithingReader(), "{\"type\":\"minecraft:smithing_transform\"," + rest).traits().keepsDataOf());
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
