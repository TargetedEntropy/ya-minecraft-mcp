"""Probes that replay one part of the whole game on seed 2, where a run failed the same way twice, and say what happened
on the way. Not part of any run unless named."""
import threading
import time

import stages


def lava_watch(h, near, radius=24):
    """Polls the player while a trip runs; returns (the stop event, the records). A record is kept every half second
    within the radius of the place, and a map of the blocks below once the player is within 6 of it."""
    stop, records, mapped = threading.Event(), [], []

    def poll():
        while not stop.is_set():
            try:
                s = h.call("player_status")
            except Exception as e:
                records.append(("error", str(e)[:100]))
                break
            p = s["position"]
            if radius is None or abs(p["x"] - near[0]) <= radius and abs(p["z"] - near[1]) <= radius:
                b = s["block_position"]
                if not s["flags"].get("on_ground") and records and isinstance(records[-1][1], dict) and p["y"] < records[-1][1]["y"] - 0.5:
                    near_now = h.call("nearby_entities", radius=16)["items"]
                    records.append(("falling, near:", [(e.get("type"), e.get("distance")) for e in near_now][:8]))
                under = h.call("blocks_at", positions=[[b["x"], b["y"] - 1, b["z"]], [b["x"], b["y"], b["z"]]])["blocks"]
                records.append((round(time.time(), 1), {k: round(v, 2) for k, v in p.items()}, s["health"],
                                {k: v for k, v in s["flags"].items() if v}, [u.get("id", "?")[10:] for u in under]))
                if not mapped and radius is not None and abs(p["x"] - near[0]) <= 6 and abs(p["z"] - near[1]) <= 6:
                    mapped.append(1)
                    rows = []
                    for dy in (-2, -1, 0):
                        pos = [[b["x"] + dx, b["y"] + dy, b["z"] + dz] for dz in range(-5, 6) for dx in range(-5, 6)]
                        ids = [x.get("id", "?").split(":")[-1] for x in h.call("blocks_at", positions=pos)["blocks"]]
                        codes = {"air": ".", "lava": "L", "netherrack": "#", "cobblestone": "c", "magma_block": "m", "soul_sand": "s", "gravel": "g"}
                        rows.append(f"y{dy:+d} " + " ".join("".join(codes.get(i, i[0]) for i in ids[r * 11:r * 11 + 11]) for r in range(11)))
                    records.append(("map at", b, rows))
            if s["health"] <= 0 or s.get("dead"):
                break
            time.sleep(0.5)

    threading.Thread(target=poll, daemon=True).start()
    return stop, records


def lava_probe(h):
    """Runs 68 and 69 died in the lava sea at 209.5, 31, -153.5 on the way from the portal at 4, 54, -12 to the fortress:
    the same trip from there, with the gear the whole game has then, and every half second near that place printed."""
    stages.prepare(h, *stages.IRON_GEAR, "minecraft:diamond_pickaxe", "minecraft:golden_boots", "minecraft:netherrack 32")
    h.call("equip", item="minecraft:golden_boots")
    h.do("execute in minecraft:the_nether run tp @s 4.5 54 -11.5")
    h.until("the player is in the Nether", lambda: h.call("world_info")["dimension"] == "minecraft:the_nether", timeout=60)
    h.ticks(60)
    stop, records = lava_watch(h, (209.5, -153.5), radius=None)  # the whole way: the place differs
    try:
        stages.to_fortress(h)
    finally:
        stop.set()
        for r in records[-80:]:
            print(f"  probe: {r}", flush=True)
        print(f"  probe: {len(records)} records", flush=True)
        import whole  # here: whole imports this
        whole.where(h)


STAGES = {"lava_probe": lava_probe}
