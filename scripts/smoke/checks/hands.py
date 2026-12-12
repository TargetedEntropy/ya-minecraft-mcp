"""Tasks done with the player's hands: using an item until it is done, and placing blocks."""


def run(h):
    using_items(h)
    placing_blocks(h)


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
