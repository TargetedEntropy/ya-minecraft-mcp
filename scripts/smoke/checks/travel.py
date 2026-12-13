"""Getting around: what go_to can cross, digging and placing on the way, tunnels, and travel through a portal."""

from harness import GROUND

SKY = 100


def run(h):
    obstacles(h)
    digging_and_placing(h)
    tunnelling(h)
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
    h.do("clear @s", f"fill {x + 1} {y} {z - 1} {x + 12} {y + 5} {z + 2} minecraft:air", "kill @e[type=minecraft:item,distance=..30]")


def far_and_portals(h):
    x, y, z = h.area()
    far = h.call("travel", x=x, y=y, z=z + 40, range=1)
    h.check("travel walks to a place 40 blocks away", far["confirmed"] and far["parts"] >= 1 and abs(far["position"]["z"] - (z + 40.5)) <= 1.6, far)
    stand(h, x, y, z)
    near = h.call("travel", x=x, y=y + 30, z=z + 12)
    h.check("travel goes as near as there is a way, and says how far is left",
            not near["confirmed"] and 28 <= near["left"] <= 32 and "no way on" in near.get("stopped", "") and near["position"]["z"] > z + 10, near)

    stand(h, x, y, z)
    h.do(f"fill {x + 1} {y} {z + 4} {x + 4} {y + 4} {z + 4} minecraft:obsidian", f"fill {x + 2} {y + 1} {z + 4} {x + 3} {y + 3} {z + 4} minecraft:air",
         f"setblock {x + 2} {y + 1} {z + 4} minecraft:fire")
    h.until("the portal is lit", lambda: h.call("block_at", x=x + 2, y=y + 1, z=z + 4)["id"] == "minecraft:nether_portal")
    h.refuses("travel", "no Nether or End portal block", x=x, y=y, z=z + 2, into_portal=True)
    through = h.call("travel", x=x + 2, y=y + 1, z=z + 4, into_portal=True, timeout_seconds=90)
    h.check("travel walks into a Nether portal and waits for the other side",
            through["confirmed"] and through["changed_dimension"] and through["dimension"] == "minecraft:the_nether"
            and h.call("world_info")["dimension"] == "minecraft:the_nether", through)
    h.do(f"execute in minecraft:overworld run fill {x + 1} {y} {z + 4} {x + 4} {y + 4} {z + 4} minecraft:air")
