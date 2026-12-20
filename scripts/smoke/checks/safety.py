"""Tasks that keep a player going: dropping what fills the inventory, healing, and shutting themselves in."""


def run(h):
    dropping(h)
    healing(h)
    sheltering(h)


def dropping(h):
    h.area()
    h.do("give @s minecraft:dirt 100", "give @s minecraft:oak_sapling 2", "give @s minecraft:birch_sapling 1")
    h.has(**{"minecraft:dirt": 100, "minecraft:oak_sapling": 2, "minecraft:birch_sapling": 1})
    h.refuses("drop_items", "carries no", item="minecraft:diamond")
    h.refuses("drop_items", "no more than", item="minecraft:dirt", keep=200)
    h.call("look_at", yaw=0, pitch=-30)
    dropped = h.call("drop_items", item="minecraft:dirt", keep=10)
    h.check("drop_items throws away all but those kept, whole stacks and then single items",
            dropped["confirmed"] and dropped["dropped"] == 90 and dropped["still_carried"] == 10, dropped)
    saplings = h.call("drop_items", item="#minecraft:saplings")
    h.check("drop_items takes a tag", saplings["confirmed"] and saplings["dropped"] == 3 and saplings["still_carried"] == 0, saplings)
    capped = h.call("drop_items", item="minecraft:dirt", count=4)
    h.check("drop_items drops no more than count", capped["confirmed"] and capped["dropped"] == 4 and capped["still_carried"] == 6, capped)
    h.do("kill @e[type=item]", "clear @s")


def healing(h):
    h.area()
    h.refuses("heal", "already", until_health=10)
    h.spawning(False)  # a flat world fills with slimes as soon as it is not peaceful
    try:
        h.do("difficulty easy", "effect give @s minecraft:instant_damage 1 1")
        h.until("the player is hurt", lambda: h.call("player_status")["health"] <= 10)
        healed = h.call("heal", until_health=14, monsters_stop=False, timeout_seconds=60)
        h.check("heal waits until health is back at a level", healed["confirmed"] and healed["health"] >= 14 and "stopped" not in healed, healed)

        # Food too low for health to come back, and none carried; then bread, which heal eats.
        h.do("effect give @s minecraft:hunger 30 255")
        h.until("the player is hungry", lambda: h.call("player_status")["food"] <= 14, timeout=40)
        h.do("effect clear @s", "effect give @s minecraft:instant_damage 1 0")
        h.until("the player is hurt", lambda: h.call("player_status")["health"] < 14)
        h.refuses("heal", "no food")
        h.do("give @s minecraft:bread 8")
        h.has(**{"minecraft:bread": 8})
        target = h.call("player_status")["health"] + 2
        fed = h.call("heal", until_health=target, monsters_stop=False, timeout_seconds=90)
        h.check("heal eats when the food is too low for health to come back", fed["confirmed"] and fed["times_eaten"] >= 1 and fed["food"] >= 18, fed)
    finally:
        h.do("difficulty peaceful", "effect clear @s", "clear @s")
        h.spawning(True)


def sheltering(h):
    x, y, z = h.area()
    h.refuses("shelter", "no blocks to wall in with", mode="wall")
    h.do("give @s minecraft:cobblestone 16")
    h.has(**{"minecraft:cobblestone": 16})
    dug = h.call("shelter")
    h.check("shelter digs down three blocks and covers the hole",
            dug["confirmed"] and dug["depth"] == 3 and dug["still_open"] == [] and dug["position"]["y"] == y - 3 and dug["blocks_placed"] >= 1, dug)

    x, y, z = h.area()
    h.do("give @s minecraft:cobblestone 16")
    h.has(**{"minecraft:cobblestone": 16})
    walled = h.call("shelter", mode="wall")
    h.check("shelter with mode=wall walls the player in where they stand",
            walled["confirmed"] and walled["depth"] == 0 and walled["blocks_placed"] == 10 and walled["blocks_used"] == ["minecraft:cobblestone"], walled)
    h.do(f"fill {x - 1} {y} {z - 1} {x + 1} {y + 2} {z + 1} minecraft:air", f"setblock {x} {y + 2} {z - 1} minecraft:air")

    x, y, z = h.area()
    h.do(f"setblock {x} {y - 2} {z} minecraft:air")
    h.refuses("shelter", "a drop or a cave", mode="dig")
    h.do(f"setblock {x} {y - 2} {z} minecraft:dirt", "clear @s")
