"""Registries, recipes, loot and packs."""


def run(h):
    registries(h)
    recipes(h)
    unmatched_ingredients(h)
    packs_and_loot(h)


def registries(h):
    h.works("mods_list", "yamcmcp", query="yamc")
    h.works("registry_list")
    h.works("registry_entry", "plains", registry="minecraft:worldgen/biome", id="minecraft:plains")
    h.works("registry_entry", "diamond", registry="minecraft:item", id="minecraft:diamond")
    h.works("tags_of", "planks", registry="minecraft:item", id="minecraft:oak_planks")
    h.works("tag_members", "log", registry="minecraft:item", tag="minecraft:logs")
    h.works("item_tooltip", item="minecraft:diamond_sword")
    h.works("advancements")
    h.works("statistics")
    h.works("structure_info", id="minecraft:village_plains")
    h.works("export_data", "directory", what=["tags"])


def recipes(h):
    h.works("recipe_get", "oak_planks", id="minecraft:oak_planks")
    h.works("recipes_search", "crafting_table", output="minecraft:crafting_table")
    h.works("recipe_get", '"tags": ["#minecraft:planks"]', id="minecraft:chest", include_raw=False)
    h.works("craft_plan", item="minecraft:chest")
    smithing = h.call("recipe_get", id="minecraft:netherite_sword_smithing", include_raw=False)
    h.check("a smithing recipe is read in full", len(smithing["ingredients"]) == 3
            and smithing["result"]["id"] == "minecraft:netherite_sword" and "possibly_incomplete" not in smithing
            and smithing["result_keeps_data_of"] == "ingredient 2", smithing)
    found = h.call("recipes_search", type="minecraft:smithing", input="minecraft:netherite_ingot", query="netherite_sword")
    h.check("smithing recipes are found by input", found["total"] == 1, found)
    plan = h.call("craft_plan", item="minecraft:netherite_sword", recipe_types=["minecraft:smithing"], use_inventory=False)
    h.check("craft_plan uses smithing recipes", plan["missing"].get("minecraft:netherite_ingot") == 1, plan)
    transmuting(h)
    h.works("recipes_search", "possibly_missed", type="minecraft:crafting", output="minecraft:firework_star")
    h.works("craftable_now", "skipped_recipes")
    h.works("recipe_conflicts", "not_checked", page_size=5)
    h.refuses("craft_plan", "can be planned with makes minecraft:bedrock", item="minecraft:bedrock")


def unmatched_ingredients(h):
    real = h.call("recipe_get", id="yamcsmoke:real_barrier")
    h.check("a recipe that needs a barrier is complete", "possibly_incomplete" not in real and len(real["ingredients"]) == 2
            and "minecraft:barrier" in str(real["ingredients"]), real)
    found = h.call("recipes_search", namespace="yamcsmoke", query="empty_tag")["items"]
    # Newer versions may not load such recipes at all. If they do, nothing may be left out without saying so.
    for recipe in found:
        shown = recipe.get("ingredients", list(recipe.get("key", {}).values()))
        h.check(f"{recipe['id']} says that an ingredient matches nothing", "no item matches" in str(recipe.get("possibly_incomplete"))
                and "minecraft:barrier" not in str(shown) and ("key" not in recipe or len(shown) == 2), recipe)
    plan_text = str(h.call("recipes_search", namespace="yamcsmoke", output="minecraft:diamond")["items"])
    h.check("the recipes of the datapack make diamonds", "real_barrier" in plan_text, plan_text)
    if h.game.node.startswith("1.21.1-"):
        h.check("1.21.1 loads recipes whose ingredient matches nothing", len(found) == 2, found)


def packs_and_loot(h):
    asset = h.call("resource_trace", path="minecraft:textures/block/stone.png")
    h.check("resource_trace finds an asset", asset["found"] and asset["files"][-1]["used"], asset)
    data = h.call("resource_trace", path="minecraft:loot_table/blocks/stone.json", kind="data", include_content=True)
    h.check("resource_trace reads a data file", "pools" in data["files"][-1]["content"], data)
    full = h.call("resource_trace", path="data/minecraft/loot_table/blocks/stone.json")
    h.check("resource_trace takes a full path and its kind", full["found"] and full["kind"] == "data"
            and full["path"] == "minecraft:loot_table/blocks/stone.json", full)
    h.refuses("resource_trace", "but kind is assets", path="data/minecraft/loot_table/blocks/stone.json", kind="assets")
    h.works("resource_trace", "No pack has this file", path="minecraft:nope.png")
    h.works("tag_trace", "added_by", tag="minecraft:planks", entry="oak")
    h.works("loot_table", id="minecraft:blocks/oak_log")
    chest = h.call("loot_simulate", id="minecraft:chests/simple_dungeon", rolls=500, seed=1)
    h.check("loot_simulate rolls a chest table", chest["rolls"] == 500 and len(chest["items"]) > 5, chest)
    h.works("loot_simulate", "minecraft:flint", id="minecraft:blocks/gravel", rolls=300)
    h.refuses("loot_simulate", "treasure maps", id="minecraft:chests/shipwreck_map")
    h.refuses("loot_simulate", "yamcsmoke:map makes treasure maps", id="yamcsmoke:map")
    h.refuses("loot_simulate", "give entity_id", id="minecraft:entities/pig")


def transmuting(h):
    """Recipes that keep an item's data. Since 1.21.2 dyeing a shulker box is one, and since 26.1 so is copying a map."""
    version = h.game.node.rsplit("-", 1)[0]
    if version == "1.21.1":
        return
    found = h.call("recipes_search", type="minecraft:crafting", output="minecraft:red_shulker_box", source="server")["items"]
    dyeing = [r for r in found if r["serializer"] == "minecraft:crafting_transmute"]
    h.check("dyeing a shulker box shows its items, and that it has other rules", len(dyeing) == 1
            and len(dyeing[0]["ingredients"]) == 2 and dyeing[0]["result"]["count"] == 1
            and dyeing[0]["result_keeps_data_of"] == "ingredient 1" and "would not change" in str(dyeing[0]["other_rules"])
            and not {"possibly_incomplete", "requirements", "last_ingredient_count"} & dyeing[0].keys(), found)
    h.area()
    h.do("give @s minecraft:red_shulker_box", "give @s minecraft:red_dye")
    h.until("the items arrived", lambda: "red_dye" in str(h.call("player_inventory")))
    now = [r for r in h.call("craftable_now", query="red_shulker_box")["items"] if r["id"] == dyeing[0]["id"]]
    h.check("craftable_now says that dyeing has other rules", now and "would not change" in str(now[0]["other_rules"]), now)

    def conflict(ours, theirs):
        pairs = h.call("recipe_conflicts", namespace="yamcsmoke", page_size=100)["items"]
        return [p for p in pairs if {r["id"] for r in p["recipes"]} == {ours, theirs}]

    found = conflict("yamcsmoke:red_box", dyeing[0]["id"])
    h.check("a conflict with a recipe that has other rules is not certain", len(found) == 1 and not found[0]["certain"], found)
    if not version.startswith("26."):
        return
    copying = h.call("recipe_get", id="minecraft:map_cloning", include_raw=False)
    h.check("copying a map shows the fewest empty maps, and the range", len(copying["ingredients"]) == 2
            and copying["last_ingredient_count"]["max"] == 8, copying)
    if version == "26.3":  # makes the same kind of map as the one that is copied
        h.check("copying a map has no certain result", "result" not in copying
                and "depends on the items" in str(copying["possibly_incomplete"]), copying)
        h.refuses("craft_plan", "do not show what they make", item="minecraft:filled_map", use_inventory=False)
    else:
        h.check("copying a map makes two with one empty map", copying["result"]["count"] == 2
                and "possibly_incomplete" not in copying, copying)
        found = conflict("yamcsmoke:three_maps", "minecraft:map_cloning")
        h.check("recipe_conflicts checks every number of empty maps, and shows a pair once", len(found) == 1
                and not found[0]["certain"] and len(found[0]["example_items"]) == 4, found)
        plan = h.call("craft_plan", item="minecraft:filled_map", count=2, use_inventory=False)
        h.check("craft_plan copies a map with one empty map", plan["steps"][-1]["recipe"] == "minecraft:map_cloning"
                and plan["steps"][-1]["crafts"] == 1 and plan["steps"][-1]["produces"] == 2, plan)
