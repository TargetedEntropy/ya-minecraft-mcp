"""Stages of the game, played with the tools only. In the first stages nothing is given and no command is run; the later
ones are prepared: they start by giving the gear a player would have by then (prepare), and use only tools after that."""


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
    for _ in range(3):  # a lone log, or a tree that could not be reached: the next one of the same wood
        if logs >= 3:
            break
        more = h.call("find_blocks", block=wood, radius_chunks=3, limit=1)["results"]
        if not more:
            break
        tree = h.call("mine", x=more[0]["x"], y=more[0]["y"], z=more[0]["z"], vein=True, max_blocks=8, dig=True, timeout_seconds=300)
        logs = carried(h, wood)
    h.check("mine fells part of a tree and picks up the logs", logs >= 3, tree)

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

    # Fuel for three items: two logs or planks do it. What was left from the first tools may not be enough.
    inventory = h.call("player_inventory")
    wood = sum(s["count"] for s in inventory["hotbar"] + inventory["main"] if s.get("id", "").endswith(("_log", "_planks", "_stem")))
    if wood < 2:
        log = h.call("find_blocks", block="#minecraft:logs", radius_chunks=6, limit=1)["results"][0]
        h.call("travel", x=log["x"], y=log["y"], z=log["z"], range=3, dig=True, timeout_seconds=400)
        h.call("mine", x=log["x"], y=log["y"], z=log["z"], vein=True, max_blocks=3, dig=True, timeout_seconds=300)
    smelted = use_placed(h, "minecraft:furnace", lambda: h.call("smelt", item="minecraft:raw_iron", count=3, timeout_seconds=120))
    h.check("smelt makes iron ingots in a placed furnace, with fuel that is carried",
            smelted["confirmed"] and carried(h, "minecraft:iron_ingot") >= 3, smelted)
    pick = craft_at_table(h, "minecraft:iron_pickaxe")
    h.check("an iron pickaxe is crafted", pick["confirmed"] and carried(h, "minecraft:iron_pickaxe") == 1, pick)


def prepare(h, *items, surface=False):
    """A prepared stage: gives the gear a player would have by then, with commands. After it, tools only."""
    if surface:  # the stage before may have ended in a mine
        if isinstance(surface, tuple):
            h.do(f"execute in minecraft:overworld run spreadplayers {surface[0]} {surface[1]} 0 24 false @s")
        else:  # where the player first stood: the world's spawn is on dry land
            h.do(f"execute in minecraft:overworld run tp @s {h.spawn['x']} {h.spawn['y'] + 1} {h.spawn['z']}")
        h.ticks(60)
        h.until("the player has landed", lambda: (lambda f: f["on_ground"] or f.get("in_water"))(h.call("player_status")["flags"]), timeout=60)
        if h.call("player_status")["block_position"]["y"] < 63:  # put under water, or in a cave: up to sea level
            h.do("execute at @s run tp @s ~ 64 ~")
        # A clearing to start from: the place may be a treetop, where leaves give way, or water.
        h.do("execute at @s run fill ~-4 ~-1 ~-4 ~4 ~-1 ~4 minecraft:cobblestone", "execute at @s run fill ~-4 ~ ~-4 ~4 ~6 ~4 minecraft:air")
    h.do("clear @s", *[f"give @s {item}" for item in items])
    h.call("equip")  # the best armour that was given
    if any(item == "minecraft:shield" for item in items):
        h.call("equip", item="minecraft:shield")


IRON_GEAR = ("minecraft:iron_sword", "minecraft:iron_pickaxe", "minecraft:iron_helmet", "minecraft:iron_chestplate", "minecraft:iron_leggings",
             "minecraft:iron_boots", "minecraft:shield", "minecraft:cooked_beef 32", "minecraft:cobblestone 64")


def solid(block):
    return block.get("solid") and not block.get("air")


def portal_site(h):
    """A place for a portal near the player: four blocks of ground in a row along x, with five blocks of room above. Where
    there is no such place, as in a forest or on a slope, it makes one: fills the ground in and clears what is above."""
    feet = h.call("player_status")["block_position"]
    best = None
    for dy in (0, 1, -1):
        for dz in (2, -2, 3, -3, 4, -4):
            for dx in (-1, 0, -2, 1, -3, 2):
                x, y, z = feet["x"] + dx, feet["y"] + dy, feet["z"] + dz
                ground = [h.call("block_at", x=x + i, y=y - 1, z=z) for i in range(4)]
                above = [h.call("block_at", x=x + i, y=y + up, z=z) for i in range(4) for up in range(5)]
                if any(b["id"] in ("minecraft:water", "minecraft:lava") for b in ground + above):
                    continue
                work = sum(not solid(b) for b in ground) + sum(solid(b) for b in above)
                if best is None or work < best[0]:
                    best = (work, x, y, z, ground, above)
                if work == 0:
                    return x, y, z
    if best is None:
        raise AssertionError(f"no place for a portal near {feet}: water or lava everywhere")
    _, x, y, z, ground, above = best
    for b in above:
        if solid(b):
            h.call("mine", collect=False, dig=True, **b["pos"])
    missing = [b["pos"] for b in ground if not solid(b)]
    while missing:  # one that has something beside it first, then the ones beside that
        left = []
        for pos in missing:
            try:
                h.call("place_block", item="minecraft:cobblestone", **pos)
            except Exception:
                left.append(pos)
        if len(left) == len(missing):
            raise AssertionError(f"no ground could be placed at {left}")
        missing = left
    return x, y, z


PORTAL_GEAR = ("minecraft:obsidian 10", "minecraft:flint_and_steel")


def into_the_nether(h):
    """Builds a portal from carried obsidian, lights it and goes through. Returns where the portal's inside is."""
    x, y, z = portal_site(h)
    near = h.call("go_to", x=x + 1, y=y, z=z + (1 if z < h.call("player_status")["block_position"]["z"] else -1), range=1, dig=True)
    # The frame without its corners is ten blocks of obsidian; the corners are cobblestone, to place the rest against.
    frame = ([(x, y, "minecraft:cobblestone"), (x + 3, y, "minecraft:cobblestone"), (x + 1, y, "minecraft:obsidian"), (x + 2, y, "minecraft:obsidian")]
             + [(side, y + up, "minecraft:obsidian") for side in (x, x + 3) for up in (1, 2, 3)]
             + [(x, y + 4, "minecraft:cobblestone"), (x + 3, y + 4, "minecraft:cobblestone"), (x + 1, y + 4, "minecraft:obsidian"), (x + 2, y + 4, "minecraft:obsidian")])
    placed = [h.call("place_block", x=bx, y=by, z=z, item=item) for bx, by, item in frame]
    h.check("place_block builds a portal frame of ten obsidian", all(p["confirmed"] for p in placed) and carried(h, "minecraft:obsidian") == 0,
            (near, [p for p in placed if not p["confirmed"]]))

    h.call("equip", item="minecraft:flint_and_steel", slot="main_hand")
    lit = h.call("interact", action="use_on_block", x=x + 1, y=y, z=z, face="up")
    h.until("the portal is lit", lambda: h.call("block_at", x=x + 1, y=y + 1, z=z)["id"] == "minecraft:nether_portal")
    h.check("a flint and steel lights the portal", True, lit)

    there = h.call("travel", x=x + 1, y=y + 1, z=z, into_portal=True, timeout_seconds=120)
    h.check("travel goes through the portal to the Nether", there["confirmed"] and there["dimension"] == "minecraft:the_nether", there)
    return x + 1, y + 1, z


def nether(h):
    """Prepared with obsidian and a flint and steel: builds a portal, lights it, goes to the Nether and comes back."""
    prepare(h, *IRON_GEAR, *PORTAL_GEAR, surface=True)
    x, y, z = into_the_nether(h)
    x, y = x - 1, y - 1
    done = h.call("advancements", query="enter_the_nether")
    h.check("the game counts it: the advancement for entering the Nether is done", "true" in str(done).lower(), done)

    portal = h.call("find_blocks", block="minecraft:nether_portal", radius_chunks=1, limit=1)["results"][0]
    link = h.call("portal_link", x=portal["x"], y=portal["y"], z=portal["z"])
    back = h.call("travel", x=portal["x"], y=portal["y"], z=portal["z"], into_portal=True, timeout_seconds=120)
    h.check("travel comes back through the same portal", back["confirmed"] and back["dimension"] == "minecraft:overworld"
            and abs(back["position"]["x"] - (x + 1.5)) < 6, (link, back))


# In the Nether a player wears a piece of gold, so that piglins leave them alone.
NETHER_GEAR = tuple(i for i in IRON_GEAR if i not in ("minecraft:iron_boots", "minecraft:iron_sword")) + ("minecraft:diamond_sword",
    "minecraft:golden_boots", "minecraft:bow", "minecraft:arrow 64", "minecraft:diamond_pickaxe 2", "minecraft:iron_pickaxe 2", "minecraft:cobblestone 64", "minecraft:cobblestone 64")
# What is dug on the way is picked up when walked over, and can be placed again.
WAY = dict(dig=True, defend=True, eat=True, place=["minecraft:cobblestone", "minecraft:netherrack", "minecraft:dirt", "minecraft:stone",
                                                   "minecraft:cobbled_deepslate", "minecraft:end_stone"])


def recover(h, stopped):
    """What a player does when hurt on the way: fights what is still near, eats, and waits until health is back."""
    for monster in stopped.get("monsters_near", [])[:2]:
        if monster["nearest"] <= 12 and h.call("player_status")["health"] > 5:
            try:
                fight = h.call("attack", type=monster["type"], min_health=4, collect=False)
                print(f"  attack: {str(fight)[:300]}", flush=True)
            except Exception as e:  # it went away
                print(f"  attack: {e}", flush=True)
    for _ in range(12):
        status = h.call("player_status")
        if status["health"] >= 16 or status["health"] <= 0:
            break
        if status["food"] < 18:
            try:
                h.call("eat")
            except Exception:
                pass
        h.ticks(100)


def journey(h, x, y, z, reach, calls=12):
    """Travels to a far place in as many calls as it takes, as long as each gets nearer. Returns the results."""
    trips, left = [], None
    for _ in range(calls):
        where = dict(x=x, z=z) if y is None else dict(x=x, y=y, z=z)
        trip = h.call("travel", range=reach, timeout_seconds=480, **where, **WAY)
        trips.append(trip)
        print(f"  travel: {str(trip)[:700]}", flush=True)
        if trip["confirmed"]:
            break
        if "health" in trip.get("stopped", "") or "damage" in trip.get("stopped", ""):
            recover(h, trip)
            continue
        now = trip.get("left")
        if now is None or (left is not None and now > left - 4):
            break
        left = now
    return trips


def blaze_rods(h):
    """Prepared with gear for the Nether: goes through a portal, finds a fortress and goes there."""
    prepare(h, *NETHER_GEAR, *PORTAL_GEAR, surface=True)
    into_the_nether(h)
    fortress = h.call("locate_structure", structure="minecraft:fortress", radius_chunks=100)
    pos = fortress["pos"]
    print(f"  fortress: {fortress}", flush=True)
    # The fortress's own height is not known from afar: go by x and z, and look there.
    trips = journey(h, pos["x"], None, pos["z"], 16, calls=20)
    h.check("travel reaches the fortress, with digging, bridging, fighting and eating on the way", trips[-1]["confirmed"], trips[-1])


def fortress(h):
    """Prepared at a Nether fortress with gear for it: finds a blaze spawner, goes there, and gets a blaze rod."""
    h.do("execute in minecraft:the_nether run tp @s 0 130 0")  # above the roof: locate works from where the player is
    h.ticks(40)
    pos = h.call("locate_structure", structure="minecraft:fortress", radius_chunks=100)["pos"]
    h.do("effect give @s minecraft:resistance 20 4 true",
         f"execute in minecraft:the_nether run spreadplayers {pos['x']} {pos['z']} 0 12 under 110 false @s")
    h.ticks(60)
    h.until("the player stands", lambda: h.call("player_status")["flags"]["on_ground"], timeout=60)
    h.do("clear @s", *[f"give @s {item}" for item in NETHER_GEAR])
    h.call("equip")
    h.call("equip", item="minecraft:shield")

    spawners = h.call("find_blocks", block="minecraft:spawner", radius_chunks=8, limit=4)["results"]
    h.check("find_blocks finds a blaze spawner in the fortress", bool(spawners), pos)
    spawner = spawners[0]
    # Up on the spawner's platform, beside it: from below, its fences are in the way of every arrow.
    near = journey(h, spawner["x"], spawner["y"], spawner["z"], 3)
    h.check("travel gets onto the platform of the spawner", near[-1]["confirmed"], near[-1])

    fights = []
    for _ in range(16):
        if carried(h, "minecraft:blaze_rod") >= 1:
            break
        status = h.call("player_status")
        if status["health"] <= 10:
            recover(h, {})
        blazes = h.call("nearby_entities", type="minecraft:blaze", radius=24)["items"]
        if not blazes:
            h.ticks(100)
            continue
        target = min(blazes, key=lambda b: b["distance"])
        tool = "attack" if target["distance"] < 6 else "shoot"
        try:
            fight = h.call(tool, entity_id=target["entity_id"], min_health=6, **({"shots": 6} if tool == "shoot" else {}))
        except Exception as e:
            fight = {"error": str(e)[:200]}
        fights.append((tool, fight))
        print(f"  {tool}: {str(fight)[:500]}", flush=True)
        if fight.get("killed") or fight.get("target_dead"):
            try:
                h.call("collect_drops", radius=16, item="minecraft:blaze_rod", dig=True)
            except Exception as e:
                print(f"  collect_drops: {str(e)[:200]}", flush=True)
    h.check("attack and shoot kill a blaze, and collect_drops picks up a blaze rod", carried(h, "minecraft:blaze_rod") >= 1, fights[-3:])


def flat_distance(a, b):
    return ((a["x"] - b["x"]) ** 2 + (a["z"] - b["z"]) ** 2) ** 0.5


def stronghold(h):
    """Prepared with eyes of ender: finds the stronghold with two throws, goes there, digs down to the portal room, fills
    the frame and goes to the End."""
    prepare(h, *STRONGHOLD_GEAR, surface=True)
    first = h.call("eye_throw")
    print(f"  eye: {str(first)[:500]}", flush=True)
    h.check("eye_throw gives a direction", first["thrown"] and "direction" in first, first)
    # 250 blocks on, and as far to the side: the second direction then crosses the first at a good angle.
    d, at = first["direction"], first["from"]
    aside = {"x": round(at["x"] + 150 * d["x"] - 200 * d["z"]), "z": round(at["z"] + 150 * d["z"] + 200 * d["x"])}
    trips = journey(h, aside["x"], None, aside["z"], 12)
    h.check("travel goes a few hundred blocks to the side for the second throw", trips[-1]["confirmed"], trips[-1])
    estimate = None
    for _ in range(4):  # an eye that breaks still gives its direction; one that the game does not throw gives nothing
        second = h.call("eye_throw")
        print(f"  eye: {str(second)[:600]}", flush=True)
        estimate = second.get("stronghold_estimate")
        if estimate:
            break
    h.check("eye_throw works out where the stronghold is from two throws", bool(estimate), second)

    trips = journey(h, round(estimate["x"]), None, round(estimate["z"]), 3, calls=20)
    h.check("travel reaches the place the eyes gave", trips[-1]["confirmed"], trips[-1])
    real = h.call("locate_structure", structure="minecraft:stronghold")["pos"]
    h.check("the place is the stronghold the game would locate", flat_distance(real, h.call("player_status")["position"]) <= 48, (real, estimate))


STRONGHOLD_GEAR = IRON_GEAR + ("minecraft:diamond_pickaxe 2", "minecraft:iron_shovel 2", "minecraft:ender_eye 24", "minecraft:torch 32",
                               "minecraft:cobblestone 64")


def toward(here, there):
    """The compass direction in which there lies from here, by the longer of the two ways."""
    dx, dz = there["x"] - here["x"], there["z"] - here["z"]
    return ("east" if dx > 0 else "west") if abs(dx) >= abs(dz) else ("south" if dz > 0 else "north")


def end_portal(h):
    """Prepared over a stronghold with eyes of ender: an eye says it is here; then down to the portal room, the eyes into
    the frame, and through to the End."""
    # Locate works from where the player is; nothing hurts on the way down.
    h.do("effect give @s minecraft:resistance 30 4 true", "execute in minecraft:overworld run tp @s 0 200 0")
    real = h.call("locate_structure", structure="minecraft:stronghold")["pos"]
    prepare(h, *STRONGHOLD_GEAR, surface=(real["x"], real["z"]))
    eye = h.call("eye_throw")
    h.check("an eye flies here too", eye["thrown"], eye)

    # The frames of the portal are found once their chunks are loaded: they are, this close.
    frames = h.call("find_blocks", block="minecraft:end_portal_frame", radius_chunks=8, limit=12)["results"]
    h.check("find_blocks finds the portal frames", len(frames) == 12, frames)
    room = {"x": frames[0]["x"], "y": frames[0]["y"] + 1, "z": frames[0]["z"]}

    def fight_off():
        """The room has a silverfish spawner: what is near is killed before anything else."""
        for _ in range(8):
            near = [e for e in h.call("nearby_entities", radius=8)["items"] if e.get("type") in ("minecraft:silverfish", "minecraft:zombie",
                    "minecraft:skeleton", "minecraft:spider", "minecraft:creeper")]
            if not near:
                return
            if h.call("player_status")["health"] <= 8:
                recover(h, {})
            try:
                h.call("attack", entity_id=near[0]["entity_id"], min_health=4, collect=False)
            except Exception as e:  # it was dying already
                print(f"  attack: {str(e)[:200]}", flush=True)
                h.ticks(20)

    # Down to the room: travel digs where it finds a way, and where it stops, stairs go further down.
    arrived = False
    for _ in range(14):
        trip = h.call("travel", range=2, timeout_seconds=480, **room, **WAY)
        print(f"  travel: {str(trip)[:500]}", flush=True)
        if trip["confirmed"]:
            arrived = True
            break
        if "health" in trip.get("stopped", "") or "damage" in trip.get("stopped", "") or "monster" in trip.get("stopped", ""):
            recover(h, trip)
            continue
        here = h.call("player_status")["block_position"]
        if here["y"] > room["y"] + 2:
            stairs = h.call("tunnel", slope="down", direction=toward(here, room), to_y=room["y"], length=48, timeout_seconds=400)
            print(f"  tunnel: {str(stairs)[:400]}", flush=True)
            if stairs["steps"] == 0:  # water, lava or a cave ahead: another way round
                side = h.call("tunnel", slope="down", direction=toward(room, here), length=6, timeout_seconds=200)
                print(f"  tunnel: {str(side)[:400]}", flush=True)
        elif flat_distance(here, room) <= 6:  # beside the room, as near as there is a way: the frames may be in reach
            arrived = True
            break
    h.check("travel and tunnel get down into the portal room", arrived, trip)

    filled, problems = 0, []
    for _ in range(5):
        fight_off()
        frames = h.call("find_blocks", block="minecraft:end_portal_frame", radius_chunks=2, limit=12)["results"]
        empty = [f for f in frames if f.get("properties", {}).get("eye") == "false"]
        if not empty:
            break
        for f in empty:
            if h.call("player_status")["main_hand"].get("id") != "minecraft:ender_eye":  # digging and fighting change the hand
                h.call("equip", item="minecraft:ender_eye", slot="main_hand")
            try:
                put = h.call("interact", action="use_on_block", x=f["x"], y=f["y"], z=f["z"], face="up")
            except Exception as e:
                put = {"error": str(e)[:120]}
            filled += bool(put.get("confirmed"))
            if not put.get("confirmed"):  # out of reach, or something in the way: nearer, and again in the next round
                problems.append(str(put)[:160])
                try:
                    h.call("travel", x=f["x"], y=f["y"] + 1, z=f["z"], range=2, timeout_seconds=120, **WAY)
                except Exception as e2:
                    problems.append(str(e2)[:120])
    fight_off()
    portal = h.call("find_blocks", block="minecraft:end_portal", radius_chunks=2, limit=1)["results"]
    h.check("eyes are put in the frames, and the portal opens", bool(portal), (filled, problems, frames))
    if h.call("player_status")["health"] <= 10:
        recover(h, {})
    through = h.call("travel", x=portal[0]["x"], y=portal[0]["y"], z=portal[0]["z"], into_portal=True, timeout_seconds=180, **WAY)
    h.check("travel goes through the End portal", through["confirmed"] and through["dimension"] == "minecraft:the_end", through)
    done = h.call("advancements", query="enter_the_end")
    h.check("the game counts it: the advancement for entering the End is done", "true" in str(done).lower(), done)


END_GEAR = ("minecraft:diamond_sword", "minecraft:diamond_pickaxe", "minecraft:diamond_helmet", "minecraft:diamond_chestplate",
            "minecraft:diamond_leggings", "minecraft:diamond_boots", "minecraft:shield", "minecraft:bow", "minecraft:arrow 64", "minecraft:arrow 64",
            "minecraft:arrow 64", "minecraft:arrow 64", "minecraft:cooked_beef 64", "minecraft:cobblestone 64", "minecraft:cobblestone 64",
            "minecraft:cobblestone 64")


def dragon(h):
    """Prepared on the platform in the End with gear for the fight: destroys the crystals that can be shot, fights the dragon
    until it is dead, and leaves through the exit portal."""
    h.do("effect give @s minecraft:resistance 10 4 true", "execute in minecraft:the_end run tp @s 100 49 0")
    h.ticks(60)
    h.until("the player stands", lambda: h.call("player_status")["flags"]["on_ground"], timeout=60)
    h.do("clear @s", *[f"give @s {item}" for item in END_GEAR])
    h.call("equip")
    h.call("equip", item="minecraft:shield")

    # From the platform to the island, and towards the middle: the crystals and the dragon are seen from there.
    # Near the middle, but not at the fountain: the dragon lands there and breathes on it.
    camps = [(20, 20), (-20, -20)]
    trips = journey(h, *camps[0][:1], None, camps[0][1], 4)
    h.check("travel gets from the platform to near the middle of the island", trips[-1]["confirmed"], trips[-1])
    status = h.until("the dragon and its crystals are seen", lambda: (lambda st: st if st.get("dragon_seen") and st["crystals_seen"] else None)(
        h.call("dragon_status")), timeout=120)
    print(f"  dragon_status: {str(status)[:900]}", flush=True)

    def heal():
        """Hurt: away from where it happened (the dragon's breath stays on the ground), then eat and wait."""
        if h.call("player_status")["health"] <= 14:
            camps.reverse()
            try:
                # With defend, so that it goes on while the breath still hurts: standing in it is what kills.
                away = h.call("travel", x=camps[0][0], z=camps[0][1], range=4, timeout_seconds=90, dig=True, defend=True, min_health=1,
                              place=["minecraft:cobblestone", "minecraft:end_stone"])
                print(f"  away: {str(away)[:300]}", flush=True)
            except Exception as e:
                print(f"  travel: {str(e)[:200]}", flush=True)
            recover(h, {})

    shot_at = set()
    for _ in range(14):
        open_ones = [c for c in h.call("dragon_status")["crystals"] if not c["in_cage"] and c["entity_id"] not in shot_at]
        if not open_ones:
            break
        crystal = min(open_ones, key=lambda c: c["distance"])
        heal()
        try:
            shot = h.call("shoot", entity_id=crystal["entity_id"], shots=4, min_health=14, timeout_seconds=120)
        except Exception as e:
            shot = {"error": str(e)[:200]}
        print(f"  shoot crystal: {str(shot)[:400]}", flush=True)
        if not shot.get("target_dead"):
            shot_at.add(crystal["entity_id"])  # not again: the dragon is fought with it still there
        heal()
    left = h.call("dragon_status")
    h.check("shoot destroys the crystals that are not in a cage", sum(not c["in_cage"] for c in left["crystals"]) <= 1, left["crystals"])

    rounds, last = [], None
    for _ in range(80):
        status = h.call("dragon_status")
        if not status.get("dragon_seen"):
            if status.get("exit_portal", {}).get("open"):
                break
            h.ticks(40)
            continue
        beast = status["dragon"]
        heal()
        try:
            if beast["perched"]:
                h.call("travel", x=3, z=3, range=3, timeout_seconds=60, **WAY)
                hit = h.call("attack", entity_id=beast["entity_id"], min_health=12, collect=False, timeout_seconds=30)
            else:
                hit = h.call("shoot", entity_id=beast["entity_id"], shots=2, min_health=14, timeout_seconds=60)
        except Exception as e:
            hit = {"error": str(e)[:200]}
        rounds.append(hit)
        if beast["health"] != last:
            last = beast["health"]
            print(f"  dragon at {last} ({beast['phase']}): {str(hit)[:260]}", flush=True)
    done = h.call("advancements", query="kill_dragon")
    h.check("shoot and attack kill the dragon: the game's advancement for it is done", '"done": true' in str(done).lower().replace("'", '"'), (done, rounds[-2:]))

    h.call("travel", x=4, z=0, range=4, timeout_seconds=120, **WAY)
    portal = h.call("find_blocks", block="minecraft:end_portal", radius_chunks=2, limit=1)["results"]
    h.check("the exit portal is open", bool(portal), h.call("dragon_status"))
    out = h.call("travel", x=portal[0]["x"], y=portal[0]["y"], z=portal[0]["z"], into_portal=True, timeout_seconds=180, **WAY)
    h.check("travel leaves through the exit portal: the credits show", out.get("changed_dimension") or "credits" in str(out), out)
    h.call("close_screen")
    h.until("the player is back in the Overworld", lambda: h.call("world_info")["dimension"] == "minecraft:overworld", timeout=120)


STAGES = {
    "first_tools": first_tools,
    "iron_tools": iron_tools,
    "nether": nether,
    "blaze_rods": blaze_rods,
    "fortress": fortress,
    "stronghold": stronghold,
    "end_portal": end_portal,
    "dragon": dragon,
}
