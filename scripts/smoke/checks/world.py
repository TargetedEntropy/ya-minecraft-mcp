"""Seeing and changing the world."""
import threading
import time


def run(h):
    x, y, z = h.area()
    looking(h, x, y, z)
    acting(h, x, y, z)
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
    h.works("screen_widgets", "widgets")
    h.works("widget_click", "handled", index="0")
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
