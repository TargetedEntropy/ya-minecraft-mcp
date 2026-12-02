"""Seeing and changing the world."""
import json
import threading
import time


def run(h):
    x, y, z = h.area()
    looking(h, x, y, z)
    acting(h, x, y, z)
    sneaking(h, x, y, z)
    reading_the_server(h, x, y, z)
    regions(h, x, y, z)
    watching(h, x, y, z)


def looking(h, x, y, z):
    h.works("player_status", "health")
    h.works("player_inventory")
    h.works("world_info")
    h.works("send_chat", message="smoke test chat")
    h.until("the chat message", lambda: "smoke test chat" in str(h.call("chat_history", limit=10)))
    h.works("chat_history", "smoke test chat", limit=10)
    h.works("events_since", "join_world", since=0, limit=1000)
    h.works("run_command", command="time set day")
    h.works("block_at", "minecraft:grass_block", x=x, y=y - 1, z=z)
    h.works("scan_area", "minecraft:grass_block", radius=3)
    h.works("nearby_entities", radius=32)
    h.works("look_target")
    h.works("hud")
    h.works("fishing_status", "holding_rod")
    h.works("highlight", "marker_id", x=x, y=y, z=z, label="smoke")
    h.works("screenshot")
    h.works("screenshot", "distance_from_player", max_width=320, dy=6, pitch=60)
    h.works("screenshot", "distance_from_player", max_width=320, yaw=180)
    h.works("clear_highlights")
    h.works("screenshot_save_baseline", "baseline_saved", max_width=320, hide_hud=True, name="smoke")
    h.works("screenshot", "differing_pixels", max_width=320, hide_hud=True, compare_baseline="smoke")
    h.works("look_at", yaw=0, pitch=0)
    h.works("select_slot", slot=1)
    h.works("spawn_check", "max_block_light_for_spawning")
    h.works("open_inventory")
    h.until("the inventory screen", lambda: h.call("wait_until", condition="screen", screen="Inventory", timeout_seconds=1)["met"])
    clicking(h)
    h.works("close_screen")


def acting(h, x, y, z):
    h.do(f"setblock {x} {y} {z + 2} minecraft:dirt")
    mined = h.call("mine_block", x=x, y=y, z=z + 2)
    h.check("mine_block is confirmed", mined["confirmed"], mined)
    h.works("interact", "input_sent", action="swap_hands")
    # Only the durability of the held item changes: its name and count stay the same.
    h.do(f"setblock {x + 1} {y - 1} {z + 1} minecraft:dirt", "item replace entity @s weapon.mainhand with minecraft:iron_hoe")
    h.has(**{"minecraft:iron_hoe": 1})
    used = h.call("interact", action="use_on_block", x=x + 1, y=y - 1, z=z + 1, face="up")
    h.check("interact sees a change in durability only", "note" in used.get("changes", {}).get("main_hand", {}), used)


def clicking(h):
    """With the inventory open. Its first widget is the recipe book button, which opens or closes the book: that adds or
    removes widgets, and moves the button."""
    button = h.call("screen_widgets")["widgets"][0]
    cx, cy = button["x"] + button["width"] / 2, button["y"] + button["height"] / 2
    h.call("mouse_move", x=cx, y=cy)

    def hovered():
        return any(w.get("hovered") and w["index"] == button["index"] for w in h.call("screen_widgets")["widgets"])

    h.check("mouse_move hovers over a button", h.until("the button is hovered", hovered))
    h.works("mouse_scroll", "handled", x=cx, y=cy, amount=-1)
    clicked = h.call("mouse_click", x=cx, y=cy)
    h.check("mouse_click clicks a button", clicked["handled"] and clicked["confirmed"], clicked)
    h.refuses("mouse_click", "outside the screen", x=-5, y=10)

    again = next(w for w in h.call("screen_widgets")["widgets"] if w["class"] == button["class"])
    clicked = h.call("widget_click", index=again["index"])
    h.check("widget_click clicks a button", clicked["handled"] and clicked["confirmed"], clicked)


def sneaking(h, x, y, z):
    """Sneaking is set to toggle in the test options."""
    def sneaks():
        return h.call("player_status")["flags"]["sneaking"]

    def stopped(what):
        time.sleep(0.5)  # a key that stays on would be on by now
        h.check(f"the player does not sneak after {what}", not sneaks())

    for tool, keys in (("move", {"keys": ["sneak"]}), ("key_press", {"name": "key.sneak"})):
        for ticks in (40, 41):  # a key that flips every tick ends differently after an odd number
            holding = threading.Thread(target=lambda: h.call(tool, ticks=ticks, **keys))
            holding.start()
            h.until("the player sneaks", sneaks)
            seen = []
            for _ in range(10):
                seen.append(sneaks())
                time.sleep(0.05)
            h.check(f"{tool} holds a key that is set to toggle for {ticks} ticks", all(seen), seen)
            holding.join()
            stopped(f"{tool} for {ticks} ticks")

    # A screen that opens while a key is held must not switch it on when it closes, also if the hold ends first.
    holding = threading.Thread(target=lambda: h.call("move", keys=["sneak"], ticks=30))
    holding.start()
    h.until("the player sneaks", sneaks)
    h.call("open_inventory")
    holding.join()
    h.close()
    stopped("closing a screen that opened while sneaking")

    table = {"x": x - 2, "y": y, "z": z}
    h.do(f"setblock {x - 2} {y} {z} minecraft:crafting_table", "item replace entity @s weapon.mainhand with minecraft:stone 8")
    h.has(**{"minecraft:stone": 8})
    placed = h.call("interact", action="use_on_block", face="up", sneak=True, **table)
    h.check("interact with sneak places a block instead of opening a screen", placed.get("sneaking") and "screen" not in placed.get("changes", {})
            and h.call("block_at", x=x - 2, y=y + 1, z=z)["id"] == "minecraft:stone", placed)
    stopped("interact with sneak")
    h.call("move", keys=["sneak"], ticks=80, wait=False)
    h.until("the player sneaks", sneaks)
    h.call("interact", action="use_item", sneak=True)
    h.check("interact with sneak does not stop another hold", sneaks())
    h.until("the other hold ends", lambda: not sneaks())
    stopped("two holds")

    opened = h.call("interact", action="use_on_block", face="east", **table)
    h.check("interact without sneak opens the screen", "screen" in opened.get("changes", {}) and "screen_open" not in opened, opened)
    again = h.call("interact", action="use_on_block", face="east", **table)
    h.check("interact names a screen that was already open", again.get("screen_open") == opened["changes"]["screen"]["after"]
            and "close_screen" in again.get("warning", ""), again)
    h.refuses("interact", "while a screen is open", action="use_on_block", sneak=True, **table)
    h.refuses("interact", "does not apply to respawn", action="respawn", sneak=True)
    h.close()
    stopped("an interact that was refused")


def reading_the_server(h, x, y, z):
    a, b = [x + 2, y, z - 2], [x + 4, y, z - 2]
    h.do(*(f"setblock {p[0]} {p[1]} {p[2]} minecraft:chest" for p in (a, b)),
         f"item replace block {a[0]} {a[1]} {a[2]} container.3 with minecraft:diamond 5",
         f"item replace block {b[0]} {b[1]} {b[2]} container.0 with minecraft:emerald 7")
    far = [x, y, z + 100_000]
    read = h.call("blocks_at", positions=json.dumps([a, b, far]), source="server", include_storage=True, include_nbt=True)
    amounts = [[(s["slot"], s["item"]["id"], s["amount"]) for s in block["storage"]["items"]["slots"]] for block in read["blocks"][:2]]
    h.check("blocks_at reads what several blocks store on the server", "server_tick" in read
            and amounts == [[(3, "minecraft:diamond", 5)], [(0, "minecraft:emerald", 7)]]
            and all("minecraft:" in block["block_entity"]["nbt"] for block in read["blocks"][:2]), read)
    h.check("blocks_at does not load blocks on the server", read["blocks"][2].get("loaded") is False, read["blocks"][2])
    client = h.call("blocks_at", positions=json.dumps([a]))
    h.check("blocks_at reads the client by default", "server_tick" not in client and client["blocks"][0]["id"] == "minecraft:chest", client)
    h.refuses("blocks_at", "needs source=server", positions=json.dumps([a]), include_storage=True)


def regions(h, x, y, z):
    x1, z1, x2, y2, z2 = x + 4, z + 4, x + 5, y + 1, z + 5
    h.do(f"fill {x1} {y} {z1} {x2} {y2} {z2} minecraft:oak_slab[type=double]")
    h.works("region_save", "different_states", name="smoke", x1=x1, y1=y, z1=z1, x2=x2, y2=y2, z2=z2)
    same = h.call("region_compare", name="smoke")
    h.check("an unchanged region is the same", same["same"] and same["compared"] == 8, same)
    h.do(f"setblock {x1} {y} {z1} minecraft:air", f"setblock {x2} {y} {z1} minecraft:oak_slab[type=top]")
    changed = h.call("region_compare", name="smoke")
    h.check("region_compare finds what changed", (changed["missing"], changed["wrong"], changed["extra"]) == (1, 1, 0)
            and changed["items"][0]["x"] == x1, changed)
    materials = h.call("build_materials", name="smoke", use_inventory=False)
    h.check("build_materials counts double slabs twice",
            materials["items"] == [{"item": "minecraft:oak_slab", "needed": 16, "missing": 16}], materials)
    h.refuses("region_save", "Region names", name="../x", radius=1)
    h.refuses("region_compare", "Saved: ", name="nope")


def watching(h, x, y, z):
    h.works("wait_until", '"met": true', condition="screen", screen="none")
    h.works("wait_until", '"met": false', condition="item", item="minecraft:bedrock", count=1, timeout_seconds=1)
    at = {"x": x, "y": y, "z": z + 6}
    h.do(f"setblock {x} {y} {z + 6} minecraft:redstone_lamp")

    def change():
        time.sleep(1.5)  # so that it happens while watching
        h.call("run_command", command=f"setblock {x} {y} {z + 6} minecraft:furnace[lit=true]")

    changing = threading.Thread(target=change)
    changing.start()
    watched = h.call("watch", ticks=80, **at)
    changing.join()
    h.check("watch sees a block change", watched["ticks"] >= 80
            and any(c["value"] == "state.id" and c.get("to") == "minecraft:furnace" for c in watched["changes"]), watched)
    h.works("wait_until", '"met": true', condition="block", block="minecraft:furnace", properties=["lit=true"], timeout_seconds=5, **at)
