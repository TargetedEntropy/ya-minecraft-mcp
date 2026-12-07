"""The player's gear and last death."""


def run(h):
    x, y, z = h.area()
    gear(h, x, y, z)
    death(h, x, y, z)


def gear(h, x, y, z):
    h.do("give @s minecraft:diamond_pickaxe[damage=1500]", "give @s minecraft:wooden_pickaxe", "give @s minecraft:iron_shovel",
         "give @s minecraft:diamond_sword", "item replace entity @s armor.head with minecraft:iron_helmet",
         f"setblock {x + 2} {y} {z} minecraft:clay")
    h.has(**{"minecraft:diamond_pickaxe": 1, "minecraft:wooden_pickaxe": 1, "minecraft:iron_shovel": 1, "minecraft:diamond_sword": 1})
    h.until("the helmet", lambda: h.call("gear_check")["armor"]["points"] == 2)

    g = h.call("gear_check", block="minecraft:obsidian")
    best = g["for_block"]["best"]
    h.check("gear_check picks the diamond pickaxe for obsidian, then the wooden one, and not the shovel",
            [b["item"] for b in best] == ["minecraft:diamond_pickaxe", "minecraft:wooden_pickaxe"]
            and best[0]["gets_drops"] and not best[1]["gets_drops"] and g["for_block"]["needs_correct_tool"], g["for_block"])
    h.check("gear_check warns about the worn pickaxe only",
            len(g["warnings"]) == 1 and "61 of 1561" in g["warnings"][0], g["warnings"])
    sword = next((i for i in g["items"] if i["id"] == "minecraft:diamond_sword"), {})
    h.check("gear_check gives the sword's attack damage and speed",
            sword.get("attack_damage") == 7 and sword.get("attack_speed") == 1.6, sword)
    h.check("gear_check lists the empty armor slots", sorted(g["armor"]["empty_slots"]) == ["chest", "feet", "legs"], g["armor"])

    clay = h.call("gear_check", x=x + 2, y=y, z=z)["for_block"]
    h.check("gear_check picks the shovel for a clay block in the world",
            clay["block"] == "minecraft:clay" and clay["best"][0]["item"] == "minecraft:iron_shovel", clay)
    h.refuses("gear_check", "Unknown block", block="minecraft:no_such_block")
    h.refuses("gear_check", "not both", block="minecraft:dirt", x=x + 2, y=y, z=z)


def death(h, x, y, z):
    h.do("give @s minecraft:cobblestone 5", "kill @s")
    h.until("the player is dead", lambda: h.call("player_status")["health"] <= 0)
    h.call("interact", action="respawn")
    h.until("the player is alive", lambda: h.call("player_status")["health"] > 0)
    h.until("the game is not paused", lambda: h.call("move", keys=["sneak"], ticks=1))
    h.do(f"tp @s {x} {y} {z + 4} 0 0")
    h.until("the player is back", lambda: h.call("player_status")["block_position"] == {"x": x, "y": y, "z": z + 4})
    # After respawning far away, the client gets this place's chunks again; death_info rightly says "not loaded" until then.
    h.until("the place is loaded again", lambda: h.call("block_at", x=x, y=y - 1, z=z)["id"] == "minecraft:grass_block", timeout=60)

    last = {}

    def with_drops():
        last["death_info"] = info = h.call("death_info")
        return info if info.get("nearby", {}).get("items", 0) >= 5 else None

    try:
        info = h.until("death_info sees the dropped items", with_drops)
    except TimeoutError as e:  # say what it saw, and where the player is: the cause of this rare timeout is not known yet
        raise TimeoutError(f"{e}; last death_info: {last.get('death_info')}; player: {h.call('player_status')}") from None
    h.check("death_info gives the place, the way there and when",
            info["died"] and info["pos"] == {"x": x, "y": y, "z": z} and info["same_dimension"]
            and info["direction"] == "north" and 3 <= info["distance"] <= 5 and "seconds_ago" in info, info)
    h.check("death_info lists the dropped cobblestone",
            any(s["id"] == "minecraft:cobblestone" for s in info["nearby"]["stacks"]), info["nearby"])
    h.do("kill @e[type=item,distance=..20]", "kill @e[type=experience_orb,distance=..20]")
