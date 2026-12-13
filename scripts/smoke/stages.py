"""Stages of the game, played with the tools only: nothing is given, and no command is run."""


def carried(h, item):
    inventory = h.call("player_inventory")
    return sum(s["count"] for s in inventory["hotbar"] + inventory["main"] if s.get("id") == item)


def place_beside(h, item):
    """Places a block in one of the places around the player, and returns where."""
    feet = h.call("player_status")["block_position"]
    problems = []
    # Beside the feet, or on top of what is there: up in a tree there is often nothing to place it against at the feet.
    # Or a block lower, against what the player stands on: on a ledge there is nothing else.
    for dx, dz, dy in [(dx, dz, dy) for dy in (0, 1, -1) for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1))]:
        pos = {"x": feet["x"] + dx, "y": feet["y"] + dy, "z": feet["z"] + dz}
        try:
            if h.call("place_block", item=item, **pos)["confirmed"]:
                return pos
        except Exception as e:  # something is there, or there is nothing to place it against
            problems.append(str(e))
    # Shut in, as after digging down: make room on one side, and place it there.
    room = {"x": feet["x"] + 1, "y": feet["y"], "z": feet["z"]}
    try:
        h.call("mine", collect=False, **room)
        if h.call("place_block", item=item, **room)["confirmed"]:
            return room
    except Exception as e:
        problems.append(str(e))
    raise AssertionError(f"no place for {item} beside the player: {problems}")


def take_back(h, item, pos):
    """Breaks a placed block and picks it up; if it fell somewhere, goes after it."""
    had = carried(h, item)
    h.call("mine", **pos)
    if carried(h, item) == had:
        h.call("collect_drops", radius=8, item=item, dig=True)


def craft_at_table(h, recipe):
    """Places a crafting table, crafts in it, and takes the table along again."""
    table = place_beside(h, "minecraft:crafting_table")
    h.open_block(**table)
    made = h.call("craft", recipe=recipe)
    h.close()
    take_back(h, "minecraft:crafting_table", table)
    return made


def first_tools(h):
    """From empty hands to a stone pickaxe: a tree, planks, a crafting table, a wooden pickaxe, stone."""
    log = h.call("find_blocks", block="#minecraft:logs", radius_chunks=3, limit=1)["results"][0]
    wood = log["id"]
    # With dig, through the leaves to logs that are out of reach from where the player can walk.
    tree = h.call("mine", x=log["x"], y=log["y"], z=log["z"], vein=True, max_blocks=8, dig=True, timeout_seconds=300)
    logs = carried(h, wood)
    h.check("mine fells part of a tree and picks up the logs", tree["mined"] >= 3 and logs >= 3, tree)

    # Three logs are enough for a table, the sticks and a wooden pickaxe.
    planks = wood.replace("_log", "_planks").replace("_stem", "_planks")
    h.call("craft", recipe=planks, crafts=min(logs, 5))
    h.call("craft", recipe="minecraft:crafting_table")
    h.call("craft", recipe="minecraft:stick", crafts=2)
    h.check("craft makes planks, a crafting table and sticks in the inventory",
            carried(h, planks) >= 3 and carried(h, "minecraft:crafting_table") == 1 and carried(h, "minecraft:stick") >= 8, h.call("player_inventory"))

    pick = craft_at_table(h, "minecraft:wooden_pickaxe")
    h.check("a wooden pickaxe is crafted at a placed table, and the table is taken along",
            pick["confirmed"] and carried(h, "minecraft:wooden_pickaxe") == 1 and carried(h, "minecraft:crafting_table") == 1, pick)

    stone = h.call("find_blocks", block="minecraft:stone", radius_chunks=3, limit=1)["results"][0]
    down = h.call("go_to", x=stone["x"], y=stone["y"] + 1, z=stone["z"], range=3, dig=True, timeout_seconds=240)
    h.check("go_to gets within reach of stone, digging where it has to", down["confirmed"], (stone, down))
    stone = h.call("find_blocks", block="minecraft:stone", radius_chunks=1, limit=1)["results"][0]  # the way there may have gone through it
    rock = h.call("mine", x=stone["x"], y=stone["y"], z=stone["z"], vein=True, max_blocks=3, dig=True, timeout_seconds=240)
    h.check("mine breaks stone with the wooden pickaxe and picks up the cobblestone",
            rock["mined"] == 3 and rock.get("tool") == "minecraft:wooden_pickaxe" and carried(h, "minecraft:cobblestone") >= 3, rock)

    better = craft_at_table(h, "minecraft:stone_pickaxe")
    h.check("a stone pickaxe is crafted", better["confirmed"] and carried(h, "minecraft:stone_pickaxe") == 1, better)


def use_placed(h, item, act):
    """Places a furnace or the like beside the player, opens it, does something there, and takes it along again."""
    pos = place_beside(h, item)
    h.open_block(**pos)
    try:
        return act()
    finally:
        h.close()
        take_back(h, item, pos)


def iron_tools(h):
    """From a stone pickaxe to an iron one: more stone, a furnace, iron ore, smelting."""
    stone = h.call("find_blocks", block="minecraft:stone", radius_chunks=3, limit=1)["results"][0]
    h.call("mine", x=stone["x"], y=stone["y"], z=stone["z"], vein=True, max_blocks=10, dig=True, timeout_seconds=300)
    h.check("mine gets the cobblestone for a furnace", carried(h, "minecraft:cobblestone") >= 8, h.call("player_inventory"))
    furnace = craft_at_table(h, "minecraft:furnace")
    h.check("a furnace is crafted", furnace["confirmed"] and carried(h, "minecraft:furnace") == 1, furnace)

    ore = h.call("find_blocks", block="#minecraft:iron_ores", radius_chunks=6, limit=1)["results"][0]
    there = h.call("travel", x=ore["x"], y=ore["y"], z=ore["z"], range=3, dig=True, timeout_seconds=400)
    h.check("travel gets to iron ore, digging where it has to", there["confirmed"], (ore, there))
    iron = h.call("mine", x=ore["x"], y=ore["y"], z=ore["z"], vein=True, max_blocks=6, dig=True, timeout_seconds=300)
    h.check("mine breaks the iron ore with the stone pickaxe and picks up the raw iron",
            iron["mined"] >= 1 and iron.get("tool") == "minecraft:stone_pickaxe" and carried(h, "minecraft:raw_iron") >= 1, iron)
    if carried(h, "minecraft:raw_iron") < 3:  # a small vein: the next one
        more = h.call("find_blocks", block="#minecraft:iron_ores", radius_chunks=6, limit=1)["results"][0]
        h.call("travel", x=more["x"], y=more["y"], z=more["z"], range=3, dig=True, timeout_seconds=400)
        h.call("mine", x=more["x"], y=more["y"], z=more["z"], vein=True, max_blocks=6, dig=True, timeout_seconds=300)
    h.check("there is raw iron for a pickaxe", carried(h, "minecraft:raw_iron") >= 3, h.call("player_inventory"))

    smelted = use_placed(h, "minecraft:furnace", lambda: h.call("smelt", item="minecraft:raw_iron", count=3, timeout_seconds=120))
    h.check("smelt makes iron ingots in a placed furnace, with fuel that is carried",
            smelted["confirmed"] and carried(h, "minecraft:iron_ingot") >= 3, smelted)
    pick = craft_at_table(h, "minecraft:iron_pickaxe")
    h.check("an iron pickaxe is crafted", pick["confirmed"] and carried(h, "minecraft:iron_pickaxe") == 1, pick)


STAGES = {
    "first_tools": first_tools,
    "iron_tools": iron_tools,
}
