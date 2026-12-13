"""Stages of the game, played with the tools only: nothing is given, and no command is run."""


def carried(h, item):
    inventory = h.call("player_inventory")
    return sum(s["count"] for s in inventory["hotbar"] + inventory["main"] if s.get("id") == item)


def place_beside(h, item):
    """Places a block in one of the four places around the player's feet, and returns where."""
    feet = h.call("player_status")["block_position"]
    problems = []
    for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        pos = {"x": feet["x"] + dx, "y": feet["y"], "z": feet["z"] + dz}
        try:
            if h.call("place_block", item=item, **pos)["confirmed"]:
                return pos
        except Exception as e:  # something is there, or there is nothing to place it against
            problems.append(str(e))
    raise AssertionError(f"no place for {item} beside the player: {problems}")


def craft_at_table(h, recipe):
    """Places a crafting table, crafts in it, and takes the table along again."""
    table = place_beside(h, "minecraft:crafting_table")
    h.open_block(**table)
    made = h.call("craft", recipe=recipe)
    h.close()
    h.call("mine", **table)
    return made


def first_tools(h):
    """From empty hands to a stone pickaxe: a tree, planks, a crafting table, a wooden pickaxe, stone."""
    log = h.call("find_blocks", block="#minecraft:logs", radius_chunks=3, limit=1)["results"][0]
    wood = log["id"]
    tree = h.call("mine", x=log["x"], y=log["y"], z=log["z"], vein=True, max_blocks=6, timeout_seconds=300)
    h.check("mine fells part of a tree and picks up the logs", tree["mined"] >= 4 and carried(h, wood) >= 4, tree)

    planks = wood.replace("_log", "_planks").replace("_stem", "_planks")
    h.call("craft", recipe=planks, crafts=4)
    h.call("craft", recipe="minecraft:crafting_table")
    h.call("craft", recipe="minecraft:stick", crafts=2)
    h.check("craft makes planks, a crafting table and sticks in the inventory",
            carried(h, planks) >= 8 and carried(h, "minecraft:crafting_table") == 1 and carried(h, "minecraft:stick") >= 8, h.call("player_inventory"))

    pick = craft_at_table(h, "minecraft:wooden_pickaxe")
    h.check("a wooden pickaxe is crafted at a placed table, and the table is taken along",
            pick["confirmed"] and carried(h, "minecraft:wooden_pickaxe") == 1 and carried(h, "minecraft:crafting_table") == 1, pick)

    stone = h.call("find_blocks", block="minecraft:stone", radius_chunks=3, limit=1)["results"][0]
    down = h.call("go_to", x=stone["x"], y=stone["y"] + 1, z=stone["z"], range=3, dig=True, timeout_seconds=240)
    h.check("go_to gets within reach of stone, digging where it has to", down["confirmed"], (stone, down))
    rock = h.call("mine", x=stone["x"], y=stone["y"], z=stone["z"], vein=True, max_blocks=3, dig=True, timeout_seconds=240)
    h.check("mine breaks stone with the wooden pickaxe and picks up the cobblestone",
            rock["mined"] == 3 and rock.get("tool") == "minecraft:wooden_pickaxe" and carried(h, "minecraft:cobblestone") >= 3, rock)

    better = craft_at_table(h, "minecraft:stone_pickaxe")
    h.check("a stone pickaxe is crafted", better["confirmed"] and carried(h, "minecraft:stone_pickaxe") == 1, better)


STAGES = {
    "first_tools": first_tools,
}
