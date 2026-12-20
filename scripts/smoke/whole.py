"""The whole game in one world, with nothing given: the stages that come after an iron pickaxe, each from what the one
before left in the inventory. Tools only: no command gives or changes anything."""
import re

from stages import carried, monsters, night, recover, to_shore, use_placed
import probe
import stages
from geometry import toward

MEAT = {"minecraft:cow": "minecraft:beef", "minecraft:pig": "minecraft:porkchop", "minecraft:sheep": "minecraft:mutton",
        "minecraft:chicken": "minecraft:chicken"}
WAY = dict(dig=True, defend=True, eat=True, min_health=10, until_night=True)
DIG = dict(defend=True, eat=True, min_health=10)  # tunnel: a monster that comes up behind is fought


def craft_at_table(h, recipe):
    """As the stages craft at a placed table; but on dry land, and with a new table if the last one was left somewhere."""
    to_shore(h)
    tidy(h)
    if not carried(h, "minecraft:crafting_table"):
        if count(h, "_planks") < 4:
            planks(h, 4)
        h.call("craft", recipe="minecraft:crafting_table")
    return stages.craft_at_table(h, recipe)


def count(h, *suffixes):
    """How many items are carried whose ids end in one of some endings."""
    inventory = h.call("player_inventory")
    return sum(s["count"] for s in inventory["hotbar"] + inventory["main"] if s.get("id", "").endswith(suffixes))


def why(h, result):
    """What a craft did, and why it stopped: with the free slots, since a full inventory is one reason."""
    inventory = h.call("player_inventory")
    free = 36 - sum(1 for s in inventory["hotbar"] + inventory["main"] if s.get("id"))
    keys = ("made", "crafts_done", "confirmed", "stopped", "note", "still_held", "left_in_grid")
    return {**({k: result[k] for k in keys if k in result} if isinstance(result, dict) else {"result": result}), "free_slots": free}


def safe(h, what, call):
    """A step that may fail without ending the stage: the next try, or the check at the end, says what is missing."""
    try:
        return call()
    except Exception as e:
        print(f"  {what}: {str(e)[:240]}", flush=True)
        if "no way there on foot" in str(e) and MAPS[0] > 0:
            MAPS[0] -= 1
            try:
                where(h)
            except Exception as m:  # only a help to read the run: never what ends it
                print(f"  where: {m}", flush=True)
        status = h.call("player_status")
        if status["health"] <= 0:
            print(f"  dead at {status.get('block_position')}; the trip before: {str(LAST)[:500]}", flush=True)
            raise
        return None


def pickaxes(h, uses=20):
    """The carried pickaxes with more than some uses left."""
    inventory = h.call("player_inventory")
    return [s for s in inventory["hotbar"] + inventory["main"]
            if s.get("id", "").endswith("_pickaxe") and s.get("max_damage", 0) - s.get("damage", 0) > uses]


_sparing = False


def spare_pickaxes(h, want=3):
    """A pickaxe wears out, and without one there is no way out of a mine: stone ones are made from what is carried
    until there are enough that still last. Not again while it is at it: getting wood for a table looks after the
    player too."""
    global _sparing
    if _sparing:
        return
    _sparing = True
    try:
        make_pickaxes(h, want)
    finally:
        _sparing = False


def make_pickaxes(h, want):
    for _ in range(want):
        if len(pickaxes(h)) >= want or carried(h, "minecraft:cobblestone") < 3:
            return
        if not carried(h, "minecraft:crafting_table") and count(h, "_planks") < 4 and not count(h, "_log"):
            return  # no table, and no wood down here for one
        if carried(h, "minecraft:stick") < 2:
            if count(h, "_planks") < 2 and not count(h, "_log"):
                return  # no wood down here: what there is has to do
            planks(h, 2)
            safe(h, "sticks", lambda: h.call("craft", recipe="minecraft:stick", crafts=1))
        made = safe(h, "stone pickaxe", lambda: craft_at_table(h, "minecraft:stone_pickaxe"))
        if not made or not made.get("confirmed"):
            return


JUNK = ("minecraft:dirt", "minecraft:leaf_litter", "minecraft:gravel", "minecraft:granite", "minecraft:diorite", "minecraft:andesite",
        "minecraft:tuff", "minecraft:calcite", "minecraft:sand", "minecraft:pointed_dripstone", "minecraft:dripstone_block",
        "minecraft:moss_block", "minecraft:clay_ball", "minecraft:wheat_seeds", "minecraft:bone",
        "minecraft:arrow", "minecraft:string", "minecraft:spider_eye", "minecraft:gunpowder", "minecraft:raw_copper",
        "minecraft:egg", "minecraft:feather", "minecraft:flint")
# Of these, so many stacks are kept: cobblestone pillars, bridges and shuts the way in, but stairs dig up a dozen stacks.
KEEP_STACKS = {"minecraft:cobblestone": 3, "minecraft:cobbled_deepslate": 0}


def tidy(h, free=4):
    """Throws away what is only in the way, as a player does with a full inventory: a craft puts what does not fit back
    on the cursor, and then nothing more is crafted. Saplings, stone and the rest that is dug up on the way."""
    inventory = h.call("player_inventory")
    slots = inventory["hotbar"] + inventory["main"]
    empty = 36 - sum(1 for s in slots if s.get("id"))
    held = (inventory.get("carried") or {}).get("id")
    if empty >= free and not held:
        return
    stacks, junk = {}, []
    for s in sorted((s for s in slots if s.get("id")), key=lambda s: -s.get("count", 0)):
        stacks[s["id"]] = stacks.get(s["id"], 0) + 1
        worn = s["id"].endswith("_pickaxe") and s.get("max_damage", 0) - s.get("damage", 0) <= 2  # mine leaves these be
        if worn or s["id"] in JUNK or s["id"].endswith("_sapling") or stacks[s["id"]] > KEEP_STACKS.get(s["id"], 99):
            junk.append(s)
    menu = lambda s: 36 + s["slot"] if s["slot"] < 9 else s["slot"]
    # A throw does nothing while the cursor holds something: what is held goes where junk was, and the junk is dropped.
    if held:
        swap = next((s for s in junk if s["id"] != held), None)
        if swap:
            junk.remove(swap)
            safe(h, "put down what is held", lambda: h.call("container_click", slot=menu(swap), button=0, click_type="pickup"))
        if held in JUNK or held.endswith("_sapling") or held in KEEP_STACKS:  # never a sword, a tool or armour
            safe(h, "drop what is held", lambda: h.call("container_click", slot=-999, button=0, click_type="pickup"))
    thrown = junk[:max(0, free - empty)]
    if thrown:  # thrown south, and then away north: what lies at the feet is picked up again once its delay is over
        h.call("look_at", yaw=0, pitch=-20)
    for s in thrown:
        safe(h, "throw away", lambda: h.call("container_click", slot=menu(s), button=1, click_type="throw"))
    if thrown:
        here = h.call("player_status")["block_position"]
        safe(h, "away from what was thrown", lambda: h.call("travel", x=here["x"], y=here["y"], z=here["z"] - 6, range=1, dig=True, timeout_seconds=60))
    inventory = h.call("player_inventory")  # what was thrown, not what was meant to be
    empty = inventory.get("free_slots", empty)
    if empty < free or inventory.get("carried"):
        print(f"  tidy: {empty} slots free, holding {inventory.get('carried')}", flush=True)


def look_after(h):
    """Between steps: picks up what monsters dropped, eats (rotten flesh if there is nothing better: a hungry player does
    not heal), heals if hurt, and sleeps or digs in if it is night."""
    to_shore(h)
    tidy(h)
    status = h.call("player_status")
    if any("rotten_flesh" in str(i) for i in h.call("nearby_entities", type="minecraft:item", radius=8)["items"]):
        safe(h, "collect_drops", lambda: h.call("collect_drops", radius=8, item="minecraft:rotten_flesh", timeout_seconds=30))
    if status["food"] < 14:
        try:
            h.call("eat")
        except Exception:
            if carried(h, "minecraft:rotten_flesh"):
                safe(h, "eat", lambda: h.call("eat", item="minecraft:rotten_flesh"))
    if status["health"] <= 12 or (status["health"] < 20 and monsters(h, 8)):
        recover(h, {"monsters_near": [{"type": m["type"], "nearest": m.get("distance", 0)} for m in monsters(h, 8)[:2]]})
    night(h)
    spare_pickaxes(h)  # after healing: a craft at a table stands still among the monsters


LAST = {}  # the last trip, said when the player dies on the next one
MAPS = [3]  # how many more maps of the player's surroundings may be printed


def where(h):
    """A map of what is around the player, layer by layer from below the feet up: where it stands when no way is found."""
    p = h.call("player_status")["block_position"]
    codes = {"air": ".", "cave_air": ".", "water": "w", "lava": "L", "obsidian": "O", "stone": "#", "deepslate": "#", "cobblestone": "c"}
    rows = []
    for dy in (-1, 0, 1, 2):
        pos = [[p["x"] + dx, p["y"] + dy, p["z"] + dz] for dz in range(-3, 4) for dx in range(-3, 4)]
        blocks = h.call("blocks_at", positions=pos)["blocks"]
        ids = [b.get("id", "?").split(":")[-1] for b in blocks]
        rows.append(f"y{dy:+d} " + " ".join("".join(codes.get(i, i[0]) for i in ids[r * 7:r * 7 + 7]) for r in range(7)))
    print(f"  where: at {p}, x across, z down, the player in the middle\n    " + "\n    ".join(rows), flush=True)


def go(h, what, **args):
    """travel, and on again after the night if it stopped for nightfall, or after healing if it stopped because the
    player was hurt: else every place tried after it is refused too, or the player goes on hurt among the monsters."""
    for _ in range(3):
        trip = safe(h, what, lambda: h.call("travel", **args, **WAY))
        LAST.update(what=what, args=args, trip=trip)
        if trip and not trip.get("confirmed"):
            print(f"  {what}: {str(trip)[:300]}", flush=True)
        stopped = trip.get("stopped", "") if trip else ""
        if "night has fallen" in stopped:
            night(h)
        elif "health fell" in stopped:
            recover(h, trip)
        else:
            return trip
    return trip


def explore(h, step):
    """Nothing of a kind is in the loaded chunks: on, in a square that grows, so that no place is seen twice."""
    here = h.call("player_status")["block_position"]
    leg = 96 * (step // 2 + 1)
    dx, dz = ((leg, 0), (0, leg), (-leg, 0), (0, -leg))[step % 4]
    there = {"x": here["x"] + dx, "z": here["z"] + dz}
    trip = go(h, "explore", **there, range=8, timeout_seconds=400)
    print(f"  explore: {str(trip)[:200]}", flush=True)
    if trip is None:  # shut in, as by gravel that a walk does not dig under: a tunnel digs it again as it falls
        dug = safe(h, "tunnel out", lambda: h.call("tunnel", direction=toward(here, there), length=16, timeout_seconds=300, **DIG))
        print(f"  tunnel out: {str(dug)[:200]}", flush=True)
    look_after(h)


def gather(h, block, item, want, vein=8, tries=24, min_y=None):
    """Mines a kind of block until enough of what it drops is carried: the nearest, then the next. Returns how many."""
    moved = 0
    for _ in range(tries):
        have = carried(h, item) if item.startswith("minecraft:") else count(h, item)
        if have >= want:
            break
        look_after(h)
        if not pickaxes(h, 2):  # worn out, and nothing to make another from: mining and digging stop here
            print(f"  gather {block}: no pickaxe left", flush=True)
            break
        # Near the surface if asked: caves are where the monsters are, by day too.
        found = h.call("find_blocks", block=block, radius_chunks=6, limit=1, **({} if min_y is None else {"min_y": min_y}))["results"]
        if not found:
            explore(h, moved)
            moved += 1
            continue
        at = {k: found[0][k] for k in "xyz"}
        there = safe(h, "travel", lambda: h.call("travel", **at, range=3, timeout_seconds=400, **WAY))
        if there is None or not there["confirmed"]:
            print(f"  to {block} at {at}: {str(there)[:300]}", flush=True)
            look_after(h)
        mined = safe(h, "mine", lambda: h.call("mine", **at, vein=True, max_blocks=vein, dig=True, timeout_seconds=300))
        if mined is None or not mined.get("mined"):  # out of reach, or in lava: not this one again
            print(f"  mine {block} at {at}: {str(mined)[:300]}", flush=True)
            if mined and "about to break" in mined.get("stopped", "") and iron_pickaxe(h):
                continue  # the same ore, with a new pickaxe
            explore(h, moved)
            moved += 1
    return carried(h, item) if item.startswith("minecraft:") else count(h, item)


def to_surface(h):
    """Up out of a mine to the nearest grass: animals, trees and the daylight are up there."""
    here = h.call("player_status")["block_position"]
    grass = h.call("find_blocks", block="minecraft:grass_block", radius_chunks=3, limit=12, min_y=60)["results"]
    grass = [g for g in grass if g["y"] > here["y"] + 3]
    if not grass:
        return
    # Not on a shore: in armour a step into the water sinks the player, and no portal is built beside water.
    dry = [g for g in grass if not any(b.get("id") == "minecraft:water" for b in h.call("blocks_at", positions=[
        [g["x"] + dx, g["y"] + dy, g["z"] + dz] for dx in (-3, 0, 3) for dz in (-3, 0, 3) for dy in (0, 1)])["blocks"])]
    grass = dry or grass
    up = safe(h, "to the surface", lambda: h.call("travel", x=grass[0]["x"], y=grass[0]["y"] + 1, z=grass[0]["z"], range=2, timeout_seconds=400, **WAY))
    print(f"  to the surface: {str(up)[:240]}", flush=True)


def hunt(h, want):
    """Kills animals that are near until there is enough raw meat, and picks up what they drop."""
    moved, missed = 0, {}
    to_surface(h)
    for _ in range(40):
        if count(h, "beef", "porkchop", "mutton", "minecraft:chicken") >= want:
            break
        look_after(h)
        # A creeper that is near comes nearer while an animal is chased: it first, face to face.
        for creeper in [m for m in monsters(h, 16) if m["type"] == "minecraft:creeper"][:2]:
            fought = safe(h, "attack", lambda: h.call("attack", entity_id=creeper["entity_id"], collect=False, timeout_seconds=60))
            print(f"  creeper: {str(fought)[:200]}", flush=True)
        near = [e for e in h.call("nearby_entities", radius=96)["items"] if e.get("type") in MEAT and not e.get("baby")
                and missed.get(e["entity_id"], 0) < 2]
        if not near:
            explore(h, moved)
            moved += 1
            continue
        target = min(near, key=lambda e: e["distance"])
        if target["distance"] > 6:
            at = target["pos"]
            went = safe(h, "to the animal", lambda: h.call("travel", x=round(at["x"]), y=round(at["y"]), z=round(at["z"]), range=3, timeout_seconds=240, **WAY))
            if not went or not went.get("confirmed"):
                print(f"  to the {target['type']} at {at}: {str(went)[:300]}", flush=True)
                missed[target["entity_id"]] = missed.get(target["entity_id"], 0) + 1
                look_after(h)
                continue
        killed = safe(h, "attack", lambda: h.call("attack", entity_id=target["entity_id"], timeout_seconds=120))
        if killed is None or not killed.get("killed"):
            print(f"  hunt {target['type']}: {str(killed)[:240]}", flush=True)
            missed[target["entity_id"]] = missed.get(target["entity_id"], 0) + 1
        safe(h, "collect_drops", lambda: h.call("collect_drops", radius=10, timeout_seconds=60))
    return count(h, "beef", "porkchop", "mutton", "minecraft:chicken")


def planks(h, want):
    """Planks from carried logs, and more logs if there are too few."""
    if count(h, "_planks") >= want:
        return
    logs = (want - count(h, "_planks") + 3) // 4
    if count(h, "_log") < logs:
        gather(h, "#minecraft:logs", "_log", logs, vein=6)
    inventory = h.call("player_inventory")
    for s in inventory["hotbar"] + inventory["main"]:
        if s.get("id", "").endswith("_log") and count(h, "_planks") < want:
            safe(h, "planks", lambda: h.call("craft", recipe=s["id"].replace("_log", "_planks"), crafts=min(s["count"], logs)))


def eat_raw_or_cook(h):
    """Cooks the raw meat that is carried, in a placed furnace."""
    for kind in ("minecraft:beef", "minecraft:porkchop", "minecraft:mutton", "minecraft:chicken"):
        n = carried(h, kind)
        if n:
            safe(h, "cook", lambda: use_placed(h, "minecraft:furnace", lambda: h.call("smelt", item=kind, count=n, timeout_seconds=n * 11 + 60)))


def gear_up(h):
    """From an iron pickaxe to what a player has before going down for diamonds: iron armour, a sword, a shield and a
    bucket; cooked meat; a bed."""
    need = {"minecraft:iron_sword": 2, "minecraft:iron_pickaxe": 3, "minecraft:iron_helmet": 5, "minecraft:iron_chestplate": 8, "minecraft:iron_leggings": 7,
            "minecraft:iron_boots": 4, "minecraft:shield": 1, "minecraft:bucket": 6, "minecraft:flint_and_steel": 1}
    iron = sum(need.values()) + 3  # and three ingots kept: a fresh iron pickaxe at diamond level, where the old ones are worn out
    # No hunt before the armour: a creeper beside an animal kills a player who wears none.
    gather(h, "#minecraft:coal_ores", "minecraft:coal", 12, min_y=50)
    have = carried(h, "minecraft:iron_ingot")
    got = gather(h, "#minecraft:iron_ores", "minecraft:raw_iron", iron - have, vein=10, tries=40, min_y=50)
    if got + have < iron:  # not enough up here: deeper, then
        got = gather(h, "#minecraft:iron_ores", "minecraft:raw_iron", iron - have, vein=10, tries=20)
    h.check("mine gets the raw iron for a set of armour, a sword, a shield and a bucket", got + have >= iron, h.call("player_inventory"))
    smelted = use_placed(h, "minecraft:furnace", lambda: h.call("smelt", item="minecraft:raw_iron", count=got, timeout_seconds=got * 11 + 60))
    h.check("smelt makes the iron ingots", carried(h, "minecraft:iron_ingot") >= min(iron, got + have), smelted)

    # The armour at once: it needs nothing else, and all that follows is safer in it.
    made = {}
    for recipe in ("minecraft:iron_chestplate", "minecraft:iron_leggings", "minecraft:iron_helmet", "minecraft:iron_boots", "minecraft:iron_sword"):
        made[recipe] = safe(h, recipe, lambda: craft_at_table(h, recipe))
    safe(h, "equip", lambda: h.call("equip"))
    planks(h, 12)  # the shield's six, and sticks for the sword, a pickaxe and the spare (run 83 had none left for the sword)
    safe(h, "sticks", lambda: h.call("craft", recipe="minecraft:stick", crafts=2))
    gather(h, "minecraft:gravel", "minecraft:flint", 1, vein=1, tries=30)  # a flint in ten: for the flint and steel
    for recipe in need:
        # A second iron pickaxe beside the one that is carried: that one is half worn from the mining.
        if (not carried(h, recipe) or recipe == "minecraft:iron_pickaxe") and recipe.split("_")[-1] not in ("helmet", "chestplate", "leggings", "boots"):
            made[recipe] = safe(h, recipe, lambda: craft_at_table(h, recipe))
    if carried(h, "minecraft:bucket") < 2:  # two: lava for obsidian in one, water to pour over it in the other
        made["second bucket"] = safe(h, "second bucket", lambda: craft_at_table(h, "minecraft:bucket"))
    worn = safe(h, "equip", lambda: h.call("equip"))
    safe(h, "shield", lambda: h.call("equip", item="minecraft:shield"))
    armour = h.call("player_inventory")["armor"]
    h.check("the armour is crafted and put on", len(armour) == 4 and all("iron" in str(a) for a in armour.values()), (armour, worn, made))
    h.check("a sword, a shield and a bucket are crafted", carried(h, "minecraft:iron_sword") and carried(h, "minecraft:bucket")
            and "shield" in str(h.call("player_inventory")["offhand"]),
            {"carried": {i: carried(h, i) for i in ("minecraft:iron_sword", "minecraft:bucket", "minecraft:shield", "minecraft:iron_ingot", "minecraft:stick")},
             "offhand": h.call("player_inventory")["offhand"], "made": {r: why(h, m) for r, m in made.items() if "helmet" not in r}})

    raw = hunt(h, 12)
    eat_raw_or_cook(h)
    # Water up here, where rivers and lakes are open to the sky: down by the lava, the water is in shut caves and aquifers.
    water_bucket(h)
    print(f"  buckets: {bucket_counts(h)}", flush=True)
    h.check("attack hunts animals, and smelt cooks the meat", count(h, "cooked_beef", "cooked_porkchop", "cooked_mutton", "cooked_chicken") >= 8,
            (raw, h.call("player_inventory")))

    # A bed, if sheep were among them: three wool of one colour.
    inventory = h.call("player_inventory")
    wool = next((s["id"] for s in inventory["hotbar"] + inventory["main"] if s.get("id", "").endswith("_wool") and s["count"] >= 3), None)
    if wool:
        planks(h, 3)
        bed = safe(h, "bed", lambda: craft_at_table(h, wool.replace("_wool", "_bed")))
        print(f"  bed: {str(bed)[:200]}", flush=True)


def iron_pickaxe(h, uses=40):
    """An iron pickaxe with some uses left, made of the iron kept if there is none. Returns whether there is one."""
    for _ in range(3):  # a craft that timed out is tried again
        if any(s["id"] == "minecraft:iron_pickaxe" for s in pickaxes(h, uses)):
            return True
        if carried(h, "minecraft:iron_ingot") < 3:
            return False
        if carried(h, "minecraft:stick") < 2:
            planks(h, 2)
            safe(h, "sticks", lambda: h.call("craft", recipe="minecraft:stick", crafts=1))
        made = safe(h, "iron pickaxe", lambda: craft_at_table(h, "minecraft:iron_pickaxe"))
        print(f"  fresh iron pickaxe: {why(h, made)}", flush=True)
    return any(s["id"] == "minecraft:iron_pickaxe" for s in pickaxes(h, uses))


def cave_floor(h, stopped):
    """Where stairs stopped at a drop or a cave ("no floor ahead, at x, y, z"): goes to the floor under that place, if
    there is one within 24 blocks down. Returns whether the player got lower."""
    m = re.search(r"no floor ahead, at (-?\d+), (-?\d+), (-?\d+)", str((stopped or {}).get("stopped", "")))
    if not m:
        return False
    x, y, z = map(int, m.groups())
    column = h.call("blocks_at", positions=[[x, y - d, z] for d in range(25)])["blocks"]
    for d in range(1, 25):
        if column[d].get("fluid") or column[d - 1].get("fluid"):
            return False  # water or lava down there: not into that
        if column[d].get("solid"):
            before = h.call("player_status")["block_position"]["y"]
            go(h, "down into the cave", x=x, y=y - d + 1, z=z, range=2, timeout_seconds=300)
            return h.call("player_status")["block_position"]["y"] < before
    return False


def diamonds(h):
    """Down to where diamonds are, by stairs; then from one ore to the next until there are enough for a pickaxe, which
    obsidian needs. Cobblestone comes along for the way, and for the lava that is down there."""
    # Wood comes along: sticks for more pickaxes are not to be had down there.
    if count(h, "_log") < 6:
        gather(h, "#minecraft:logs", "_log", 6, vein=6)
    for _ in range(14):  # stairs down in parts: each ends where water, lava or a cave is ahead
        here = h.call("player_status")["block_position"]
        if here["y"] <= -50:
            break
        look_after(h)
        down = None
        for way in ("north", "east", "south", "west"):
            down = safe(h, "tunnel", lambda: h.call("tunnel", slope="down", direction=way, to_y=-54, length=64, timeout_seconds=600, **DIG))
            if down and down.get("steps"):
                break
        print(f"  stairs: {str(down)[:300]}", flush=True)
        if not down or not down.get("steps"):
            if cave_floor(h, down):  # stairs stop at the edge of a cave: down into it, as a player climbs down, and on from there
                continue  # shut in by water or lava on all sides: a level tunnel away from here, and again
            for way in ("north", "east", "south", "west"):
                level = safe(h, "tunnel", lambda: h.call("tunnel", direction=way, length=12, timeout_seconds=300, **DIG))
                if level and level.get("steps"):
                    break
            else:  # the water is beside the feet: away over the top, where the next stairs start in dry rock
                go(h, "away from the water", x=here["x"] + 16, z=here["z"] + 16, range=4, timeout_seconds=300)
    depth = h.call("player_status")["block_position"]["y"]
    h.check("tunnel digs stairs down to where diamonds are", depth <= -16, depth)

    # The stairs wear out the pickaxes (deepslate is hard on them): a fresh iron one for the diamonds.
    iron_pickaxe(h)
    got = gather(h, "#minecraft:diamond_ores", "minecraft:diamond", 3, vein=8, tries=30)
    if got < 3:  # none in the loaded chunks near enough: a long level tunnel shows more of them
        for way in ("north", "east", "south", "west"):
            if carried(h, "minecraft:diamond") >= 3:
                break
            safe(h, "tunnel", lambda: h.call("tunnel", direction=way, length=48, timeout_seconds=600, **DIG))
            gather(h, "#minecraft:diamond_ores", "minecraft:diamond", 3, vein=8, tries=10)
    h.check("mine gets three diamonds", carried(h, "minecraft:diamond") >= 3, h.call("player_inventory"))
    pick = None
    for _ in range(3):  # a craft the server undid leaves the diamonds in the inventory
        if carried(h, "minecraft:diamond_pickaxe"):
            break
        tidy(h)  # room first: with a full inventory the planks and sticks are not made
        if carried(h, "minecraft:stick") < 2:  # a pickaxe takes two: one left over is not enough
            planks(h, 2)
            safe(h, "sticks", lambda: h.call("craft", recipe="minecraft:stick", crafts=1))
        pick = safe(h, "diamond pickaxe", lambda: craft_at_table(h, "minecraft:diamond_pickaxe"))
        have = {i: count(h, i) for i in ("diamond", "stick", "_planks", "_log")}
        print(f"  diamond pickaxe: {why(h, pick)}, carried {have}", flush=True)
    h.check("a diamond pickaxe is crafted", carried(h, "minecraft:diamond_pickaxe") == 1, pick)


def sources(h, fluid, open_above=False, limit=24, radius=3):
    """The nearest still sources of a fluid, nearest first; if asked, only those with air above them."""
    found = h.call("find_blocks", block=fluid, radius_chunks=radius, limit=limit)["results"]
    if not found:
        return []
    out = []
    for b in found:  # find_blocks gives the level: 0 is a source
        if str(b.get("properties", {}).get("level", "0")) == "0":
            out.append({k: b[k] for k in "xyz"})
    if open_above:
        above = []
        for i in range(0, len(out), 200):  # blocks_at takes 256 at a time
            above += h.call("blocks_at", positions=[[b["x"], b["y"] + 1, b["z"]] for b in out[i:i + 200]])["blocks"]
        out = [b for b, a in zip(out, above) if a.get("id") in ("minecraft:air", "minecraft:cave_air")]
    return out


def shore(h, lava, want=6):
    """Of lava sources with air above, those at the edge of their pool: a solid block beside the air above, for water
    to be poured against. In the middle of a pool there is nothing to place it against."""
    sides = ((1, 0), (-1, 0), (0, 1), (0, -1))
    out = []
    for i in range(0, len(lava), 60):  # four blocks each, and blocks_at takes 256 at a time
        part = lava[i:i + 60]
        blocks = h.call("blocks_at", positions=[[b["x"] + dx, b["y"] + 1, b["z"] + dz] for b in part for dx, dz in sides])["blocks"]
        for n, b in enumerate(part):
            if any(x.get("solid") for x in blocks[4 * n:4 * n + 4]):
                out.append(b)
        if len(out) >= want:
            break
    return out[:want]


def bucket_at(h, at, bucket, clear=True):
    """Uses a bucket on a fluid's block: an empty one fills, a full one empties. Within reach first; and if asked, a
    block between is mined (with clear="dry", only one with no lava beside it)."""
    there = go(h, "to the bucket's place", **at, range=3, timeout_seconds=300)
    if there is None or not there.get("confirmed"):
        print(f"  bucket at {at}: {str(there)[:240]}", flush=True)
        return False
    if h.call("player_status").get("main_hand", {}).get("id") != bucket:
        safe(h, "take the bucket", lambda: h.call("equip", item=bucket, slot="main_hand"))
    for _ in range(4 if clear else 0):  # a walk ends within reach, not always in sight: a block between is mined
        look = h.call("look_at", **at)["target"]
        block = look.get("block") or {}
        far = sum((look["eye"][k] - at[k] - 0.5) ** 2 for k in "xyz") ** 0.5
        if block.get("air", True) or block.get("pos") == at or block.get("distance", 99) >= far - 0.9:
            break
        if clear == "dry":  # only a block with no lava beside it: the next one may be lava
            p = block["pos"]
            beside = h.call("blocks_at", positions=[[p["x"] + a, p["y"] + b, p["z"] + c] for a, b, c in
                                                     ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1))])["blocks"]
            if any(b.get("id") == "minecraft:lava" for b in beside):
                print(f"  bucket at {at}: {block.get('id')} in the way, beside lava", flush=True)
                break
        cleared = safe(h, "clear the view", lambda: h.call("mine", **block["pos"], timeout_seconds=60))  # with the right tool
        if not cleared or not cleared.get("mined"):
            print(f"  bucket at {at}: {block.get('id')} in the way, {str(cleared)[:160]}", flush=True)
            break
    if h.call("player_status").get("main_hand", {}).get("id") != bucket:
        safe(h, "take the bucket", lambda: h.call("equip", item=bucket, slot="main_hand"))
    h.call("look_at", **at)  # always: the walk leaves the player looking along the way
    used = safe(h, "use the bucket", lambda: h.call("use_item"))
    return bool(used)


def water_bucket(h):
    """A bucket of water from the nearest water: to make obsidian of lava, and against fire."""
    tried = []
    # A waterfall nearby fills the results with flowing water, which no bucket takes: many results, and further out.
    # Sources open above first: under a cave's roof a walk ends beside the water, not where it is in sight.
    found = sources(h, "minecraft:water", open_above=True, limit=500, radius=5) or sources(h, "minecraft:water", limit=500, radius=5)
    if not found:
        to_surface(h)  # rivers, lakes and the sea
        found = sources(h, "minecraft:water", open_above=True, limit=500, radius=5) or sources(h, "minecraft:water", limit=500, radius=5)
    for at in found:
        if len(tried) >= 6:
            break
        if any(abs(at["x"] - t["x"]) + abs(at["z"] - t["z"]) < 12 for t in tried):
            continue  # the same pool: the way there is shut as it was
        tried.append(at)
        if carried(h, "minecraft:water_bucket"):
            break
        bucket_at(h, at, "minecraft:bucket")
    if not carried(h, "minecraft:water_bucket"):
        print(f"  water: tried {tried} of {len(found)}", flush=True)
    return carried(h, "minecraft:water_bucket") > 0


AIR = ("minecraft:air", "minecraft:cave_air")
SIDES = ((1, 0), (-1, 0), (0, 1), (0, -1))


BUCKETS = ("minecraft:bucket", "minecraft:water_bucket", "minecraft:lava_bucket")


def bucket_counts(h):
    return {b.split(":")[1]: carried(h, b) for b in BUCKETS}


def buckets(h):
    return sum(bucket_counts(h).values())


def pit(h):
    """A pit one block deep in the floor two blocks from the player, with solid blocks all round and under it, where a
    bucket of lava stays put: dug, and returned with where the player stands."""
    here = h.call("player_status")["block_position"]
    x, y, z = here["x"], here["y"], here["z"]
    why = []
    for dx, dz in SIDES:
        a = (x + 2 * dx, y - 1, z + 2 * dz)
        near = (x + dx, y, z + dz)  # between the player and the pit: air, for the view
        cells = [a, (a[0], a[1] - 1, a[2])] + [(a[0] + sx, a[1], a[2] + sz) for sx, sz in SIDES] + [(a[0], y, a[2]), near]
        # Nor lava near: the water poured spreads to it and makes a crust over it, and carries the player in.
        around = [[a[0] + i, a[1] + j, a[2] + k] for i in range(-4, 5) for j in (0, 1, 2) for k in range(-4, 5)]
        if any(b.get("id") == "minecraft:lava" for b in h.call("blocks_at", positions=around)["blocks"]):
            why.append("lava near")
            continue
        blocks = h.call("blocks_at", positions=[list(c) for c in cells])["blocks"]
        solid = [b.get("solid") and not b.get("fluid") for b in blocks]
        if not all(solid[:6]) or blocks[6].get("id") not in AIR or blocks[7].get("id") not in AIR:
            why.append("".join("#" if s else "." for s in solid[:6]) + f" {blocks[6].get('id', '?')[10:]} {blocks[7].get('id', '?')[10:]}")
            continue
        dug = safe(h, "dig the pit", lambda: h.call("mine", x=a[0], y=a[1], z=a[2], timeout_seconds=60))
        if dug and dug.get("mined"):
            return {"x": a[0], "y": a[1], "z": a[2]}, here
        why.append(f"not dug: {str(dug)[:80]}")
    print(f"  no pit beside {here}: {why}", flush=True)
    return None, here


def lava_bucket(h):
    """A bucket of lava from the nearest pool, taken from its shore."""
    if not carried(h, "minecraft:bucket"):
        print(f"  lava: no empty bucket, {bucket_counts(h)}", flush=True)
        return False
    # Any source in reach from where the player can stand, not only those at the edge: that is for pouring water.
    lava = sources(h, "minecraft:lava", open_above=True, limit=200)
    print(f"  lava: {len(lava)} sources open above, nearest {lava[:1]}", flush=True)
    for at in lava[:6]:
        used = bucket_at(h, at, "minecraft:bucket", clear="dry")
        out_of_lava(h, h.call("player_status")["block_position"])
        if h.call("wait_until", condition="item", item="minecraft:lava_bucket", count=1, timeout_seconds=3)["met"]:  # the server may be late
            return True
        look = h.call("look_at", **at)["target"]  # what the bucket met instead
        print(f"  lava at {at}: not taken (bucket used: {used}), in view {str(look.get('block'))[:160]}, eye {look.get('eye')}", flush=True)
    return False


def obsidian(h, want=10):
    """Obsidian for a portal, one block at a time where nothing goes wrong: lava carried in a bucket to a pit in the
    rock, water poured over it and taken back, and the obsidian mined with nothing but rock under it. Two buckets: a
    second is made of the iron kept. Else water on the lava pools themselves."""
    if buckets(h) < 2 and carried(h, "minecraft:iron_ingot") >= 3:
        safe(h, "second bucket", lambda: craft_at_table(h, "minecraft:bucket"))
    print(f"  obsidian: buckets {bucket_counts(h)}, iron {carried(h, 'minecraft:iron_ingot')}", flush=True)
    if buckets(h) < 2:
        return obsidian_from_pools(h, want)
    spot, stand, misses = None, None, 0
    for step in range(want * 4):
        if carried(h, "minecraft:obsidian") >= want:
            break
        look_after(h)
        print(f"  obsidian {carried(h, 'minecraft:obsidian')}: buckets {bucket_counts(h)}", flush=True)
        if not carried(h, "minecraft:water_bucket") and not water_bucket(h):
            print("  obsidian: no water for the bucket", flush=True)
            explore(h, step)
            continue
        if not carried(h, "minecraft:lava_bucket") and not lava_bucket(h):
            print("  obsidian: no lava for the bucket", flush=True)
            explore(h, step)
            spot = None
            continue
        if spot is None:
            spot, stand = pit(h)
            if spot is None:  # no rock all round here, or lava near: away from the lava, further each time, and again
                misses += 1
                go(h, "away from the lava", **away_from_lava(h, stand, 6 + 4 * misses), range=2, timeout_seconds=120)
                continue
        # Also just after the pit is dug: mine walks to the block and picks up what it drops.
        go(h, "back to the pit", **stand, range=1, timeout_seconds=120)
        above = {"x": spot["x"], "y": spot["y"] + 1, "z": spot["z"]}
        lava = safe(h, "lava into the pit", lambda: h.call("place_block", item="minecraft:lava_bucket", **spot))
        if carried(h, "minecraft:lava_bucket"):
            print(f"  lava into the pit at {spot}: {str(lava)[:300]}", flush=True)
            spot = None
            continue
        # Over the lava; or, in an open cave where nothing is beside that to place it against, on the floor between the
        # player and the pit, from where it flows in.
        near = {"x": (stand["x"] + spot["x"]) // 2, "y": stand["y"], "z": (stand["z"] + spot["z"]) // 2}
        for water_at in (above, near):
            water = safe(h, "water over the lava", lambda: h.call("place_block", item="minecraft:water_bucket", **water_at))
            if not carried(h, "minecraft:water_bucket"):
                break
        if carried(h, "minecraft:water_bucket"):
            print(f"  water over the lava at {above}: {str(water)[:300]}", flush=True)
            spot = None  # this pit keeps its lava: a new one
            continue
        h.ticks(20)
        # The water back, from where the player stands: bucket_at would clear the view of the obsidian under it.
        water_back(h, water_at, stand)
        made = h.call("blocks_at", positions=[[spot["x"], spot["y"], spot["z"]]])["blocks"][0].get("id")
        if made != "minecraft:obsidian":
            print(f"  the pit at {spot} holds {made}", flush=True)
            continue
        got = safe(h, "mine obsidian", lambda: h.call("mine", **spot, timeout_seconds=120))
        if not got or not got.get("mined"):
            print(f"  mine obsidian at {spot}: {str(got)[:200]}", flush=True)
    return carried(h, "minecraft:obsidian")


def away_from_lava(h, here, distance):
    """A place the distance off, straight away from the middle of the lava near: a pool is often wider than a few blocks."""
    lava = h.call("find_blocks", block="minecraft:lava", radius_chunks=1, limit=64)["results"]
    near = [b for b in lava if abs(b["x"] - here["x"]) + abs(b["z"] - here["z"]) <= 16]
    if not near:
        return {"x": here["x"] + distance, "z": here["z"]}
    mx, mz = sum(b["x"] for b in near) / len(near), sum(b["z"] for b in near) / len(near)
    dx, dz = here["x"] - mx, here["z"] - mz
    length = (dx * dx + dz * dz) ** 0.5 or 1.0
    return {"x": round(here["x"] + dx / length * distance), "z": round(here["z"] + dz / length * distance)}


def water_back(h, at, stand):
    """The water poured at a place taken back in the bucket, tried a few times, the later ones from where the player
    stood to pour it (the water may have carried the player off): left there, it is lost, and it floods the floor."""
    for tries in range(3):
        if carried(h, "minecraft:water_bucket"):
            return True
        if not carried(h, "minecraft:bucket"):
            break
        if tries:
            go(h, "back to the pit", **stand, range=1, timeout_seconds=60)
        h.attempt("equip", item="minecraft:bucket", slot="main_hand")  # refused if it is held already
        look = h.call("look_at", **at)["target"]
        back = h.attempt("use_item")
        if h.call("wait_until", condition="item", item="minecraft:water_bucket", count=1, timeout_seconds=3)["met"]:
            return True
        there = h.call("blocks_at", positions=[[at["x"], at["y"], at["z"]]])["blocks"][0]
        print(f"  water back at {at}: {str(back)[:160]}; there {there.get('id')} {there.get('properties')},"
              f" in view {str(look.get('block'))[:120]}, eye {look.get('eye')}", flush=True)
        h.ticks(10)
    return carried(h, "minecraft:water_bucket") > 0


def obsidian_from_pools(h, want=10):
    """Obsidian for a portal, as a player gets it with nothing given: water poured on a lava pool turns the top of it to
    obsidian, the water is taken back, and the obsidian mined with the diamond pickaxe. Then the next pool."""
    for _ in range(12):
        if carried(h, "minecraft:obsidian") >= want:
            break
        look_after(h)
        if not carried(h, "minecraft:water_bucket") and not water_bucket(h):
            print("  obsidian: no water for the bucket", flush=True)
            explore(h, _)
            continue
        lava = shore(h, sources(h, "minecraft:lava", open_above=True, limit=200))
        if not lava:
            explore(h, _)
            continue
        above = None
        for pool in lava:
            at = {"x": pool["x"], "y": pool["y"] + 1, "z": pool["z"]}
            go(h, "to the lava", **at, range=3, timeout_seconds=300)
            poured = safe(h, "pour water", lambda: h.call("place_block", item="minecraft:water_bucket", **at))
            print(f"  pour water on lava at {pool}: {str(poured)[:500]}", flush=True)
            # The water turns the lava to obsidian at once, so the block is often not seen as water: an empty bucket says it.
            if poured and (poured.get("confirmed") or not carried(h, "minecraft:water_bucket")):
                above = at
                break
        if above is None:
            explore(h, _)
            continue
        h.ticks(40)  # the water spreads over the pool
        if carried(h, "minecraft:bucket"):
            bucket_at(h, above, "minecraft:bucket")  # the water back, where it was poured
        made = h.call("find_blocks", block="minecraft:obsidian", radius_chunks=1, limit=16)["results"]
        # Not one with lava under it: a pool is often two deep, and the hole lets the lava up, or the player down into it.
        below = h.call("blocks_at", positions=[[b["x"], b["y"] - 1, b["z"]] for b in made])["blocks"] if made else []
        spot = h.call("player_status")["block_position"]
        for b, under in zip(made, below):
            if carried(h, "minecraft:obsidian") >= want:
                break
            if under.get("id") == "minecraft:lava":
                continue
            out_of_lava(h, spot)
            spot = h.call("player_status")["block_position"]  # dry land: where to go back to from a misstep
            got = safe(h, "mine obsidian", lambda: h.call("mine", x=b["x"], y=b["y"], z=b["z"], dig=True, timeout_seconds=120))
            if got is None or not got.get("mined"):
                print(f"  mine obsidian at {b}: {str(got)[:200]}", flush=True)
                out_of_lava(h, spot)
                if got and "damage" in got.get("stopped", ""):
                    stages.recover(h, got)
    return carried(h, "minecraft:obsidian")


def out_of_lava(h, spot):
    """In lava or on fire, by a misstep beside a pool: travel with defend swims out, back to where the player last stood
    on dry land."""
    status = h.call("player_status")
    if not (status["flags"].get("in_lava") or status["flags"].get("on_fire")):
        return
    out = safe(h, "out of the lava", lambda: h.call("travel", **spot, range=1, timeout_seconds=60, **WAY))
    print(f"  out of the lava: {str(out)[:200]}", flush=True)


def portal(h):
    """From a diamond pickaxe to the Nether: obsidian from lava, up to the surface, a portal, lit with the flint and
    steel made with the gear, and through it."""
    pick = carried(h, "minecraft:diamond_pickaxe")
    h.check("there is a diamond pickaxe for the obsidian", pick, h.call("player_inventory"))
    if not pick:
        return
    got = obsidian(h)
    h.check("water on lava makes obsidian, and mine gets ten of it", got >= 10, h.call("player_inventory"))
    golden_boots(h)
    if not carried(h, "minecraft:flint_and_steel"):
        safe(h, "flint and steel", lambda: h.call("craft", recipe="minecraft:flint_and_steel"))
    if carried(h, "minecraft:cobblestone") < 4:
        gather(h, "minecraft:stone", "minecraft:cobblestone", 8, vein=8)
    to_surface(h)
    a_sword(h)
    look_after(h)
    for _ in range(3):
        to_surface(h)  # again, if the first trip up ran out of time (run 83 built at y 35)
        to_shore(h)  # a step off the grass may have been into the water
        try:
            stages.into_the_nether(h)
            return
        except AssertionError as e:  # on a shore every place near has water beside it, or ground goes on air: on, and again
            if "no place for a portal" not in str(e) and "no ground could be placed" not in str(e):
                raise
            print(f"  {e}", flush=True)
        here, wet = h.call("player_status")["block_position"], sources(h, "minecraft:water", limit=64, radius=2)
        if wet:
            away = {k: here[k] + 24 * (1 if here[k] >= wet[0][k] else -1) for k in "xz"}
        else:
            away = {"x": here["x"] + 24, "z": here["z"]}
        status = h.call("player_status")
        if status["flags"].get("underwater"):
            print(f"  under water before going inland: air {status.get('air')}", flush=True)
            where(h)
        go(h, "inland", **away, range=4, timeout_seconds=300)
    raise AssertionError("no place for a portal on three tries")


def a_sword(h):
    """A sword for the blazes, made again if the one from the iron was worn out on the way (runs 75 and 80 reached the
    fortress with none): iron if two ingots are left, else stone. Up here, where there is wood for the stick."""
    if count(h, "_sword"):
        return
    tidy(h)  # room first: with a full inventory the logs for the stick stay on the cursor (run 83)
    for recipe in ("minecraft:iron_sword", "minecraft:stone_sword"):
        if recipe == "minecraft:iron_sword" and carried(h, "minecraft:iron_ingot") < 2:
            continue
        if not carried(h, "minecraft:stick"):
            planks(h, 2)
            safe(h, "sticks", lambda: h.call("craft", recipe="minecraft:stick", crafts=1))
        made = safe(h, recipe, lambda: craft_at_table(h, recipe))
        print(f"  no sword: {recipe} {why(h, made)}", flush=True)
        if count(h, "_sword"):
            return


def golden_boots(h):
    """Gold boots for the Nether, made down here where gold ore is: piglins leave a player alone who wears gold."""
    if carried(h, "minecraft:golden_boots"):
        return
    have = carried(h, "minecraft:gold_ingot")
    if have < 4:
        got = min(gather(h, "#minecraft:gold_ores", "minecraft:raw_gold", 4 - have, vein=8, tries=16), 4 - have)
        tidy(h)  # room for the ingots: with none, smelt stops at once
        smelted = use_placed(h, "minecraft:furnace", lambda: h.call("smelt", item="minecraft:raw_gold", count=got, timeout_seconds=got * 11 + 60)) if got else None
        print(f"  gold: {got} raw, smelted {why(h, smelted)}", flush=True)
    boots = safe(h, "golden boots", lambda: craft_at_table(h, "minecraft:golden_boots")) if carried(h, "minecraft:gold_ingot") >= 4 else None
    print(f"  golden boots: {why(h, boots)}", flush=True)


def blazes(h):
    """From the portal into the Nether to blaze rods, with what was made on the way: gold boots on against the piglins,
    to the nearest fortress, onto a blaze spawner's platform, and the blazes fought with the sword (or a bow, if one was
    made) until there are rods for the eyes of ender."""
    there = h.call("world_info")["dimension"] == "minecraft:the_nether"
    h.check("the player is in the Nether", there, h.call("player_status")["block_position"])
    if not there:
        return
    if carried(h, "minecraft:golden_boots"):
        worn = safe(h, "golden boots on", lambda: h.call("equip", item="minecraft:golden_boots"))
        print(f"  golden boots on: {str(worn)[:200]}", flush=True)
    # Blocks to wall in with among the blazes, and to bridge with on the way: gathered by the portal, where it is
    # quiet, not among the fortress's monsters (a skeleton shot a player digging netherrack there at half health).
    walls = lambda: carried(h, "minecraft:netherrack") + carried(h, "minecraft:cobblestone")
    if walls() < 96:
        gather(h, "minecraft:netherrack", "minecraft:netherrack", 96 - carried(h, "minecraft:cobblestone"), vein=16, tries=8)
    if not stages.to_fortress(h)[-1]["confirmed"]:
        return  # nowhere near a spawner: its search would only fail again
    look_after(h)
    if walls() < 64 and h.call("player_status")["health"] >= 16:  # a pillar onto the platform takes a dozen (run 82)
        gather(h, "minecraft:netherrack", "minecraft:netherrack", 64 - carried(h, "minecraft:cobblestone"), vein=16, tries=8)
    inventory = h.call("player_inventory")
    weapons = [s["id"] for s in inventory["hotbar"] + inventory["main"] if s.get("id", "").endswith(("_sword", "_axe", "bow"))]
    print(f"  walls: netherrack {carried(h, 'minecraft:netherrack')}, cobblestone {carried(h, 'minecraft:cobblestone')}; weapons {weapons}", flush=True)
    if stages.to_spawner(h):
        fights = stages.blaze_fight(h, 6, rounds=120)
        print(f"  blaze rods: {carried(h, 'minecraft:blaze_rod')}", flush=True)
    else:
        fights = []
    h.check("the sword kills blazes, and collect_drops picks up blaze rods", carried(h, "minecraft:blaze_rod") >= 1, fights[-3:])


def scout(h):
    """What a world's spawn is like, to choose a seed for the whole game: the biome, and the animals, trees and stone near."""
    status = h.call("player_status")
    near = h.call("nearby_entities", radius=96)["items"]
    animals = {}
    for e in near:
        if e.get("type") in MEAT:
            animals[e["type"]] = animals.get(e["type"], 0) + 1
    logs = h.call("find_blocks", block="#minecraft:logs", radius_chunks=4, limit=1)
    stone = h.call("find_blocks", block="minecraft:stone", radius_chunks=3, limit=1)["results"]
    iron = h.call("find_blocks", block="#minecraft:iron_ores", radius_chunks=6, limit=1)
    print(f"  scout: biome {status.get('biome')} at {status['block_position']}; animals {animals}; logs {logs['total_found']}"
          f" (nearest {logs['results'][0]['distance'] if logs['results'] else None}); stone {stone[0]['distance'] if stone else None};"
          f" iron ores {iron['total_found']}; monsters {len(monsters(h, 64))}", flush=True)


def obsidian_stage(h):
    """The portal step by itself, prepared with what diamonds leaves: gear, a diamond pickaxe, a bucket, a flint and
    steel and wood; down by stairs, then as in the whole game."""
    stages.prepare(h, *stages.IRON_GEAR, "minecraft:diamond_pickaxe", "minecraft:iron_pickaxe", "minecraft:bucket", "minecraft:flint_and_steel",
                   "minecraft:oak_log 6", surface=True)
    for way in ("north", "east", "south", "west"):
        if h.call("player_status")["block_position"]["y"] <= -20:
            break
        safe(h, "tunnel", lambda: h.call("tunnel", slope="down", direction=way, to_y=-40, length=64, timeout_seconds=600, **DIG))
    portal(h)


# The whole game with nothing given, after the stages first_tools and iron_tools; and a look at a seed's spawn. Not run
# unless named. Seed 2 for these (--seed 2): a forest with animals at the spawn. On 12345, a dark forest on a mountain,
# the player starves or is killed while looking for food.
STAGES = {"gear_up": gear_up, "diamonds": diamonds, "portal": portal, "obsidian": obsidian_stage, "blazes": blazes, "scout": scout}
STAGES.update(probe.STAGES)
