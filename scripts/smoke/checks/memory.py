"""What is remembered about the world."""


def run(h):
    x, y, z = h.area()
    h.works("waypoint_set", "replaced", name="smoke", note="a test")
    h.works("waypoints", "smoke", query="a test")
    h.works("waypoint_remove", "removed", name="smoke")
    h.refuses("waypoint_remove", "No waypoint", name="smoke")
    double_chest(h, x, y, z)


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
