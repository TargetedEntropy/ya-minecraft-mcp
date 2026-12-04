"""Planning enchanting and brewing, and reading a map."""


def run(h):
    x, y, z = h.area()
    enchanting(h)
    brewing(h)
    reading_a_map(h, x, y, z)


def enchanting(h):
    books = ["minecraft:sharpness=5", "minecraft:unbreaking=3", "minecraft:looting=3", "minecraft:mending=1"]
    plan = h.call("enchant_plan", item="minecraft:diamond_sword", books=books)
    steps = plan.get("steps", [])
    h.check("enchant_plan puts four books on a sword below Too Expensive",
            plan["possible"] and len(steps) == 4 and plan["total_levels"] == sum(s["levels"] for s in steps)
            and all(s["levels"] < 40 for s in steps), plan)
    h.refuses("enchant_plan", "cannot go together", item="minecraft:diamond_sword", books=["minecraft:sharpness=5", "minecraft:smite=5"])
    h.refuses("enchant_plan", "cannot go on", item="minecraft:diamond_sword", books=["minecraft:protection=4"])


def brewing(h):
    plan = h.call("brew_plan", potion="minecraft:strong_swiftness")
    h.check("brew_plan brews strong swiftness with nether wart, sugar and glowstone",
            [s["ingredient"] for s in plan["steps"]] == ["minecraft:nether_wart", "minecraft:sugar", "minecraft:glowstone_dust"], plan)
    splash = h.call("brew_plan", potion="minecraft:strong_swiftness", form="splash")
    h.check("brew_plan makes a splash potion with gunpowder",
            len(splash["steps"]) == 4 and "minecraft:gunpowder" in splash["ingredients_per_brew"], splash)
    h.refuses("brew_plan", "Unknown potion", potion="minecraft:no_such_potion")
    h.refuses("brew_plan", "No way was found", potion="minecraft:luck")


def reading_a_map(h, x, y, z):
    h.refuses("map_read", "holds no filled map")
    h.do("item replace entity @s weapon.mainhand with minecraft:map")
    h.until("the empty map", lambda: h.call("player_status")["main_hand"]["id"] == "minecraft:map")
    h.call("interact", action="use_item")
    m = h.until("the map is drawn", lambda: (lambda r: r if r["explored_percent"] > 0 else None)(h.call("map_read")))
    area = m["area"]
    players = [k for k in m["markers"] if k["type"] == "minecraft:player"]
    h.check("map_read gives the area around the player and the player's marker",
            area["min_x"] <= x <= area["max_x"] and area["min_z"] <= z <= area["max_z"]
            and players and abs(players[0]["x"] - x) <= 2 and abs(players[0]["z"] - z) <= 2 and m["where"] == "server", m)
    h.works("map_read", "map_id", image=True)
