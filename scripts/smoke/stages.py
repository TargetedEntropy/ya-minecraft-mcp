"""Stages of the game, played with the tools only. In the first stages nothing is given and no command is run; the later
ones are prepared: they start by giving the gear a player would have by then (prepare), and use only tools after that."""
import math
import time

from basics import carried
from sites import place_near, portal_site, relit, to_shore
from geometry import flat_distance, toward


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
    # Shut in, as after digging down: make room on one side, and place it there. Gravel and sand fall in again: more than once.
    for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        room = {"x": feet["x"] + dx, "y": feet["y"], "z": feet["z"] + dz}
        try:
            for _ in range(6):
                if h.call("block_at", **room)["id"] in ("minecraft:air", "minecraft:cave_air"):
                    break
                h.call("mine", collect=False, **room)
                h.ticks(10)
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
        to_shore(h)  # it fell into water, and the player went in after it


def craft_at_table(h, recipe):
    """Places a crafting table, crafts in it, and takes the table along again."""
    table = place_beside(h, "minecraft:crafting_table")
    h.open_block(**table)
    try:  # closed and taken along even if the craft fails: an open screen, or an item left on the cursor, stops every later craft
        return h.call("craft", recipe=recipe)
    finally:
        h.close()
        take_back(h, "minecraft:crafting_table", table)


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

    for stone in h.call("find_blocks", block="minecraft:stone", radius_chunks=3, limit=4)["results"]:
        down = h.attempt("go_to", x=stone["x"], y=stone["y"] + 1, z=stone["z"], range=3, dig=True, timeout_seconds=240)
        if down["confirmed"]:
            break  # else the next nearest: there may be no way to one (under water, past what is loaded)
    h.check("go_to gets within reach of stone, digging where it has to", down["confirmed"], (stone, down))
    stone = h.call("find_blocks", block="minecraft:stone", radius_chunks=1, limit=1)["results"][0]  # the way there may have gone through it
    rock = h.call("mine", x=stone["x"], y=stone["y"], z=stone["z"], vein=True, max_blocks=3, dig=True, timeout_seconds=240)
    for _ in range(3):  # a drop fell where mine did not get to it: after it, or more stone
        if carried(h, "minecraft:cobblestone") >= 3:
            break
        try:
            h.call("collect_drops", radius=8, item="minecraft:cobblestone", dig=True, timeout_seconds=60)
        except Exception as e:
            print(f"  collect_drops: {str(e)[:200]}", flush=True)
        if carried(h, "minecraft:cobblestone") < 3:
            more = h.call("find_blocks", block="minecraft:stone", radius_chunks=1, limit=1)["results"]
            if more:
                h.call("mine", x=more[0]["x"], y=more[0]["y"], z=more[0]["z"], vein=True, max_blocks=3, dig=True, timeout_seconds=240)
    h.check("mine breaks stone with the wooden pickaxe and picks up the cobblestone",
            rock["mined"] == 3 and rock.get("tool") == "minecraft:wooden_pickaxe" and carried(h, "minecraft:cobblestone") >= 3, rock)

    better = craft_at_table(h, "minecraft:stone_pickaxe")
    h.check("a stone pickaxe is crafted", better["confirmed"] and carried(h, "minecraft:stone_pickaxe") == 1, better)


def use_placed(h, item, act):
    """Places a furnace or the like beside the player, opens it, does something there, and takes it along again. Not in
    water: a smelt is a long wait."""
    to_shore(h)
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


PORTAL_GEAR = ("minecraft:obsidian 10", "minecraft:flint_and_steel")


def into_the_nether(h):
    """Builds a portal from carried obsidian, lights it and goes through. Returns where the portal's inside is."""
    x, y, z = portal_site(h)
    # Two out from the frame's row: within one of the row's neighbour the player's width is still in the row, in the way.
    near = h.call("go_to", x=x + 1, y=y, z=z + (2 if z < h.call("player_status")["block_position"]["z"] else -2), range=1, dig=True)
    # The frame without its corners is ten blocks of obsidian; the corners are cobblestone, to place the rest against.
    frame = ([(x, y, "minecraft:cobblestone"), (x + 3, y, "minecraft:cobblestone"), (x + 1, y, "minecraft:obsidian"), (x + 2, y, "minecraft:obsidian")]
             + [(side, y + up, "minecraft:obsidian") for side in (x, x + 3) for up in (1, 2, 3)]
             + [(x, y + 4, "minecraft:cobblestone"), (x + 3, y + 4, "minecraft:cobblestone"), (x + 1, y + 4, "minecraft:obsidian"), (x + 2, y + 4, "minecraft:obsidian")])
    before = carried(h, "minecraft:obsidian")  # one more than ten may have been picked up
    placed = [place_near(h, bx, by, z, item) for bx, by, item in frame]
    h.check("place_block builds a portal frame of ten obsidian", all(p["confirmed"] for p in placed) and before - carried(h, "minecraft:obsidian") == 10,
            (near, before, [p for p in placed if not p["confirmed"]]))

    h.call("equip", item="minecraft:flint_and_steel", slot="main_hand")
    lit = h.call("interact", action="use_on_block", x=x + 1, y=y, z=z, face="up")
    h.until("the portal is lit", lambda: h.call("block_at", x=x + 1, y=y + 1, z=z)["id"] == "minecraft:nether_portal")
    h.check("a flint and steel lights the portal", True, lit)

    there = {"confirmed": False}
    for inside, dig in ((x + 1, False), (x + 2, False), (x + 1, True)):  # with dig only last: the walk could take the frame apart
        relit(h, x, y, z)
        there = h.attempt("travel", x=inside, y=y + 1, z=z, into_portal=True, dig=dig, timeout_seconds=120)
        if there["confirmed"]:
            break
        print(f"  into the portal at {inside}: {str(there)[:300]}", flush=True)
    h.check("travel goes through the portal to the Nether", there["confirmed"] and there.get("dimension") == "minecraft:the_nether", there)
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
    "minecraft:golden_boots", "minecraft:golden_apple 4", "minecraft:bow", "minecraft:arrow 64", "minecraft:diamond_pickaxe 2", "minecraft:iron_pickaxe 2", "minecraft:cobblestone 64", "minecraft:cobblestone 64",
    # Fire resistance, as piglins give for gold: against lava on the way, and the fire of blazes.
    *['minecraft:potion[potion_contents={potion:"minecraft:long_fire_resistance"}]'] * 5)
# What is dug on the way is picked up when walked over, and can be placed again.
WAY = dict(dig=True, defend=True, eat=True, place=["minecraft:cobblestone", "minecraft:netherrack", "minecraft:dirt", "minecraft:stone",
                                                   "minecraft:cobbled_deepslate", "minecraft:end_stone"])


MONSTERS = ("zombie", "husk", "drowned", "skeleton", "stray", "spider", "creeper", "witch", "slime", "magma_cube", "blaze", "wither_skeleton",
            "hoglin", "zoglin", "piglin_brute", "ghast", "silverfish", "phantom", "pillager", "vindicator")
WALLS = ("minecraft:cobblestone", "minecraft:netherrack", "minecraft:dirt", "minecraft:end_stone")


def monsters(h, radius=12):
    return [e for e in h.call("nearby_entities", radius=radius)["items"] if e.get("type", "").replace("minecraft:", "") in MONSTERS]


def dig_in(h):
    """Down into a hole three deep with a block over the head, as a player in trouble does: nothing reaches in, and
    there is time to eat or to wait for the day. The way on digs out of it. Returns whether the hole is shut."""
    at = h.call("player_status")["block_position"]
    block = next((b for b in WALLS if carried(h, b) >= 1), None)
    try:
        # Not beside water or lava: the hole fills, and the player is shut in under it.
        around = [[at["x"] + dx, at["y"] - down, at["z"] + dz] for down in (0, 1, 2, 3, 4, 5)
                  for dx, dz in ((0, 0), (1, 0), (-1, 0), (0, 1), (0, -1))]
        wet = [b["id"] for b in h.call("blocks_at", positions=around)["blocks"] if b.get("id") in ("minecraft:water", "minecraft:lava")]
        if wet or at["y"] <= 64 and h.call("world_info")["dimension"] == "minecraft:overworld" and h.call("find_blocks", block="minecraft:water", radius_chunks=0, limit=1, min_y=at["y"] - 6)["results"]:
            print(f"  dig in: water or lava is near, at {at}", flush=True)
            return False
        # On the edge of a block, the block under the feet is air: onto the middle of one with something solid under it.
        columns = [(at["x"] + dx, at["z"] + dz) for dx, dz in ((0, 0), (1, 0), (-1, 0), (0, 1), (0, -1))]
        under = h.call("blocks_at", positions=[[cx, at["y"] - 1, cz] for cx, cz in columns])["blocks"]
        solid = next((c for c, b in zip(columns, under) if b.get("solid") and not b.get("fluid")), None)
        if solid:
            h.attempt("go_to", x=solid[0], y=at["y"], z=solid[1], timeout_seconds=10)
        for _ in range(4):  # the block under the feet, and again once the player has come down on the next
            h.until("the player stands", lambda: h.call("player_status")["flags"]["on_ground"], timeout=20)
            feet = h.call("player_status")["block_position"]
            under = h.call("block_at", x=feet["x"], y=feet["y"] - 1, z=feet["z"])
            if under.get("id") in ("minecraft:air", "minecraft:cave_air") or not under.get("solid", True):
                break  # on the edge of a block, over air or a fence: nothing to dig down into here
            h.call("mine_block", x=feet["x"], y=feet["y"] - 1, z=feet["z"], timeout_seconds=30)
            h.until("the player has come down a block", lambda: h.call("player_status")["flags"]["on_ground"], timeout=20)
        now = h.call("player_status")["block_position"]
        if block is None or now["y"] > at["y"] - 3:
            print(f"  dig in: {at['y'] - now['y']} deep at {now}, carrying {block}", flush=True)
            return False
        shut = h.call("place_block", item=block, x=now["x"], y=now["y"] + 2, z=now["z"])["confirmed"]
        print(f"  dug in at {now}: {'shut' if shut else 'open'}", flush=True)
        return bool(shut)
    except Exception as e:
        print(f"  dig in: {str(e)[:200]}", flush=True)
        return False


def shelter(h):
    """Digs in, or if that does not work walls the player in with carried blocks. Returns whether something was done."""
    if dig_in(h):
        return 9
    if sum(carried(h, b) for b in WALLS) < 9:  # of any kinds together: run 82 had 14 and 25 before a pillar took most
        print("  shelter: no blocks to wall in with", flush=True)
        return 0
    at, placed = h.call("player_status")["block_position"], 0
    sides = ((1, 0), (-1, 0), (0, 1), (0, -1))
    for dx, dy, dz in [(dx, dy, dz) for dy in (0, 1) for dx, dz in sides] + [(0, 2, 0)]:
        block = next((b for b in WALLS if carried(h, b)), WALLS[0])
        try:
            placed += bool(h.call("place_block", item=block, x=at["x"] + dx, y=at["y"] + dy, z=at["z"] + dz)["confirmed"])
        except Exception:  # something stands there, or a block is there already
            pass
    print(f"  shelter: {placed} blocks of {block}", flush=True)
    return placed


def is_night(h):
    """Whether beds work and monsters come out: by the clock, as travel's until_night and sleep go, not by the light.
    On peaceful no monsters come out, and the night is like the day."""
    if h.peaceful:
        return False
    world = h.call("world_info")
    return world["dimension"] == "minecraft:overworld" and world["time_of_day"] % 24000 >= 12542


def night(h):
    """At night in the Overworld: sleeps in a carried bed, or else digs in and waits for the day. Monsters come out at
    night, and more of them than one player with a sword fights off."""
    if not is_night(h):
        return
    to_shore(h)  # not in the water: nobody waits out a night swimming
    if beds(h):
        try:
            kind = beds(h)[0]
            bed = place_beside(h, kind)
            slept = h.call("sleep", timeout_seconds=60)
            print(f"  sleep: {str(slept)[:200]}", flush=True)
            take_back(h, kind, bed)
            if slept.get("slept"):
                return
        except (Exception, AssertionError) as e:  # no place for it, or monsters are near
            print(f"  sleep: {str(e)[:200]}", flush=True)
    shelter(h)
    for _ in range(80):
        status = h.call("player_status")
        if not is_night(h) or status["health"] <= 0:
            break
        if status["food"] < 18:
            try:
                h.call("eat")
            except Exception:
                pass
        h.ticks(200)


def recover(h, stopped):
    """What a player does when hurt on the way: fights what is still near if there is health for it, or else walls
    themselves in; eats, and waits until health is back."""
    status = h.call("player_status")
    if status["health"] <= 0:
        return
    # Without a sword and armour a fight is lost before it starts: out of the way, then.
    inventory = h.call("player_inventory")
    armed = len(inventory["armor"]) >= 3 and any(s.get("id", "").endswith("_sword") for s in inventory["hotbar"] + inventory["main"])
    # Nor against more than one, or a wither skeleton when hurt: its wither goes on after the fight (run 81: two, 11.6 to dead).
    near = stopped.get("monsters_near", [])
    many = sum(m.get("count", 1) for m in near if m["nearest"] <= 12) > 1
    withers = any(m["type"] == "minecraft:wither_skeleton" for m in near) and status["health"] < 16
    if (status["health"] <= 10 or not armed or many or withers) and monsters(h):
        if not shelter(h) and stopped.get("start"):  # on a bridge, with no blocks: back the way it came, out of their reach
            back = {k: math.floor(stopped["start"][k]) for k in "xyz"}
            print(f"  back to {back}: {str(h.attempt('travel', **back, range=2, timeout_seconds=120))[:200]}", flush=True)
    else:
        for monster in stopped.get("monsters_near", [])[:2]:
            if monster["nearest"] <= 12 and h.call("player_status")["health"] > 10:
                try:
                    fight = h.call("attack", type=monster["type"], min_health=8, collect=False)
                    print(f"  attack: {str(fight)[:300]}", flush=True)
                except Exception as e:  # it went away
                    print(f"  attack: {e}", flush=True)
    for _ in range(14):
        status = h.call("player_status")
        if status["health"] >= 16 or status["health"] <= 0:
            break
        if status["health"] <= 10 and carried(h, "minecraft:golden_apple"):  # heals faster than food does
            try:
                h.call("eat", item="minecraft:golden_apple")
            except Exception:
                pass
        elif status["food"] < 18:
            try:
                h.call("eat")
            except Exception:
                pass
        h.ticks(100)


def beds(h):
    inventory = h.call("player_inventory")
    return [s["id"] for s in inventory["hotbar"] + inventory["main"] if s.get("id", "").endswith("_bed")]


def rest(h):
    """Sleeps through the night in a carried bed, as a player on a long way does, and takes the bed along again."""
    world = h.call("world_info")
    if world["dimension"] != "minecraft:overworld" or world["is_day"] or not beds(h):
        return
    try:
        kind = beds(h)[0]
        bed = place_beside(h, kind)
        slept = h.call("sleep", timeout_seconds=60)
        print(f"  sleep: {str(slept)[:200]}", flush=True)
        take_back(h, kind, bed)
    except (Exception, AssertionError) as e:  # no place for it, or monsters are near: on, then
        print(f"  sleep: {str(e)[:200]}", flush=True)


def fireproof(h):
    """Drinks a carried potion of fire resistance, if there is one and none is working."""
    if "fire_resistance" in str(h.call("player_status").get("effects")) or not carried(h, "minecraft:potion"):
        return
    try:
        h.call("equip", item="minecraft:potion", slot="main_hand")
        drunk = h.call("use_item", timeout_seconds=20)
        print(f"  potion: {str(drunk)[:160]}", flush=True)
    except Exception as e:
        print(f"  potion: {str(e)[:160]}", flush=True)


def bridge_blocks(h, low=24, want=64):
    """Netherrack mined when the blocks carried run low: a trip over the lava sea bridges with them, and without any
    the way across is not found at all. One block at a time, from walls at head height with no lava beside them: not
    by vein, which goes on into the floor, nor the floor itself, which may be all that holds the player over lava."""
    have = sum(carried(h, b) for b in WALLS)
    if have >= low:
        return
    feet = h.call("player_status")["block_position"]
    found = [b for b in h.call("find_blocks", block="minecraft:netherrack", radius_chunks=1, limit=200, min_y=feet["y"] + 1)["results"]
             if b["y"] <= feet["y"] + 2]
    mined = 0
    for b in found[:3 * (want - have)]:
        if sum(carried(h, w) for w in WALLS) >= want:
            break
        beside = [[b["x"] + dx, b["y"] + dy, b["z"] + dz] for dx, dy, dz in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1))]
        if any(n.get("id") == "minecraft:lava" for n in h.call("blocks_at", positions=beside)["blocks"]):
            continue
        mined += bool(h.attempt("mine", x=b["x"], y=b["y"], z=b["z"], timeout_seconds=60).get("mined"))
    print(f"  blocks for bridges: {have} carried, mined {mined} of {len(found)} walls near", flush=True)


def journey(h, x, y, z, reach, calls=12, min_health=10):
    """Travels to a far place in as many calls as it takes, as long as each gets nearer. Returns the results. Where travel
    finds no way on (a cliff, with the way down too long to plan), stairs are dug down towards the place, and it goes on."""
    trips, left, stairs = [], None, 0
    for _ in range(calls + 6):
        if h.call("world_info")["dimension"] == "minecraft:the_nether":
            fireproof(h)
            bridge_blocks(h)
        night(h)
        where = dict(x=x, z=z) if y is None else dict(x=x, y=y, z=z)
        try:
            trip = h.call("travel", range=reach, timeout_seconds=480, min_health=min_health, until_night=not h.peaceful, **where, **WAY)
        except Exception as e:
            trip = {"confirmed": False, "stopped": "there is no way on from here: " + str(e)[:200]}
        trips.append(trip)
        print(f"  travel: {str(trip)[:700]}", flush=True)
        if trip["confirmed"]:
            break
        if "health" in trip.get("stopped", "") or "damage" in trip.get("stopped", ""):
            recover(h, trip)
            continue
        if "night" in trip.get("stopped", ""):
            night(h)
            continue
        here = h.call("player_status")["block_position"]
        if "too complicated" in trip.get("stopped", "") and stairs < 6:  # a part of the way, as the refusal says
            stairs += 1
            d = max(1.0, ((x - here["x"]) ** 2 + (z - here["z"]) ** 2) ** 0.5)
            for n in (24, 12):  # at this height: a level bridge is planned at once, any height over a lava sea is not
                part = h.attempt("travel", x=round(here["x"] + (x - here["x"]) * n / d), y=here["y"], z=round(here["z"] + (z - here["z"]) * n / d),
                                 range=3, timeout_seconds=300, **WAY)
                print(f"  part of the way, {n} on: {str(part)[:300]}", flush=True)
                if part.get("confirmed"):
                    break
            if part.get("confirmed"):
                continue
        if "no way" in trip.get("stopped", "") and stairs < 6:
            stairs += 1
            try:
                down = h.call("tunnel", slope="down", direction=toward(here, {"x": x, "z": z}), length=16, timeout_seconds=300)
            except Exception as e:
                down = {"error": str(e)[:200]}
            print(f"  tunnel: {str(down)[:300]}", flush=True)
            if down.get("steps"):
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
    to_fortress(h)


def to_fortress(h):
    """From where the player is in the Nether to the nearest fortress, around a bastion on the way. Returns the trips."""
    fortress = h.call("locate_structure", structure="minecraft:fortress", radius_chunks=100)
    if "pos" not in fortress:
        raise AssertionError(f"no fortress found from {h.call('world_info')['dimension']}: {str(fortress)[:200]}")
    pos = fortress["pos"]
    print(f"  fortress: {fortress}", flush=True)
    # The fortress's own height is not known from afar: go by x and z, and look there.
    # Not through a bastion on the way: its brutes kill in three blows. Around it, as a player who sees one goes.
    here = h.call("player_status")["block_position"]
    try:
        bastion = h.call("locate_structure", structure="minecraft:bastion_remnant", radius_chunks=100)["pos"]
    except Exception:
        bastion = None
    if bastion:
        ax, az, bx, bz = here["x"], here["z"], pos["x"], pos["z"]
        t = max(0, min(1, ((bastion["x"] - ax) * (bx - ax) + (bastion["z"] - az) * (bz - az)) / ((bx - ax) ** 2 + (bz - az) ** 2)))
        nx, nz = ax + t * (bx - ax), az + t * (bz - az)  # the nearest the straight way comes to it
        off = math.hypot(nx - bastion["x"], nz - bastion["z"])
        print(f"  bastion: {bastion}, {round(off)} blocks from the way", flush=True)
        if off < 120 and 0 < t < 1:
            ux, uz = ((nx - bastion["x"]) / off, (nz - bastion["z"]) / off) if off > 1 else ((bz - az) / math.hypot(bx - ax, bz - az), -(bx - ax) / math.hypot(bx - ax, bz - az))
            journey(h, round(bastion["x"] + 160 * ux), None, round(bastion["z"] + 160 * uz), 16, calls=20)
    trips = journey(h, pos["x"], None, pos["z"], 16, calls=20)
    h.check("travel reaches the fortress, with digging, bridging, fighting and eating on the way", trips[-1]["confirmed"], trips[-1])
    return trips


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

    to_spawner(h)
    fights = blaze_fight(h, 1)
    h.check("attack and shoot kill a blaze, and collect_drops picks up a blaze rod", carried(h, "minecraft:blaze_rod") >= 1, fights[-3:])


def to_spawner(h):
    """Onto the platform of the nearest blaze spawner, beside it: from below, its fences are in the way of every arrow."""
    spawners = h.call("find_blocks", block="minecraft:spawner", radius_chunks=8, limit=4)["results"]
    h.check("find_blocks finds a blaze spawner in the fortress", bool(spawners), h.call("player_status")["block_position"])
    if not spawners:
        return False
    spawner = spawners[0]
    near = journey(h, spawner["x"], spawner["y"], spawner["z"], 3, min_health=15)  # back while a blaze's fire cannot kill
    h.check("travel gets onto the platform of the spawner", near[-1]["confirmed"], near[-1])
    return near[-1]["confirmed"]


def blaze_fight(h, want, rounds=90):
    """Fights the blazes that come until this many rods are carried: with the sword when one is near, else with a bow
    if there is one and arrows. Returns the fights."""
    fights, hidden = [], {}
    stand = h.call("player_status")["block_position"]
    for _ in range(rounds):  # a blaze drops a rod one time in two
        if carried(h, "minecraft:blaze_rod") >= want:
            break
        fireproof(h)
        status = h.call("player_status")
        # Without fire resistance a blaze's fire burns on through armour: stop well before it can kill. Not waiting in
        # their sight to heal (fireballs come on, and set the player alight): dug in or walled in first, then back.
        fireproofed = "fire_resistance" in str(status.get("effects"))
        if status["health"] <= 0:
            break
        if status["health"] <= (10 if fireproofed else 15):
            print(f"  hurt ({status['health']}): shelter {shelter(h) if monsters(h, 24) else 'not needed'}", flush=True)
            for _ in range(4):  # healed in the shelter before going back: on the way the fireballs come again
                recover(h, {})
                if h.call("player_status")["health"] >= 16:
                    break
            status = h.call("player_status")
            if status["health"] < 16:  # no food, or still hurt: the fight is over, not the player
                print(f"  not healed: health {status['health']}, food {status['food']}", flush=True)
                break
            back = h.attempt("travel", **stand, range=2, dig=True, defend=True, min_health=8, timeout_seconds=120)
            print(f"  back to the spawner: {str(back)[:160]}", flush=True)
        # Rods lie around from blazes that travel fought on the way, too.
        if "blaze_rod" in str(h.call("nearby_entities", type="minecraft:item", radius=24)["items"]):
            try:
                got = h.call("collect_drops", radius=24, item="minecraft:blaze_rod", dig=True, timeout_seconds=120)
                print(f"  collect_drops: {str(got)[:400]}", flush=True)
                continue
            except Exception as e:
                print(f"  collect_drops: {str(e)[:300]}", flush=True)
        bow = carried(h, "minecraft:bow") and carried(h, "minecraft:arrow")
        # With the sword only: those that come near. Going out to a far one is walking into its fireballs.
        blazes = [b for b in h.call("nearby_entities", type="minecraft:blaze", radius=24 if bow else 7)["items"] if hidden.get(b["entity_id"], 0) < 2]
        if not blazes:  # none, or none that an arrow gets to: they come nearer, and new ones come
            hidden.clear()
            h.ticks(100)
            continue
        target = min(blazes, key=lambda b: b["distance"])
        tool = "attack" if target["distance"] < 6 or not bow else "shoot"
        try:
            fight = h.call(tool, entity_id=target["entity_id"], min_health=6 if fireproofed else 12, **({"shots": 6} if tool == "shoot" else {}))
        except Exception as e:
            fight = {"error": str(e)[:200]}
        fights.append((tool, fight))
        print(f"  {tool}: {str(fight)[:500]}", flush=True)
        if "does not get to the target" in fight.get("stopped", "") or "error" in fight:
            hidden[target["entity_id"]] = hidden.get(target["entity_id"], 0) + 1
        if fight.get("killed") or fight.get("target_dead"):
            try:
                got = h.call("collect_drops", radius=24, item="minecraft:blaze_rod", dig=True, timeout_seconds=120)
                print(f"  collect_drops: {str(got)[:400]}", flush=True)
            except Exception as e:
                print(f"  collect_drops: {str(e)[:300]}", flush=True)
                print(f"  items: {str(h.call('nearby_entities', type='minecraft:item', radius=32)['items'])[:500]}", flush=True)
    return fights


def stronghold(h):
    """Prepared with eyes of ender: finds the stronghold with two throws, goes there, digs down to the portal room, fills
    the frame and goes to the End."""
    prepare(h, *STRONGHOLD_GEAR, surface=True)
    first = h.call("eye_throw")
    print(f"  eye: {str(first)[:500]}", flush=True)
    h.check("eye_throw gives a direction", first["thrown"] and "direction" in first, first)
    # 250 blocks on, and as far to the side: the second direction then crosses the first at a good angle.
    d, at = first["direction"], first["from"]
    for side in (1, -1):  # to the other side, if a cliff is in the way on the first
        aside = {"x": round(at["x"] + 150 * d["x"] - side * 200 * d["z"]), "z": round(at["z"] + 150 * d["z"] + side * 200 * d["x"])}
        trips = journey(h, aside["x"], None, aside["z"], 12)
        if trips[-1]["confirmed"]:
            break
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


STRONGHOLD_GEAR = IRON_GEAR + ("minecraft:diamond_pickaxe 2", "minecraft:iron_shovel 2", "minecraft:ender_eye 24", "minecraft:torch 32", "minecraft:red_bed",
                               "minecraft:cobblestone 64")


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
    portal = []
    for _ in range(10):  # the portal's blocks come a moment after the last eye
        portal = h.call("find_blocks", block="minecraft:end_portal", radius_chunks=2, limit=1)["results"]
        if portal:
            break
        h.ticks(20)
    if not portal:  # what is there, for whoever reads the failure
        seen = h.call("find_blocks", block="minecraft:end_portal_frame", radius_chunks=3, limit=30)
        print(f"  frames: {seen['total_found']} {[(f['x'], f['y'], f['z'], f['properties']) for f in seen['results']]}", flush=True)
        try:
            server = h.call("blocks_at", source="server", positions=[[f["x"], f["y"], f["z"]] for f in seen["results"]])
            print(f"  on the server: {[(b.get('id'), b.get('properties')) for b in server['blocks']]}", flush=True)
        except Exception as e:
            print(f"  on the server: {str(e)[:200]}", flush=True)
        print(f"  player: {h.call('player_status')['block_position']}", flush=True)
    h.check("eyes are put in the frames, and the portal opens", bool(portal), (filled, problems, frames))
    if h.call("player_status")["health"] <= 10:
        recover(h, {})
    through = h.call("travel", x=portal[0]["x"], y=portal[0]["y"], z=portal[0]["z"], into_portal=True, timeout_seconds=180, **WAY)
    h.check("travel goes through the End portal", through["confirmed"] and through["dimension"] == "minecraft:the_end", through)
    done = h.call("advancements", query="enter_the_end")
    h.check("the game counts it: the advancement for entering the End is done", "true" in str(done).lower(), done)


# A carved pumpkin on the head: endermen do not mind being looked at through it, and the island is full of them.
END_GEAR = ("minecraft:diamond_sword", "minecraft:diamond_pickaxe", "minecraft:carved_pumpkin",
            "minecraft:shield", "minecraft:arrow 64", "minecraft:arrow 64",
            "minecraft:arrow 64", "minecraft:arrow 64", "minecraft:cooked_beef 64", "minecraft:golden_apple 8",
            *['minecraft:potion[potion_contents={potion:"minecraft:slow_falling"}]'] * 6, "minecraft:cobblestone 64", "minecraft:cobblestone 64",
            "minecraft:cobblestone 64")


def dragon(h):
    """Prepared on the platform in the End with gear for the fight: destroys the crystals that can be shot, fights the dragon
    until it is dead, and leaves through the exit portal."""
    h.do("effect give @s minecraft:resistance 10 4 true", "execute in minecraft:the_end run tp @s 100 49 0")
    h.ticks(60)
    h.until("the player stands", lambda: h.call("player_status")["flags"]["on_ground"], timeout=60)
    # Boots that soften a fall: the dragon throws the player into the air, and off the pillars at the cages.
    # And a bow with Power, as from an enchanting table: the dragon has 200 health, and an arrow in its body does a quarter.
    # Protection on the armour, from the same table: the dragon's breath is magic, which only that lessens.
    h.do("clear @s", "item replace entity @s weapon.mainhand with minecraft:diamond_boots", "enchant @s minecraft:feather_falling 4",
         "item replace entity @s armor.feet from entity @s weapon.mainhand",
         "item replace entity @s weapon.mainhand with minecraft:diamond_chestplate", "enchant @s minecraft:protection 4",
         "item replace entity @s armor.chest from entity @s weapon.mainhand",
         "item replace entity @s weapon.mainhand with minecraft:diamond_leggings", "enchant @s minecraft:protection 4",
         "item replace entity @s armor.legs from entity @s weapon.mainhand",
         "item replace entity @s weapon.mainhand with minecraft:bow", "enchant @s minecraft:power 5",
         *[f"give @s {item}" for item in END_GEAR])
    h.call("equip", item="minecraft:shield")
    h.call("equip", item="minecraft:carved_pumpkin", slot="head")
    print(f"  worn: {str(h.call('player_inventory').get('armor'))[:600]}", flush=True)

    # From the platform to the island, and towards the middle: the crystals and the dragon are seen from there.
    # Near the middle, but not at the fountain: the dragon lands there and breathes on it.
    trips = journey(h, 20, None, 20, 4)
    h.check("travel gets from the platform to near the middle of the island", trips[-1]["confirmed"], trips[-1])
    status = h.until("the dragon and its crystals are seen", lambda: (lambda st: st if st.get("dragon_seen") and st["crystals_seen"] else None)(
        h.call("dragon_status")), timeout=120)
    print(f"  dragon_status: {str(status)[:900]}", flush=True)

    RING = 27  # blocks from the middle: the dragon lands on the fountain there and breathes around it

    def go(x, z, reach=3, seconds=120):
        """To a place on the island, around the middle and not across it: by places on a ring, an eighth of the way round each."""
        trip = {}
        for _ in range(8):
            here = h.call("player_status")["position"]
            a, b = math.atan2(here["z"], here["x"]), math.atan2(z, x)
            turn = (b - a + math.pi) % (2 * math.pi) - math.pi
            direct = abs(turn) <= math.pi / 3 or math.hypot(here["x"] - x, here["z"] - z) <= 12
            tx, tz = (x, z) if direct else (RING * math.cos(a + math.copysign(math.pi / 4, turn)), RING * math.sin(a + math.copysign(math.pi / 4, turn)))
            try:
                trip = h.call("travel", x=round(tx), z=round(tz), range=reach if direct else 4, timeout_seconds=seconds, min_health=10, **WAY)
            except Exception as e:
                trip = {"error": str(e)[:200]}
            print(f"  to {round(tx)} {round(tz)}: {str(trip)[:260]}", flush=True)
            if direct or not trip.get("confirmed"):
                break
        return trip

    def heal(cloud=False):
        """Hurt, or in the dragon's breath: away from where it happened (the breath stays on the ground), then eat and wait."""
        if cloud or h.call("player_status")["health"] <= 14:
            for _ in range(4):
                here = h.call("player_status")["position"]
                a = math.atan2(here["z"], here["x"]) + math.pi / 3
                try:
                    # With defend, so that it goes on while the breath still hurts: standing in it is what kills.
                    away = h.call("travel", x=round(RING * math.cos(a)), z=round(RING * math.sin(a)), range=4, timeout_seconds=90, dig=True,
                                  defend=True, min_health=1, place=["minecraft:cobblestone", "minecraft:end_stone"])
                    print(f"  away: {str(away)[:900]}", flush=True)
                    # A fireball's cloud may be where the player came to: eating there is standing in it.
                    if away["confirmed"] and not h.call("nearby_entities", type="minecraft:area_effect_cloud", radius=7)["items"]:
                        break
                    if away["confirmed"]:
                        continue
                    at = {k: math.floor(v) for k, v in away["position"].items()}
                    around = {(dx, dy, dz): h.call("block_at", x=at["x"] + dx, y=at["y"] + dy, z=at["z"] + dz)["id"].replace("minecraft:", "")
                              for dx in (-1, 0, 1) for dy in (-1, 0, 1, 2) for dz in (-1, 0, 1)}
                    print(f"  around: { {k: v for k, v in around.items() if v != 'air'} }", flush=True)
                    print(f"  entities: {str(h.call('nearby_entities', radius=6)['items'])[:900]}", flush=True)
                except Exception as e:
                    print(f"  travel: {str(e)[:200]}", flush=True)
            if 0 < h.call("player_status")["health"] <= 10:  # a golden apple heals faster than food does
                try:
                    h.call("eat", item="minecraft:golden_apple")
                except Exception as e:
                    print(f"  golden apple: {str(e)[:160]}", flush=True)
            recover(h, {})

    def shoot_crystal(crystal):
        """An arrow gets over the edge of a pillar from far away: from the other side of the middle, or to one side of that."""
        px, pz = crystal["x"], crystal["z"]
        for turn, part in ((0, 0.62), (0.5, 0.62), (-0.5, 0.62), (0, 0.8)):
            x, z = -part * (px * math.cos(turn) - pz * math.sin(turn)), -part * (px * math.sin(turn) + pz * math.cos(turn))
            heal()
            go(x, z)
            for _ in range(3):
                try:
                    shot = h.call("shoot", entity_id=crystal["entity_id"], shots=4, min_health=10, timeout_seconds=120)
                except Exception as e:
                    shot = {"error": str(e)[:200]}
                print(f"  shoot crystal at {px:.0f} {crystal['y']:.0f} {pz:.0f}: {str(shot)[:400]}", flush=True)
                if shot.get("target_dead") or "not alive" in shot.get("error", "") or "No loaded entity" in shot.get("error", ""):
                    return True
                if "in the way" in shot.get("stopped", "") or "error" in shot:
                    break
                heal("cloud" in shot.get("stopped", ""))
        return False

    def open_cage(crystal):
        """Up a pillar of cobblestone beside the tower, on the side of the middle; the bars of that side are mined; down again
        by mining the pillar from under the feet. The crystal is then shot from the ground like the others."""
        cx, cy, cz = math.floor(crystal["x"]), round(crystal["y"]) - 1, math.floor(crystal["z"])  # cy: the bedrock under it
        east_west = abs(cx) >= abs(cz)
        sx, sz = (-1 if cx > 0 else 1, 0) if east_west else (0, -1 if cz > 0 else 1)
        px, pz = cx + 3 * sx, cz + 3 * sz
        heal()
        go(px + 2 * sx, pz + 2 * sz, reach=1)
        # Not up while the dragon's breath lies at the foot of the pillar: it rises with the pillar's first blocks.
        for _ in range(12):
            if not h.call("nearby_entities", type="minecraft:area_effect_cloud", radius=10)["items"]:
                break
            heal(cloud=True)
            h.ticks(60)
            go(px + 2 * sx, pz + 2 * sz, reach=1)
        # Up there the dragon flies by, and may throw the player off: with all the health there is, and a golden apple's more.
        for _ in range(10):
            if h.call("player_status")["health"] >= 19:
                break
            recover(h, {})
        try:
            h.call("eat", item="minecraft:golden_apple")
            # And a potion of slow falling, as brewed from a phantom's membrane: a throw from up there is a long fall.
            h.call("equip", item="minecraft:potion", slot="main_hand")
            drunk = h.call("use_item", timeout_seconds=20)
            print(f"  potion: {str(drunk)[:200]}", flush=True)
        except Exception as e:
            print(f"  golden apple and potion: {str(e)[:160]}", flush=True)
        for _ in range(6):
            try:
                up = h.call("travel", x=px, y=cy, z=pz, range=0, timeout_seconds=240, dig=False, place=["minecraft:cobblestone"],
                            defend=True, min_health=6)
            except Exception as e:
                up = {"error": str(e)[:300]}
            print(f"  up the pillar: {str(up)[:300]}", flush=True)
            if up.get("confirmed") or "error" in up:
                break
        if not up.get("confirmed"):
            return False
        h.ticks(10)
        if h.call("player_status")["block_position"]["y"] < cy:  # thrown off
            return False
        h.call("equip", item="minecraft:diamond_pickaxe", slot="main_hand")
        mined = 0
        for y in (cy + 1, cy + 2, cy):  # the three in the middle: the crystal is shot from straight in front
            for across in (0, -1, 1):
                bx, bz = (cx + 2 * sx, cz + across) if east_west else (cx + across, cz + 2 * sz)
                try:
                    mined += bool(h.call("mine_block", x=bx, y=y, z=bz).get("confirmed"))
                except Exception as e:
                    print(f"  bar {bx} {y} {bz}: {str(e)[:160]}", flush=True)
        print(f"  bars mined: {mined}", flush=True)
        for _ in range(60):  # down: the block under the feet, again and again
            here = h.call("player_status")["block_position"]
            under = h.call("block_at", x=here["x"], y=here["y"] - 1, z=here["z"])["id"]
            if under != "minecraft:cobblestone" and here["y"] > cy - 4:
                # Pushed onto the tower, where the bars were: back onto the pillar. Without defend: through a cloud, if one is there.
                try:
                    back = h.call("travel", x=px, y=cy, z=pz, range=0, timeout_seconds=30)
                    print(f"  back onto the pillar: {str(back)[:200]}", flush=True)
                except Exception as e:
                    print(f"  back onto the pillar: {str(e)[:200]}", flush=True)
                here = h.call("player_status")["block_position"]
                under = h.call("block_at", x=here["x"], y=here["y"] - 1, z=here["z"])["id"]
            if under != "minecraft:cobblestone":
                break
            h.call("mine_block", x=here["x"], y=here["y"] - 1, z=here["z"])
            h.until("the player has come down a block", lambda: h.call("player_status")["flags"]["on_ground"], timeout=20)
        return mined >= 6

    for _ in range(12):
        crystals = h.call("dragon_status")["crystals"]
        if not crystals:
            break
        crystal = min(crystals, key=lambda c: (c["in_cage"], c["distance"]))
        if crystal["in_cage"] and not any(open_cage(crystal) for _ in range(3)):  # the dragon may throw the player off the pillar
            print("  the cage was not opened", flush=True)
        if not shoot_crystal(crystal):
            print("  the crystal was not destroyed", flush=True)
    left = h.call("dragon_status")
    h.check("shoot destroys the crystals, those in a cage after its bars are mined",
            not left["crystals"] and h.call("player_status")["health"] > 0, left["crystals"])

    # Not with slow falling still on: the dragon's charge then carries the player off the island.
    h.until("the slow falling has worn off", lambda: "slow_falling" not in str(h.call("player_status").get("effects")), timeout=150)
    rounds, last = [], None
    started = time.time()
    while time.time() - started < 1500:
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
                # On the fountain no arrow hurts it, and it breathes on who comes near with a sword: wait, out on the ring.
                here = h.call("player_status")["position"]
                if math.hypot(here["x"], here["z"]) < RING - 6:
                    a = math.atan2(here["z"], here["x"])
                    go(RING * math.cos(a), RING * math.sin(a))
                h.ticks(40)
                continue
            else:
                hit = h.call("shoot", entity_id=beast["entity_id"], shots=4, min_health=12, timeout_seconds=60)
        except Exception as e:
            hit = {"error": str(e)[:200]}
        rounds.append(hit)
        if "cloud" in str(hit.get("stopped", "")) + str(hit.get("error", "")):
            heal(cloud=True)
        if beast["health"] != last:
            last = beast["health"]
            print(f"  dragon at {last} ({beast['phase']}): {str(hit)[:260]}", flush=True)
    done = h.call("advancements", query="kill_dragon")
    h.check("shoot kills the dragon: the game's advancement for it is done", '"done": true' in str(done).lower().replace("'", '"'), (done, rounds[-2:]))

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
