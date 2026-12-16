"""Getting around: what go_to can cross, digging and placing on the way, tunnels, and travel through a portal."""

from harness import GROUND

SKY = 100


def run(h):
    obstacles(h)
    digging_and_placing(h)
    tunnelling(h)
    sailing(h)
    far_and_portals(h)


def stand(h, x, y, z):
    h.do("effect clear @s")
    h.tp(x, y, z, "the player stands at the start")
    h.ticks(12)  # on the ground, and past the end of a hit's effects


def obstacles(h):
    """A course in the sky: a gap of one block, a ladder up a wall, and a pool two deep."""
    x, _, z = h.area()
    y = SKY
    h.do(f"fill {x} {y - 1} {z - 1} {x + 6} {y - 1} {z + 1} minecraft:stone",
         f"fill {x + 3} {y - 1} {z - 1} {x + 3} {y - 1} {z + 1} minecraft:air",       # the gap
         f"fill {x + 3} {y - 5} {z - 1} {x + 3} {y - 5} {z + 1} minecraft:stone",     # too deep to drop into, not to fall
         f"fill {x + 7} {y - 1} {z - 1} {x + 15} {y + 2} {z + 1} minecraft:stone",    # the wall, and what holds the pool
         f"fill {x + 6} {y} {z} {x + 6} {y + 2} {z} minecraft:ladder[facing=west]",
         f"fill {x + 11} {y + 1} {z} {x + 13} {y + 2} {z} minecraft:water")
    h.until("the course is there", lambda: h.call("block_at", x=x + 13, y=y + 2, z=z)["id"] == "minecraft:water")
    stand(h, x, y, z)
    h.refuses("go_to", "no way there on foot", x=x + 15, y=y + 9, z=z)
    walked = h.call("go_to", x=x + 15, y=y + 3, z=z, timeout_seconds=90)
    h.check("go_to jumps a gap, climbs a ladder, swims a pool and arrives", walked["confirmed"] and "stopped" not in walked, walked)
    h.do(f"tp @s {x} {GROUND} {z}", f"fill {x} {y - 5} {z - 1} {x + 15} {y + 2} {z + 1} minecraft:air")


def digging_and_placing(h):
    """In the sky: a wall to dig through, a chasm to bridge, and a place in the air to build up to."""
    x, _, z = h.area()
    y = SKY
    h.do(f"fill {x} {y - 1} {z - 1} {x + 7} {y - 1} {z + 1} minecraft:stone",
         f"fill {x + 4} {y} {z - 1} {x + 5} {y + 3} {z + 1} minecraft:stone",
         f"fill {x + 11} {y - 1} {z - 1} {x + 12} {y - 1} {z + 1} minecraft:stone",
         "give @s minecraft:iron_pickaxe", "give @s minecraft:dirt 8")
    h.until("the wall is there", lambda: h.call("block_at", x=x + 5, y=y + 3, z=z)["id"] == "minecraft:stone")
    h.has(**{"minecraft:iron_pickaxe": 1, "minecraft:dirt": 8})
    stand(h, x, y, z)
    h.refuses("go_to", "no way there on foot", x=x + 7, y=y, z=z)
    h.refuses("go_to", "is not a block", x=x + 7, y=y, z=z, place=["minecraft:stick"])

    dug = h.call("go_to", x=x + 7, y=y, z=z, dig=True)
    h.check("go_to with dig digs through a wall", dug["confirmed"] and dug["blocks_dug"] == 4 and "blocks_placed" not in dug, dug)
    h.refuses("go_to", "no way there on foot", x=x + 12, y=y, z=z)
    bridged = h.call("go_to", x=x + 12, y=y, z=z, place=["minecraft:diamond_block", "minecraft:dirt"])
    h.check("go_to with place bridges a chasm with the listed block it carries", bridged["confirmed"] and bridged["blocks_placed"] == 3
            and h.call("block_at", x=x + 9, y=y - 1, z=z)["id"] == "minecraft:dirt", bridged)
    up = h.call("go_to", x=x + 12, y=y + 3, z=z, place=["minecraft:dirt"])
    h.check("go_to with place builds a pillar up", up["confirmed"] and up["blocks_placed"] == 3
            and h.call("player_status")["block_position"] == {"x": x + 12, "y": y + 3, "z": z}, up)
    out = h.call("go_to", x=x + 12, y=y + 8, z=z, place=["minecraft:dirt"])
    h.check("go_to stops when the blocks to place run out", not out["confirmed"] and "no blocks left" in out.get("stopped", "")
            and out.get("blocks_placed") == 2, out)
    # Down first: the player stands on the pillar, far above the ground.
    h.do("clear @s", f"tp @s {x} {GROUND} {z}", f"fill {x} {y - 1} {z - 1} {x + 12} {y + 9} {z + 1} minecraft:air")


def tunnelling(h):
    """A block of stone on the ground: a level tunnel into it, water beside the tunnel, and stairs down from its top."""
    x, y, z = h.area()
    h.do(f"fill {x + 1} {y} {z - 1} {x + 12} {y + 5} {z + 1} minecraft:stone")
    h.until("the stone is there", lambda: h.call("block_at", x=x + 12, y=y + 5, z=z)["id"] == "minecraft:stone")
    stand(h, x, y, z)
    h.refuses("tunnel", "to_y needs slope", direction="east", to_y=y - 2)
    bare = h.call("tunnel", direction="east", length=3)
    h.check("tunnel stops when nothing carried gets the stone's drops",
            not bare["confirmed"] and bare["steps"] == 0 and "needs the right tool" in bare.get("stopped", ""), bare)

    h.do("give @s minecraft:iron_pickaxe", "give @s minecraft:torch 4")
    h.has(**{"minecraft:iron_pickaxe": 1, "minecraft:torch": 4})
    level = h.call("tunnel", direction="east", length=6, torch_every=3)
    picked = {e["item"]: e["count"] for e in level["picked_up"]}
    h.check("tunnel digs six steps into the stone, places torches and picks up the cobblestone",
            level["confirmed"] and level["steps"] == 6 and level["blocks_dug"] == 12 and level["torches_placed"] == 2
            and level["end"] == {"x": x + 6, "y": y, "z": z} and picked.get("minecraft:cobblestone", 0) >= 10, level)

    h.do(f"setblock {x + 9} {y + 1} {z + 1} minecraft:water")
    h.until("the water is there", lambda: h.call("block_at", x=x + 9, y=y + 1, z=z + 1)["id"] == "minecraft:water")
    wet = h.call("tunnel", direction="east", length=6, torch_every=0)
    h.check("tunnel stops before it opens onto water beside it",
            not wet["confirmed"] and wet["steps"] == 2 and "water next to the tunnel" in wet.get("stopped", "")
            and h.call("block_at", x=x + 9, y=y + 1, z=z)["id"] == "minecraft:stone", wet)

    h.do(f"setblock {x + 9} {y + 1} {z + 1} minecraft:stone")
    stand(h, x + 1, y + 6, z)
    stairs = h.call("tunnel", direction="east", slope="down", to_y=y + 3, torch_every=0)
    h.check("tunnel digs stairs down to a level",
            stairs["confirmed"] and stairs["steps"] == 3 and stairs["blocks_dug"] == 6 and stairs["end"] == {"x": x + 4, "y": y + 3, "z": z}, stairs)

    # A husk comes up behind the player while they dig: with defend it is fought, and the tunnel goes on from where it was.
    h.refuses("tunnel", "needs defend", direction="east", min_health=4)
    h.do(f"fill {x + 1} {y} {z - 1} {x + 12} {y + 5} {z + 1} minecraft:stone", "kill @e[type=minecraft:item,distance=..30]")
    h.until("the stone is back", lambda: h.call("block_at", x=x + 2, y=y + 1, z=z)["id"] == "minecraft:stone")
    stand(h, x, y, z)
    try:  # monsters only exist above peaceful
        h.spawning(False)
        h.do("difficulty easy", "time set day", "item replace entity @s armor.chest with minecraft:iron_chestplate",
             "give @s minecraft:iron_sword", f"summon minecraft:husk {x - 5} {y} {z}")
        h.until("the husk is there", lambda: h.call("nearby_entities", type="minecraft:husk", radius=12)["items"])
        dug = h.call("tunnel", direction="east", length=4, torch_every=0, defend=True, timeout_seconds=120)
        h.check("tunnel with defend kills the husk behind the player, goes back and digs on",
                dug["confirmed"] and dug["steps"] == 4 and dug.get("killed", {}).get("minecraft:husk") == 1
                and dug["end"] == {"x": x + 4, "y": y, "z": z}, dug)
    finally:
        h.do("difficulty peaceful", "kill @e[type=!minecraft:player,distance=..60]", "effect clear @s")
        h.spawning(True)
    h.do("clear @s", f"fill {x + 1} {y} {z - 1} {x + 12} {y + 5} {z + 2} minecraft:air", "kill @e[type=minecraft:item,distance=..30]")


def looking_after(h, x, y, z):
    """travel with defend and eat: a zombie on the way is fought, and the player eats when hungry."""
    stand(h, x, y, z)
    h.refuses("travel", "needs defend", x=x, y=y, z=z + 20, min_health=4)
    try:  # monsters and hunger only exist above peaceful
        h.spawning(False)
        h.do("difficulty easy", "time set day", "item replace entity @s hotbar.0 with minecraft:iron_sword",
             "item replace entity @s armor.chest with minecraft:iron_chestplate", "give @s minecraft:cooked_beef 4",
             "effect give @s minecraft:hunger 30 255")
        h.call("select_slot", slot=0)
        h.until("the player is hungry", lambda: h.call("player_status")["food"] <= 12)
        h.do("effect clear @s", f"summon minecraft:husk {x} {y} {z + 12}", f"summon minecraft:enderman {x + 3} {y} {z + 6} {{NoAI:1b}}")
        h.until("the husk is there", lambda: h.call("nearby_entities", type="minecraft:husk", radius=20)["items"])
        trip = h.call("travel", x=x, y=y, z=z + 24, range=1, defend=True, eat=True, timeout_seconds=120)
        h.check("travel with defend and eat kills the husk on the way, leaves the enderman alone, eats and arrives",
                trip["confirmed"] and trip.get("killed", {}).get("minecraft:husk") == 1 and trip.get("ate", 0) >= 1
                and h.call("player_status")["food"] > 12
                and len(h.call("nearby_entities", type="minecraft:enderman", radius=30)["items"]) == 1, trip)
        # In lava, as after a knock from a monster: stopping there would be the end.
        stand(h, x, y, z)
        h.do("effect give @s minecraft:fire_resistance 60", f"fill {x - 2} {y - 1} {z - 2} {x + 2} {y - 1} {z + 2} minecraft:lava",
             f"tp @s {x + 0.5} {y - 1} {z + 0.5}")
        h.until("the player is in lava", lambda: h.call("block_at", x=x, y=y - 1, z=z)["id"] == "minecraft:lava")
        swum = h.call("travel", x=x, y=y, z=z + 16, range=1, defend=True, timeout_seconds=90)
        h.check("travel with defend swims out of lava and goes on", swum["confirmed"], swum)
        # On fire, in fire: it walks out of it and waits until the burning is over, instead of stopping there.
        h.do("effect clear @s minecraft:fire_resistance", f"fill {x - 2} {y - 1} {z - 2} {x + 2} {y - 1} {z + 2} minecraft:netherrack")
        stand(h, x, y, z)
        h.do(f"fill {x - 1} {y} {z - 1} {x + 1} {y} {z + 1} minecraft:fire")
        h.until("the player burns", lambda: h.call("player_status")["flags"]["on_fire"])
        burnt = h.call("travel", x=x, y=y, z=z + 16, range=1, defend=True, min_health=2, timeout_seconds=90)
        h.check("travel with defend walks out of fire and goes on", burnt["confirmed"], burnt)
        h.do(f"fill {x - 1} {y} {z - 1} {x + 1} {y} {z + 1} minecraft:air", "effect give @s minecraft:instant_health 1 4")
        # Under water, as after digging down beside a lake: a walk cannot start there.
        h.do(f"fill {x - 2} {y - 1} {z - 2} {x + 2} {y - 1} {z + 2} minecraft:stone")
        stand(h, x, y, z)
        h.do(f"fill {x - 1} {y - 3} {z - 1} {x + 1} {y - 1} {z + 1} minecraft:water", f"tp @s {x + 0.5} {y - 3} {z + 0.5}")
        h.until("the player is under water", lambda: h.call("player_status")["block_position"]["y"] <= y - 2)
        up = h.call("travel", x=x, y=y, z=z - 12, range=1, timeout_seconds=90)
        h.check("travel comes up from under water and goes on", up["confirmed"] and up.get("came_up_from_under_water", 0) >= 1, up)
        # At night monsters come out: with until_night it stops for the caller to sleep.
        h.do("time set midnight")
        h.until("it is night", lambda: h.call("world_info")["time_of_day"] >= 13000)
        dark = h.call("travel", x=x, y=y, z=z + 10, range=1, until_night=True, timeout_seconds=30)
        h.check("travel with until_night stops when it is night", not dark["confirmed"] and "night" in dark.get("stopped", ""), dark)
        h.do("time set day")
        h.until("it is day", lambda: h.call("world_info")["time_of_day"] < 12000)
        h.do(f"fill {x - 1} {y - 3} {z - 1} {x + 1} {y - 1} {z + 1} minecraft:stone")
        h.do(f"fill {x - 2} {y - 1} {z - 2} {x + 2} {y - 1} {z + 2} minecraft:grass_block", "effect clear @s")
        # A cloud that may hurt, as a dragon breathes: travel runs out of one it stands in, and goes around one on the way.
        stand(h, x, y, z)
        h.do(f"summon minecraft:area_effect_cloud {x + 0.5} {y} {z + 0.5} {{Radius:3f,Duration:2400}}")
        h.until("the cloud is there", lambda: h.call("nearby_entities", type="minecraft:area_effect_cloud", radius=6)["items"])
        ran = h.call("travel", x=x - 12, y=y, z=z, range=1, defend=True, timeout_seconds=60)
        h.check("travel with defend runs out of a cloud it stands in and goes on", ran["confirmed"] and ran["parts"] >= 2, ran)
        back = h.call("travel", x=x + 12, y=y, z=z, range=1, defend=True, timeout_seconds=60)
        h.check("travel with defend goes around a cloud on the way", back["confirmed"] and back["parts"] == 1, back)
        inside = h.call("travel", x=x, y=y, z=z, range=1, defend=True, timeout_seconds=60)
        h.check("travel with defend does not go to a place in a cloud", not inside["confirmed"] and "cloud" in inside.get("stopped", ""), inside)
        h.do("kill @e[type=minecraft:area_effect_cloud]")
        stand(h, x, y, z)
        h.do(f"summon minecraft:husk {x} {y} {z + 10}")
        h.until("another husk is there", lambda: h.call("nearby_entities", type="minecraft:husk", radius=20)["items"])
        hurt = h.call("travel", x=x, y=y, z=z + 24, range=1, timeout_seconds=60)
        h.check("travel without defend stops when the player is hurt, and says what is near",
                not hurt["confirmed"] and "damage" in hurt.get("stopped", "")
                and hurt.get("monsters_near"), hurt)  # slimes come up in a flat world, and may be first
    finally:
        h.do("difficulty peaceful", "kill @e[type=!minecraft:player,distance=..60]", "clear @s", "effect clear @s")
        h.spawning(True)
    h.ticks(40)  # the player's health comes back in peaceful


def sailing(h):
    """sail: puts a carried boat on water, gets in, steers to a place, and gets out."""
    x, y, z = h.area()
    h.refuses("sail", "not in a boat", x=x + 30, z=z + 5)
    h.do(f"fill {x + 2} {y - 1} {z - 3} {x + 34} {y - 1} {z + 9} minecraft:water", "give @s minecraft:oak_boat")
    h.has(**{"minecraft:oak_boat": 1})
    h.until("the water is there", lambda: h.call("block_at", x=x + 30, y=y - 1, z=z + 5)["id"] == "minecraft:water")
    try:
        trip = h.call("sail", x=x + 30.5, z=z + 6.5, range=2)
        at = trip["position"]
        h.check("sail puts the boat on the water, gets in and steers to the place",
                trip["confirmed"] and trip.get("placed_boat") and trip["riding"] and trip["boat"].endswith("boat")
                and abs(at["x"] - (x + 30.5)) <= 2.5 and abs(at["z"] - (z + 6.5)) <= 2.5, trip)
        back = h.call("sail", x=x + 6.5, z=z - 0.5, range=2, get_off=True)
        h.check("sail turns the boat around, goes back and gets out", back["confirmed"] and not back["riding"]
                and abs(back["position"]["x"] - (x + 6.5)) <= 4, back)
    finally:
        h.do("kill @e[type=!minecraft:player,distance=..60]", "clear @s", f"tp @s {x} {y} {z}",
             f"fill {x + 2} {y - 1} {z - 3} {x + 34} {y - 1} {z + 9} minecraft:grass_block")


def far_and_portals(h):
    x, y, z = h.area()
    far = h.call("travel", x=x, y=y, z=z + 40, range=1)
    h.check("travel walks to a place 40 blocks away", far["confirmed"] and far["parts"] >= 1 and abs(far["position"]["z"] - (z + 40.5)) <= 1.6, far)
    stand(h, x, y, z)
    flat = h.call("travel", x=x + 3, z=z + 12, range=0)
    h.refuses("travel", "into_portal needs y", x=x, z=z + 2, into_portal=True)
    h.check("travel without y goes by x and z only", flat["confirmed"]
            and h.call("player_status")["block_position"] == {"x": x + 3, "y": y, "z": z + 12}, flat)
    stand(h, x, y, z)
    near = h.call("travel", x=x, y=y + 30, z=z + 12)
    h.check("travel goes as near as there is a way, and says how far is left",
            not near["confirmed"] and 28 <= near["left"] <= 32 and "no way on" in near.get("stopped", "") and near["position"]["z"] > z + 10, near)

    looking_after(h, x, y, z)
    stand(h, x, y, z)
    h.do(f"fill {x + 1} {y} {z + 4} {x + 4} {y + 4} {z + 4} minecraft:obsidian", f"fill {x + 2} {y + 1} {z + 4} {x + 3} {y + 3} {z + 4} minecraft:air",
         f"setblock {x + 2} {y + 1} {z + 4} minecraft:fire")
    h.until("the portal is lit", lambda: h.call("block_at", x=x + 2, y=y + 1, z=z + 4)["id"] == "minecraft:nether_portal")
    h.refuses("travel", "no Nether or End portal block", x=x, y=y, z=z + 2, into_portal=True)
    through = h.call("travel", x=x + 2, y=y + 1, z=z + 4, into_portal=True, timeout_seconds=90)
    h.check("travel walks into a Nether portal and waits for the other side",
            through["confirmed"] and through["changed_dimension"] and through["dimension"] == "minecraft:the_nether"
            and h.call("world_info")["dimension"] == "minecraft:the_nether", through)
    portal = h.call("find_blocks", block="minecraft:nether_portal", radius_chunks=1, limit=1)["results"][0]
    # The game may have made the portal over magma, which the player does not step out onto.
    h.do("fill ~-4 ~-1 ~-3 ~4 ~-1 ~3 minecraft:netherrack replace minecraft:magma_block")
    back = h.call("travel", x=portal["x"], y=portal["y"], z=portal["z"], into_portal=True, timeout_seconds=90)
    h.check("travel steps out of the portal it arrived in, and goes back through it",
            back["confirmed"] and back["dimension"] == "minecraft:overworld", back)
    h.do(f"execute in minecraft:overworld run fill {x + 1} {y} {z + 4} {x + 4} {y + 4} {z + 4} minecraft:air")
