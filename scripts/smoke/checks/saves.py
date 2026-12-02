"""Leaving the world and opening it again."""


def run(h):
    x, y, z = h.area()
    listed = h.call("world_list")
    world = listed.get("open_now")
    h.check("world_list names the open world, and does not read it", world and all(w["id"] != world for w in listed["worlds"]), listed)
    if not world:
        return  # nothing to open again
    h.refuses("open_world", "already open", id=world)
    h.do(f"setblock {x + 2} {y} {z} minecraft:gold_block")

    h.call("open_inventory")  # the game only pauses with no screen open: save_and_quit closes it first
    left = h.call("save_and_quit")
    h.check("save_and_quit lets chunk loading settle, saves and shows the title screen",
            left["left"] and left["chunk_loading_settled"] and left["screen"].endswith("TitleScreen"), left)
    listed = h.call("world_list")
    h.check("world_list lists the saved world on the title screen",
            "open_now" not in listed and any(w["id"] == world for w in listed["worlds"]), listed)
    h.refuses("save_and_quit", "No world is open")
    h.refuses("open_world", "No world with id", id="yamc-no-such-world")

    opened = h.call("open_world", id=world)
    h.check("open_world opens the world", opened["opened"], opened)
    h.check("the world kept the block", h.until("the block", lambda: h.call("block_at", x=x + 2, y=y, z=z)["id"] == "minecraft:gold_block"))
    h.wait_for_server()  # later groups use the world
