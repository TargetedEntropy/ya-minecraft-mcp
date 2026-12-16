"""Tasks that take many ticks. Each starts in a new area."""
import threading


def run(h):
    walking(h)
    moving_items(h)
    restocking(h)
    crafting(h)


def walking(h):
    """On a platform in the sky, with a door in a wall and a step up."""
    x, _, z = h.area()
    y = 100
    h.do(f"fill {x} {y - 1} {z - 1} {x + 8} {y - 1} {z + 1} minecraft:stone",
         f"fill {x + 3} {y} {z - 1} {x + 3} {y + 2} {z + 1} minecraft:stone",
         f"setblock {x + 3} {y} {z} minecraft:oak_door[facing=east,half=lower]",
         f"setblock {x + 3} {y + 1} {z} minecraft:oak_door[facing=east,half=upper]",
         f"fill {x + 6} {y} {z - 1} {x + 8} {y} {z + 1} minecraft:stone")
    goal = {"x": x + 8, "y": y + 1, "z": z}

    def place():
        h.do("effect clear @s")
        h.tp(x, y, z, "the player stands at the start")
        h.ticks(12)  # past the end of a hit's effects, and on the ground

    place()
    walked = h.call("go_to", **goal)
    h.check("go_to opens a door, steps up and arrives", walked["confirmed"], walked)
    h.refuses("go_to", "no way there on foot", x=x + 12, y=y, z=z)

    def stops(reason, interrupt, when=""):
        place()
        result = {}
        task = threading.Thread(target=lambda: result.update(h.call("go_to", **goal)))
        task.start()
        h.until("the player is walking", lambda: h.call("player_status")["position"]["x"] > x + 1.2)
        interrupt()
        task.join()
        h.check(f"go_to stops: {reason}{when}", reason in result.get("stopped", "") and not result["confirmed"], result)

    stops("looked around", lambda: h.call("look_at", yaw=90, pitch=0))
    stops("took damage", lambda: h.call("run_command", command="damage @s 1"))
    # Absorption is added in the same tick, so the player's health never gets lower.
    stops("took damage", lambda: h.call("run_command", command="function yamcsmoke:hidden_hit"), when=", even if healed at once")


def moving_items(h):
    x, y, z = h.area()
    h.do(f"setblock {x + 1} {y} {z + 1} minecraft:chest", "give @s minecraft:cobblestone 100")
    h.has(**{"minecraft:cobblestone": 100})
    h.refuses("transfer_items", "No container is open", item="minecraft:cobblestone", count=1, to="container")
    h.open_block(x + 1, y, z + 1)
    for count, to, moved in ((70, "container", 70), (5, "inventory", 5), (50, "container", 35)):
        result = h.call("transfer_items", item="minecraft:cobblestone", count=count, to=to)
        h.check(f"transfer_items moves {moved} of {count} to {to}", (result["moved"], result["confirmed"]) == (moved, moved == count)
                and "still_held" not in result, result)
    h.close()

    # A furnace burns coal as it arrives, but must not be given more for that.
    h.do("clear @s", f"setblock {x - 1} {y} {z + 1} minecraft:furnace",
         f"item replace block {x - 1} {y} {z + 1} container.0 with minecraft:raw_iron 8", "give @s minecraft:coal 10")
    h.has(**{"minecraft:coal": 10})
    h.open_block(x - 1, y, z + 1)
    result = h.call("transfer_items", item="minecraft:coal", count=5, to="container")
    h.check("transfer_items does not replace what a furnace burns",
            (result["moved"], result.get("taken_from_source"), result["confirmed"]) == (4, 5, True), result)
    h.close()


def restocking(h):
    x, y, z = h.area()
    h.do(f'setblock {x + 1} {y} {z + 1} minecraft:chest{{Items:[{{Slot:0b,id:"minecraft:torch",count:64}},{{Slot:1b,id:"minecraft:bread",count:3}}]}}',
         "give @s minecraft:torch 5", "give @s minecraft:bread 40")
    h.has(**{"minecraft:torch": 5, "minecraft:bread": 40})
    h.refuses("restock", "overlaps", keep=["minecraft:torch=1", "minecraft:torch=2"])
    h.refuses("restock", "No container is open", keep=["minecraft:torch=32"])
    h.open_block(x + 1, y, z + 1)
    result = h.call("restock", keep=["minecraft:torch=32", "minecraft:bread=16", "minecraft:arrow=8"], put_away=True)
    items = {i["item"]: i for i in result.get("items", [])}
    h.check("restock takes torches, puts bread away and says what is short",
            result["confirmed"] and items["minecraft:torch"]["now"] == 32 and items["minecraft:bread"]["now"] == 16
            and items["minecraft:arrow"]["short"] == 8, result)
    again = h.call("restock", keep=["minecraft:torch=32"])
    h.check("restock moves nothing when the amounts are right", again["confirmed"] and "Nothing" in again.get("note", ""), again)
    h.close()


def crafting(h):
    x, y, z = h.area()
    h.do(f"setblock {x + 1} {y} {z + 1} minecraft:crafting_table", *["give @s minecraft:milk_bucket"] * 6,
         "give @s minecraft:sugar 4", "give @s minecraft:egg 2", "give @s minecraft:wheat 7", "give @s minecraft:oak_log 4")
    h.has(**{"minecraft:milk_bucket": 6, "minecraft:oak_log": 4})

    def nothing_left(result):
        return "left_in_grid" not in result and "still_held" not in result

    def makes(recipe, crafts, made):
        result = h.call("craft", recipe=recipe, crafts=crafts)
        h.check(f"craft makes {made} with {recipe}", (result["made"], result["crafts_done"], result["confirmed"]) == (made, crafts, True)
                and nothing_left(result), result)

    # Something left on the cursor, as an interrupted click leaves it: put down first, not refused.
    inventory = h.call("player_inventory")
    sugar = next(s["slot"] for s in inventory["hotbar"] + inventory["main"] if s.get("id") == "minecraft:sugar")
    h.call("container_click", slot=36 + sugar if sugar < 9 else sugar, button=0, click_type="pickup")
    makes("minecraft:oak_planks", 2, 8)
    h.check("craft first puts down what the cursor held",
            h.call("wait_until", condition="item", item="minecraft:sugar", count=4, timeout_seconds=5)["met"])
    # Something an earlier craft left in the 2x2 grid, which stays filled while no screen is open: put away first.
    inventory = h.call("player_inventory")
    sugar = next(s["slot"] for s in inventory["hotbar"] + inventory["main"] if s.get("id") == "minecraft:sugar")
    h.call("container_click", slot=36 + sugar if sugar < 9 else sugar, button=0, click_type="pickup")
    h.call("container_click", slot=1, button=0, click_type="pickup")
    result = h.call("craft", recipe="minecraft:oak_planks")
    h.check("craft first puts away what the grid held", result["confirmed"] and result.get("cleared_grid_first") and nothing_left(result)
            and h.call("wait_until", condition="item", item="minecraft:sugar", count=4, timeout_seconds=5)["met"], result)
    h.refuses("craft", "does not fit", recipe="minecraft:cake")
    h.open_block(x + 1, y, z + 1)
    makes("minecraft:cake", 2, 2)
    result = h.call("craft", recipe="minecraft:cake")
    h.check("craft stops without ingredients and empties the grid",
            result["crafts_done"] == 0 and not result["confirmed"] and nothing_left(result), result)
    h.close()
    h.check("craft keeps the empty buckets", "'minecraft:bucket'" in str(h.call("player_inventory")))
