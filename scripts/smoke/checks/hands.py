"""Tasks done with the player's hands: using an item until it is done, and placing blocks."""


def run(h):
    using_items(h)
    placing_blocks(h)
    eating(h)
    equipping(h)
    sleeping(h)
    mining(h)
    mining_in_rock(h)
    fighting(h)


def using_items(h):
    h.area()
    h.refuses("use_item", "hand is empty")

    h.do("give @s minecraft:golden_apple 2")  # can be eaten when not hungry
    h.has(**{"minecraft:golden_apple": 2})
    eaten = h.call("use_item")
    h.check("use_item eats a golden apple until it is used up",
            (eaten["ended"], eaten["count_before"], eaten["count_after"], eaten["confirmed"]) == ("used_up", 2, 1, True)
            and 30 <= eaten["held_ticks"] <= 40, eaten)

    h.do("clear @s", "give @s minecraft:bread")
    h.has(**{"minecraft:bread": 1})
    refused = h.call("use_item")
    h.check("use_item says that bread was not eaten when the player is not hungry",
            (refused["ended"], refused["count_after"], refused["confirmed"]) == ("at_once", 1, False) and "note" in refused, refused)

    h.do("clear @s", "give @s minecraft:snowball 4")
    h.has(**{"minecraft:snowball": 4})
    thrown = h.call("use_item")
    h.check("use_item throws a snowball at once", (thrown["ended"], thrown["count_after"], thrown["confirmed"]) == ("at_once", 3, True), thrown)

    h.do("clear @s", "give @s minecraft:bow", "give @s minecraft:arrow 3")
    h.has(**{"minecraft:arrow": 3})
    shot = h.call("use_item")
    h.check("use_item draws a bow and lets go", (shot["ended"], shot["held_ticks"], shot["confirmed"]) == ("let_go", 25, True), shot)
    h.until("the arrow was shot", lambda: h.call("wait_until", condition="item", item="minecraft:arrow", count=3, timeout_seconds=1)["met"] is False)

    h.do("clear @s", "item replace entity @s weapon.offhand with minecraft:shield")
    h.until("the shield is held", lambda: h.call("player_status")  # any call: the next one needs the item
            and h.call("use_item", hand="off", ticks=10)["ended"] == "let_go")
    raised = h.call("use_item", hand="off", ticks=10)
    h.check("use_item raises a shield in the off hand for some ticks, which changes nothing",
            (raised["ended"], raised["held_ticks"], raised["hand"], raised["confirmed"]) == ("let_go", 10, "off", False), raised)
    h.do("clear @s")


def placing_blocks(h):
    x, y, z = h.area()
    h.do("give @s minecraft:cobblestone 8", "give @s minecraft:water_bucket", f"setblock {x + 2} {y} {z + 2} minecraft:chest")
    h.has(**{"minecraft:cobblestone": 8, "minecraft:water_bucket": 1})

    placed = h.call("place_block", x=x + 2, y=y, z=z, item="minecraft:cobblestone")
    h.check("place_block places a block on the ground and checks it",
            placed["confirmed"] and placed["used"] == 1 and placed["against"] == {"x": x + 2, "y": y - 1, "z": z} and placed["face"] == "up"
            and h.call("block_at", x=x + 2, y=y, z=z)["id"] == "minecraft:cobblestone", placed)
    h.refuses("place_block", "already", x=x + 2, y=y, z=z, item="minecraft:cobblestone")
    h.refuses("place_block", "no block next to", x=x + 2, y=y + 3, z=z - 2, item="minecraft:cobblestone")
    h.refuses("place_block", "out of reach", x=x + 12, y=y, z=z, item="minecraft:cobblestone")
    h.refuses("place_block", "carries no", x=x - 2, y=y, z=z, item="minecraft:diamond_block")

    on_chest = h.call("place_block", x=x + 2, y=y + 1, z=z + 2, item="minecraft:cobblestone")
    h.check("place_block sneaks to place a block on a chest, and does not open it",
            on_chest["confirmed"] and on_chest["against"] == {"x": x + 2, "y": y, "z": z + 2} and not h.call("open_container")["open"], on_chest)

    in_the_way = h.call("place_block", x=x, y=y, z=z, item="minecraft:cobblestone")
    h.check("place_block says that the block is not there when the player stands in the way",
            not in_the_way["confirmed"] and in_the_way["used"] == 0 and "in the way" in in_the_way.get("note", ""), in_the_way)

    water = h.call("place_block", x=x - 2, y=y, z=z, item="minecraft:water_bucket")
    h.check("place_block empties a bucket of water", water["confirmed"] and water["block_after"] == "minecraft:water", water)
    h.do(f"fill {x - 6} {y} {z - 4} {x + 3} {y + 1} {z + 4} minecraft:air", "clear @s")


def held(h):
    return h.call("player_status")["main_hand"].get("id")


def eating(h):
    h.area()
    h.do("give @s minecraft:bread 2")
    h.has(**{"minecraft:bread": 2})
    h.refuses("eat", "not hungry")
    h.refuses("eat", "is not food", item="minecraft:stone")
    h.refuses("eat", "carries no", item="minecraft:cooked_beef")
    try:  # in peaceful the player is never hungry for long
        # A pickaxe in the hand, and the best food in the inventory: rotten flesh would fill more than bread.
        h.do("clear @s", "difficulty easy", "item replace entity @s hotbar.0 with minecraft:diamond_pickaxe",
             "item replace entity @s inventory.5 with minecraft:cooked_beef 2", "give @s minecraft:rotten_flesh 4", "give @s minecraft:bread 2",
             "effect give @s minecraft:hunger 30 255")
        h.call("select_slot", slot=0)
        h.until("the player is hungry", lambda: h.call("player_status")["food"] <= 11)
        h.do("effect clear @s")
        before = h.call("player_status")["food"]
        ate = h.call("eat")
        foods = {e["item"]: e["count"] for e in ate["eaten"]}
        h.check("eat eats the best food from the inventory until the player is full, and not rotten flesh",
                ate["confirmed"] and ate["food_before"] == before and ate["food_after"] >= 19 and foods.get("minecraft:cooked_beef") == 1
                and "minecraft:rotten_flesh" not in foods and "stopped" not in ate, ate)
        h.check("eat puts back what was in the hand", held(h) == "minecraft:diamond_pickaxe", h.call("player_status")["main_hand"])
    finally:
        h.do("difficulty peaceful", "effect clear @s")
    h.do("clear @s", "give @s minecraft:golden_apple")
    h.has(**{"minecraft:golden_apple": 1})
    named = h.call("eat", item="minecraft:golden_apple")
    h.check("eat eats a named food once, even if the player is not hungry",
            named["confirmed"] and named["eaten"] == [{"item": "minecraft:golden_apple", "count": 1}], named)
    h.do("clear @s", "effect clear @s")


def equipping(h):
    h.area()
    h.refuses("equip", "carries no armour")
    h.do("item replace entity @s armor.head with minecraft:leather_helmet", "give @s minecraft:iron_helmet", "give @s minecraft:iron_boots",
         "give @s minecraft:golden_boots", "item replace entity @s inventory.3 with minecraft:diamond_chestplate", "give @s minecraft:shield",
         "give @s minecraft:iron_sword")
    h.has(**{"minecraft:shield": 1, "minecraft:iron_sword": 1, "minecraft:diamond_chestplate": 1})
    worn = h.call("equip")
    slots = {e["slot"]: e["item"] for e in worn["items"] if e["equipped"]}
    h.check("equip puts on the best armour for each slot", worn["confirmed"] and slots == {
        "head": "minecraft:iron_helmet", "chest": "minecraft:diamond_chestplate", "feet": "minecraft:iron_boots"} and worn["armor_points"] == 12, worn)
    h.has(**{"minecraft:leather_helmet": 1})  # what was worn is carried now
    h.refuses("equip", "carries no armour")
    shield = h.call("equip", item="minecraft:shield")
    h.check("equip puts a shield in the off hand", shield["confirmed"] and h.call("player_status")["off_hand"].get("id") == "minecraft:shield", shield)
    sword = h.call("equip", item="minecraft:iron_sword")
    h.check("equip takes a sword in the main hand", sword["confirmed"] and held(h) == "minecraft:iron_sword", sword)
    h.refuses("equip", "cannot be worn there", item="minecraft:golden_boots", slot="head")
    h.refuses("equip", "already", item="minecraft:iron_helmet")
    h.do("clear @s")


def sleeping(h):
    x, y, z = h.area()
    h.refuses("sleep", "no bed within reach")
    h.do(f"setblock {x + 1} {y} {z + 1} minecraft:red_bed[facing=south,part=foot]", f"setblock {x + 1} {y} {z + 2} minecraft:red_bed[facing=south,part=head]")
    h.refuses("sleep", "no bed at", x=x, y=y + 1, z=z)
    try:
        h.do("time set noon")
        awake = h.call("sleep")
        h.check("sleep says that the player did not lie down by day, and why", not awake["slept"] and not awake["confirmed"]
                and "night" in awake.get("game_said", ""), awake)
        h.do("time set midnight")
        slept = h.call("sleep")
        h.check("sleep sleeps in the nearest bed until morning", slept["slept"] and slept["confirmed"] and slept["is_day"]
                and slept["bed"]["x"] == x + 1, slept)
    finally:
        h.do("time set noon", f"fill {x + 1} {y} {z + 1} {x + 1} {y} {z + 2} minecraft:air")


def mining(h):
    x, y, z = h.area()
    h.do(f"summon minecraft:item {x + 3} {y} {z} {{Item:{{id:\"minecraft:diamond\",count:3}}}}")
    picked = h.call("collect_drops")
    h.check("collect_drops walks to an item and picks it up", picked["confirmed"]
            and picked["picked_up"] == [{"item": "minecraft:diamond", "count": 3}] and picked["left_nearby"] == 0, picked)
    nothing = h.call("collect_drops")
    h.check("collect_drops with nothing lying there picks up nothing", nothing["confirmed"] and nothing["picked_up"] == [], nothing)

    h.do("clear @s", f"fill {x + 2} {y} {z} {x + 2} {y + 2} {z} minecraft:oak_log", f"setblock {x - 2} {y} {z} minecraft:stone",
         f"setblock {x + 7} {y} {z + 2} minecraft:coarse_dirt")
    tree = h.call("mine", x=x + 2, y=y, z=z, vein=True)
    h.check("mine breaks the logs of a tree by hand and picks them up", tree["confirmed"] and (tree["blocks"], tree["mined"]) == (3, 3)
            and tree["picked_up"] == [{"item": "minecraft:oak_log", "count": 3}]
            and h.call("block_at", x=x + 2, y=y + 2, z=z)["id"] == "minecraft:air", tree)

    no_tool = h.call("mine", x=x - 2, y=y, z=z)
    h.check("mine does not break stone without a pickaxe", not no_tool["confirmed"] and no_tool["mined"] == 0
            and "needs the right tool" in no_tool.get("stopped", ""), no_tool)
    h.do("item replace entity @s inventory.4 with minecraft:wooden_pickaxe", "item replace entity @s hotbar.0 with minecraft:wooden_shovel")
    h.has(**{"minecraft:wooden_pickaxe": 1})
    stone = h.call("mine", x=x - 2, y=y, z=z)
    h.check("mine takes the pickaxe from the inventory for stone", stone["confirmed"] and stone["tool"] == "minecraft:wooden_pickaxe"
            and {"item": "minecraft:cobblestone", "count": 1} in stone["picked_up"] and held(h) == "minecraft:wooden_pickaxe", stone)

    far = h.call("mine", x=x + 7, y=y, z=z + 2)
    h.check("mine walks to a block that is out of reach, and takes the shovel for dirt", far["confirmed"] and far["tool"] == "minecraft:wooden_shovel"
            and {"item": "minecraft:coarse_dirt", "count": 1} in far["picked_up"], far)
    h.refuses("mine", "is air", x=x + 2, y=y + 4, z=z)
    h.refuses("mine", "cannot be broken", x=x, y=-64, z=z)
    h.do("clear @s")


def mining_in_rock(h):
    """Coal ore in the middle of a block of stone, nine wide and high: out of reach from anywhere outside it."""
    x, y, z = h.area()
    ore = {"x": x - 8, "y": y + 4, "z": z}
    h.do(f"fill {x - 12} {y} {z - 4} {x - 4} {y + 8} {z + 4} minecraft:stone", f"setblock {ore['x']} {ore['y']} {ore['z']} minecraft:coal_ore",
         "give @s minecraft:wooden_pickaxe")
    h.until("the ore is there", lambda: h.call("block_at", **ore)["id"] == "minecraft:coal_ore")
    h.has(**{"minecraft:wooden_pickaxe": 1})
    outside = h.call("mine", **ore)
    h.check("mine without dig does not get to ore inside rock", not outside["confirmed"] and outside["mined"] == 0
            and outside.get("not_reached_count") == 1 and "dig=true" in outside.get("note", ""), outside)
    inside = h.call("mine", dig=True, timeout_seconds=240, **ore)
    h.check("mine with dig digs to the ore, breaks it and picks up the coal",
            inside["confirmed"] and inside["mined"] == 1 and {"item": "minecraft:coal", "count": 1} in inside["picked_up"]
            and h.call("block_at", **ore)["id"] == "minecraft:air", inside)
    h.do("clear @s", f"fill {x - 12} {y} {z - 4} {x - 4} {y + 8} {z + 4} minecraft:air", "kill @e[type=minecraft:item,distance=..30]")


def fighting(h):
    x, y, z = h.area()
    h.refuses("attack", "No loaded entity", entity_id=99999999)
    # A flat world has animals of its own: none of the kind that is asked for must be near.
    h.do("kill @e[type=minecraft:cow,distance=..128]")
    h.until("no cow is near", lambda: not h.call("nearby_entities", type="minecraft:cow", radius=128)["items"])
    h.do("kill @e[type=minecraft:item,distance=..128]")
    h.refuses("attack", "There is no minecraft:cow", type="minecraft:cow")
    h.refuses("attack", "Unknown entity type", type="minecraft:no_such_mob")
    h.do("item replace entity @s inventory.7 with minecraft:iron_sword", f"summon minecraft:pig {x + 4} {y} {z + 3}")
    h.has(**{"minecraft:iron_sword": 1})
    h.until("the pig is there", lambda: h.call("nearby_entities", type="minecraft:pig", radius=10)["items"])
    pig = h.call("attack", type="minecraft:pig")
    h.check("attack takes the sword from the inventory, kills a pig and picks up what it dropped",
            pig["killed"] and pig["confirmed"] and pig["weapon"] == "minecraft:iron_sword" and 2 <= pig["hits"] <= 4
            and any(e["item"] == "minecraft:porkchop" for e in pig["picked_up"]) and held(h) == "minecraft:iron_sword", pig)

    # Behind a wall: straight at it gets no closer, so a way around is looked for.
    h.do(f"tp @s {x + 0.5} {y} {z + 0.5}", f"fill {x + 3} {y} {z - 3} {x + 3} {y + 2} {z + 3} minecraft:stone",
         f"summon minecraft:cow {x + 6} {y} {z} {{NoAI:1b}}")
    h.until("the cow is there", lambda: h.call("nearby_entities", type="minecraft:cow", radius=12)["items"]
            and h.call("block_at", x=x + 3, y=y + 2, z=z + 3)["id"] == "minecraft:stone")
    cow = h.call("attack", type="minecraft:cow", collect=False, timeout_seconds=60)
    h.check("attack finds a way around a wall to its target", cow["killed"] and cow["confirmed"], cow)
    h.do(f"fill {x + 3} {y} {z - 3} {x + 3} {y + 2} {z + 3} minecraft:air", "kill @e[type=minecraft:item,distance=..20]")

    h.refuses("attack", "No player named", player="Nobody")
    h.refuses("attack", "Give player (a name) or entity_id", type="minecraft:player")
    h.refuses("attack", "Give only one of", type="minecraft:pig", player="Nobody")
    h.refuses("shoot", "No player named", player="Nobody")
    try:  # hostile mobs only exist above peaceful
        h.do("difficulty easy", "item replace entity @s armor.chest with minecraft:iron_chestplate",
             "item replace entity @s weapon.offhand with minecraft:shield", f"summon minecraft:husk {x - 5} {y} {z + 4}")
        h.until("the husk is there", lambda: h.call("nearby_entities", type="minecraft:husk", radius=12)["items"])
        husk = h.call("attack", type="minecraft:husk", min_health=2)
        h.check("attack fights a husk that fights back, and wins", husk["killed"] and husk["hits"] >= 3 and "stopped" not in husk, husk)
        h.do("execute at @s run summon minecraft:pig ~3 ~ ~3")  # the fight may have moved the player
        h.until("another pig is there", lambda: h.call("nearby_entities", type="minecraft:pig", radius=10)["items"])
        h.do("damage @s 14")
        h.refuses("attack", "already at or below min_health", type="minecraft:pig", min_health=10)
    finally:
        h.do("difficulty peaceful", "kill @e[type=!minecraft:player,distance=..40]", "clear @s", "effect clear @s")
    h.ticks(40)  # the player's health comes back in peaceful
