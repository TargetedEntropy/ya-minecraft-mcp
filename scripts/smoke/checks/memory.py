"""What is remembered about the world."""


def run(h):
    x, y, z = h.area()
    h.works("waypoint_set", "replaced", name="smoke", note="a test")
    h.works("waypoints", "smoke", query="a test")
    h.works("waypoint_remove", "removed", name="smoke")
    h.refuses("waypoint_remove", "No waypoint", name="smoke")
    double_chest(h, x, y, z)
    craft_from_storage(h, x, y, z)


def double_chest(h, x, y, z):
    """A double chest, opened by each of its halves, is remembered as one container."""
    h.works("containers_forget", "forgot")
    h.do(f'setblock {x - 1} {y} {z + 2} minecraft:chest[facing=north,type=right]{{Items:[{{Slot:0b,id:"minecraft:diamond",count:7}}]}}',
         f"setblock {x - 2} {y} {z + 2} minecraft:chest[facing=north,type=left]")
    opened = h.call("interact", action="use_on_block", x=x - 1, y=y, z=z + 2)
    h.check("interact confirms that a chest opened", opened["confirmed"], opened)
    seq = h.call("events_since", limit=1)["latest"]
    h.close()
    h.works("wait_for_event", '"matched": true', types=["screen_close"], since=seq, timeout_seconds=5)
    h.open_block(x - 2, y, z + 2)
    h.close()
    found = h.call("find_item", item="minecraft:diamond")
    h.check("find_item finds a double chest once", found["containers_known"] == 1
            and found["items"][0]["items"] == {"minecraft:diamond": 7}, found)
    h.works("containers_forget", "forgot 1 ")


def craft_from_storage(h, x, y, z):
    """craft_plan takes planks from the nearest chest first, and the rest from a farther one."""
    h.works("containers_forget", "forgot")
    near, far = (x + 3, y, z + 2), (x + 8, y, z + 2)
    for (cx, cy, cz), n in ((near, 5), (far, 64)):
        h.do(f'setblock {cx} {cy} {cz} minecraft:chest[facing=north]{{Items:[{{Slot:0b,id:"minecraft:oak_planks",count:{n}}}]}}',
             f"tp @s {cx} {cy} {cz - 2} 0 0")
        h.until("the player is by the chest", lambda: h.call("player_status")["block_position"] == {"x": cx, "y": cy, "z": cz - 2})
        h.open_block(cx, cy, cz)
        h.close()
    h.do(f"tp @s {x} {y} {z} 0 0")
    h.until("the player is back", lambda: h.call("player_status")["block_position"] == {"x": x, "y": y, "z": z})
    h.until("both chests are remembered", lambda: h.call("find_item", item="minecraft:oak_planks")["containers_known"] == 2)
    plan = h.call("craft_plan", item="minecraft:chest", use_inventory=False, use_storage=True)
    fetch = plan.get("storage", {}).get("fetch", [])
    h.check("craft_plan uses planks from containers", plan["complete"] and plan.get("from_storage") == {"minecraft:oak_planks": 8}, plan)
    h.check("craft_plan says to take 5 from the near chest and 3 from the far one",
            [(f["pos"], f["take"]) for f in fetch] == [({"x": near[0], "y": y, "z": z + 2}, {"minecraft:oak_planks": 5}),
                                                       ({"x": far[0], "y": y, "z": z + 2}, {"minecraft:oak_planks": 3})], fetch)
    plain = h.call("craft_plan", item="minecraft:chest", use_inventory=False)
    h.check("craft_plan leaves containers out unless asked", "storage" not in plain and plain["missing"], plain)
    h.do(f"setblock {near[0]} {y} {z + 2} minecraft:air", f"setblock {far[0]} {y} {z + 2} minecraft:air")
    h.works("containers_forget", "forgot 2 ")
