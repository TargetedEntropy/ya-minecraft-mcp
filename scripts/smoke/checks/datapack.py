"""A datapack for what the game's own data does not have."""
import json


def prepare(h):
    """Adds the datapack to the singleplayer world."""
    write(h.game.dir / "saves" / h.game.world, h.game.node)
    h.do("reload")
    h.until("the datapack is loaded", lambda: h.call("recipe_get", id="yamcsmoke:real_barrier"))


def write(world, node, only=""):
    """Writes the datapack, or only its files whose path starts with something, to a world's folder. Its formats changed over time."""
    new_functions = node.startswith("26.3-")  # functions are named by type, and referred to by id
    ingredients_by_id = not node.startswith("1.21.1-")

    def ingredient(item=None, tag=None):
        if ingredients_by_id:
            return item or f"#{tag}"
        return {"item": item} if item else {"tag": tag}

    def recipe(ingredients, result="minecraft:diamond"):
        return {"type": "minecraft:crafting_shapeless", "ingredients": ingredients, "result": {"id": result, "count": 1}}

    files = {
        # A table that only makes treasure maps through an item modifier.
        "item_modifier/map.json": {"type": "minecraft:exploration_map", "destination": "#minecraft:on_treasure_maps"} if new_functions
        else {"function": "minecraft:exploration_map"},
        "loot_table/map.json": {"type": "minecraft:chest", "pools": [], "modifier": "yamcsmoke:map"} if new_functions
        else {"type": "minecraft:chest", "pools": [], "functions": [{"function": "minecraft:reference", "name": "yamcsmoke:map"}]},
        # Recipes with an ingredient that no item matches, in and out of a shape, and one that really needs a barrier.
        "tags/item/empty.json": {"values": []},
        "recipe/empty_tag.json": recipe([ingredient(item="minecraft:dirt"), ingredient(tag="yamcsmoke:empty")]),
        "recipe/empty_tag_shaped.json": {
            "type": "minecraft:crafting_shaped", "pattern": ["DE", "D "],
            "key": {"D": ingredient(item="minecraft:dirt"), "E": ingredient(tag="yamcsmoke:empty")},
            "result": {"id": "minecraft:diamond", "count": 1}},
        "recipe/real_barrier.json": recipe([ingredient(item="minecraft:barrier"), ingredient(item="minecraft:dirt")]),
        # The first shares its items with dyeing a red shulker box red, which the game refuses. The second shares them with
        # copying a map three times at once (since 26.1).
        "recipe/red_box.json": recipe([ingredient(item="minecraft:red_shulker_box"), ingredient(item="minecraft:red_dye")], "minecraft:emerald"),
        "recipe/three_maps.json": recipe([ingredient(item="minecraft:filled_map")] + [ingredient(item="minecraft:map")] * 3, "minecraft:emerald"),
        # Damage that the player's health does not show, because absorption is added in the same tick.
        "function/hidden_hit.mcfunction": "damage @s 1\neffect give @s minecraft:absorption 10 4\n",
    }
    pack = world / "datapacks/yamcsmoke"
    for name, content in files.items():
        if not name.startswith(only):
            continue
        file = pack / "data/yamcsmoke" / name
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(content if isinstance(content, str) else json.dumps(content))
    (pack / "pack.mcmeta").write_text(json.dumps({"pack": {
        "description": "smoke test", "pack_format": 48, "supported_formats": {"min_inclusive": 48, "max_inclusive": 999},
        "min_format": 48, "max_format": 999}}))
