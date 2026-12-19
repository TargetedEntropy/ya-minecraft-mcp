"""Places the stages build on, found near the player and made ready."""
from basics import solid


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
                # Nor water or lava beside it: a block mined there lets it in on the player.
                around = [[x + i, y + up, z + side] for i in range(-1, 5) for up in range(-1, 6) for side in (-1, 0, 1)]
                if any(b.get("id") in ("minecraft:water", "minecraft:lava") for b in h.call("blocks_at", positions=around)["blocks"]):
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
        if solid(b):  # it may be gone already: leaves decay, sand falls, mining one breaks what stood on it
            h.attempt("mine", collect=False, dig=True, **b["pos"])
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


def relit(h, x, y, z):
    """The portal lit again if it went out (a block of the frame dug or burnt, water or lava flowing in): what the frame
    and its inside are is printed then."""
    if h.call("block_at", x=x + 1, y=y + 1, z=z)["id"] == "minecraft:nether_portal":
        return
    rows = [" ".join(h.call("block_at", x=bx, y=by, z=z)["id"][10:] for bx in range(x, x + 4)) for by in range(y + 4, y - 1, -1)]
    print(f"  the portal went out: {rows}", flush=True)
    h.call("equip", item="minecraft:flint_and_steel", slot="main_hand")
    h.call("go_to", x=x + 1, y=y + 1, z=z + (2 if z < h.call("player_status")["block_position"]["z"] else -2), range=2)
    lit = h.attempt("interact", action="use_on_block", x=x + 1, y=y, z=z, face="up")
    print(f"  lit again: {h.call('block_at', x=x + 1, y=y + 1, z=z)['id']}, {str(lit)[:120]}", flush=True)
