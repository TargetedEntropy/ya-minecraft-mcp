"""For the Nether and the End: shooting, eyes of ender, the dragon, and the enchanting table, anvil and brewing stand."""



def give_book(enchantment):
    """The commands that give an enchanted book: its format changed in 1.21.5, and each version refuses the other's."""
    return (f'give @s minecraft:enchanted_book[stored_enchantments={{levels:{{"minecraft:{enchantment}":3}}}}]',
            f'give @s minecraft:enchanted_book[stored_enchantments={{"minecraft:{enchantment}":3}}]')

WATER_BOTTLE = 'minecraft:potion[potion_contents={potion:"minecraft:water"}]'


def run(h):
    shooting(h)
    throwing_eyes(h)
    enchanting(h)
    combining(h)
    brewing(h)
    the_end(h)


def shooting(h):
    x, y, z = h.area()
    h.do(f"summon minecraft:pig {x} {y} {z + 16} {{NoAI:1b}}")
    pig = h.until("the pig is there", lambda: h.call("nearby_entities", type="minecraft:pig", radius=24)["items"])[0]["entity_id"]
    h.refuses("shoot", "carries no bow", entity_id=pig)
    h.do("give @s minecraft:bow", "give @s minecraft:arrow 8")
    h.has(**{"minecraft:bow": 1, "minecraft:arrow": 8})
    h.refuses("shoot", "Give entity_id, or type, or x, y and z")
    h.refuses("shoot", "There is no minecraft:blaze", type="minecraft:blaze")  # one that never spawns here

    bow = h.call("shoot", entity_id=pig, shots=4)
    h.check("shoot draws a bow, aims above a pig 16 blocks away and hits it",
            bow["confirmed"] and bow["weapon"] == "minecraft:bow" and bow["hits"] >= 1 and bow["arrows_used"] == bow["shots"] <= 4
            and (bow["target_dead"] or bow["hits"] >= 2), bow)

    h.do("kill @e[type=minecraft:pig,distance=..40]", "clear @s", "give @s minecraft:crossbow", "give @s minecraft:arrow 4",
         f"summon minecraft:pig {x + 3} {y} {z + 12} {{NoAI:1b}}")
    h.has(**{"minecraft:crossbow": 1, "minecraft:arrow": 4})
    h.until("another pig is there", lambda: h.call("nearby_entities", type="minecraft:pig", radius=24)["items"])
    crossbow = h.call("shoot", type="minecraft:pig", shots=2)
    h.check("shoot loads a crossbow and hits the nearest pig", crossbow["confirmed"] and crossbow["weapon"] == "minecraft:crossbow"
            and crossbow["hits"] >= 1, crossbow)

    h.do("clear @s", "give @s minecraft:bow", "give @s minecraft:arrow 2", f"setblock {x - 12} {y + 4} {z + 9} minecraft:target")
    h.has(**{"minecraft:bow": 1, "minecraft:arrow": 2})
    h.until("the target block is there", lambda: h.call("block_at", x=x - 12, y=y + 4, z=z + 9)["id"] == "minecraft:target")
    placed = h.call("shoot", x=x - 11.5, y=y + 4.5, z=z + 9.5)
    h.check("shoot shoots one arrow at a position", placed["confirmed"] and placed["shots"] == 1 and placed["arrows_used"] == 1, placed)
    h.until("the arrow is in the target block", lambda: any(
        abs(e["pos"]["x"] - (x - 11.5)) < 1.2 and abs(e["pos"]["y"] - (y + 4.5)) < 1.2 and abs(e["pos"]["z"] - (z + 9.5)) < 1.2
        for e in h.call("nearby_entities", type="minecraft:arrow", radius=24)["items"]))
    h.do("kill @e[type=!minecraft:player,distance=..40]", "clear @s", f"setblock {x - 12} {y + 4} {z + 9} minecraft:air")


def throwing_eyes(h):
    """Two throws, 200 blocks apart, give the place of the stronghold: checked against where the game says it is."""
    x, y, z = h.area()
    h.refuses("eye_throw", "carries no minecraft:ender_eye")
    h.do("give @s minecraft:ender_eye 16")
    h.has(**{"minecraft:ender_eye": 16})
    real = h.call("locate_structure", structure="minecraft:stronghold")["pos"]

    def throw(what):
        """An eye breaks one time in five, and so says nothing about where it went on."""
        result = h.call("eye_throw")
        h.check(f"eye_throw throws an eye and gives its direction ({what})", result["thrown"] and result["confirmed"] and "direction" in result
                and (result["broke"] or result["eyes_left"] == before(result)), result)
        return result

    def before(result):
        return result["eyes_left"]  # picked up again, so as many as before: checked by the count of the next throw

    first = throw("first")
    h.check("eye_throw gives only the direction after one throw", "stronghold_estimate" not in first and first["compass"], first)
    # To the side of the line to the stronghold, so that the two directions cross at a good angle.
    side = (1, 0) if abs(first["direction"]["z"]) > abs(first["direction"]["x"]) else (0, 1)
    # To one side, and if the directions do not cross from there (the stronghold is near, on the other side), to the other.
    for way in (1, -1):
        if way == -1:  # from the first place again: a throw is worked out with the one before it
            h.do(f"tp @s {x} {y} {z} 0 0")
            h.until("the player is back", lambda: h.call("player_status")["block_position"] == {"x": x, "y": y, "z": z}
                    and h.call("block_at", x=x, y=y - 1, z=z)["id"] == "minecraft:grass_block")
            throw("first, again")
        x2, z2 = x + 200 * way * side[0], z + 200 * way * side[1]
        h.do(f"tp @s {x2} {y} {z2} 0 0")
        h.until("the player is there and the ground is loaded", lambda: h.call("player_status")["block_position"] == {"x": x2, "y": y, "z": z2}
                and h.call("block_at", x=x2, y=y - 1, z=z2)["id"] == "minecraft:grass_block")
        second = throw("second" if way == 1 else "from the other side")
        if "stronghold_estimate" in second:
            break
    estimate = second.get("stronghold_estimate", {})
    far = ((real["x"] - x2) ** 2 + (real["z"] - z2) ** 2) ** 0.5
    off = ((estimate.get("x", 1e9) - real["x"]) ** 2 + (estimate.get("z", 1e9) - real["z"]) ** 2) ** 0.5
    h.check("eye_throw works out where the stronghold is from two throws", off <= max(150, 0.25 * far), (second, real, round(off), round(far)))
    h.do("clear @s", "kill @e[type=minecraft:item,distance=..40]")


def enchanting(h):
    x, y, z = h.area()
    h.do(f"setblock {x + 1} {y} {z + 1} minecraft:enchanting_table", "give @s minecraft:diamond_sword", "give @s minecraft:lapis_lazuli 5",
         "xp set @s 30 levels")
    h.has(**{"minecraft:diamond_sword": 1, "minecraft:lapis_lazuli": 5})
    h.refuses("enchant", "No container is open", item="minecraft:diamond_sword")
    h.open_block(x + 1, y, z + 1)
    h.refuses("enchant", "carries no", item="minecraft:diamond_pickaxe")
    h.refuses("enchant", "The table is empty")
    done = h.call("enchant", item="minecraft:diamond_sword")
    h.check("enchant puts in a sword and lapis, picks the highest option and takes the sword back",
            done["confirmed"] and done["option"] == 3 and len(done["options"]) == 3 and done["levels_after"] == 27
            and done["result"]["id"] == "minecraft:diamond_sword" and done["result"].get("enchantments") and "stopped" not in done, done)
    h.close()
    h.has(**{"minecraft:lapis_lazuli": 2, "minecraft:diamond_sword": 1})
    h.do("clear @s", "xp set @s 0 levels", f"setblock {x + 1} {y} {z + 1} minecraft:air")


def combining(h):
    x, y, z = h.area()
    h.do(f"setblock {x + 1} {y} {z + 1} minecraft:anvil", "give @s minecraft:diamond_sword", *give_book("sharpness"), "xp set @s 30 levels")
    h.has(**{"minecraft:diamond_sword": 1, "minecraft:enchanted_book": 1})
    h.open_block(x + 1, y, z + 1)
    h.refuses("anvil", "Give right to combine, or name", left="minecraft:diamond_sword")
    h.refuses("anvil", "carries no minecraft:enchanted_book with minecraft:mending", left="minecraft:diamond_sword",
              right="minecraft:enchanted_book", right_enchantment="minecraft:mending")
    done = h.call("anvil", left="minecraft:diamond_sword", right="minecraft:enchanted_book", right_enchantment="minecraft:sharpness")
    h.check("anvil puts a book on a sword and pays the levels",
            done["confirmed"] and done["levels"] >= 1 and done["levels_after"] == 30 - done["levels"]
            and done["result"]["enchantments"].get("minecraft:sharpness") == 3, done)
    named = h.call("anvil", left="minecraft:diamond_sword", name="Smoke Sword")
    h.check("anvil renames an item", named["confirmed"] and named["result"].get("custom_name") is True, named)
    h.do("xp set @s 0 levels", "give @s minecraft:diamond_pickaxe", *give_book("efficiency"))
    h.has(**{"minecraft:diamond_pickaxe": 1, "minecraft:enchanted_book": 1})
    poor = h.call("anvil", left="minecraft:diamond_pickaxe", right="minecraft:enchanted_book")
    h.check("anvil says what it would make when the player has too few levels, and gives the items back",
            not poor["confirmed"] and "levels" in poor.get("stopped", "") and "would_make" in poor and "still_held" not in poor, poor)
    h.close()
    h.has(**{"minecraft:diamond_pickaxe": 1, "minecraft:enchanted_book": 1})
    h.do("clear @s", f"setblock {x + 1} {y} {z + 1} minecraft:air")


def brewing(h):
    x, y, z = h.area()
    h.do(f"setblock {x + 1} {y} {z + 1} minecraft:brewing_stand", *[f"give @s {WATER_BOTTLE}"] * 3, "give @s minecraft:blaze_powder",
         "give @s minecraft:nether_wart 2", "give @s minecraft:dirt")
    h.has(**{"minecraft:potion": 3, "minecraft:blaze_powder": 1, "minecraft:nether_wart": 2})
    h.open_block(x + 1, y, z + 1)
    h.refuses("brew", "is not a brewing ingredient", ingredient="minecraft:dirt")
    h.refuses("brew", "carries no minecraft:glowstone_dust", ingredient="minecraft:glowstone_dust")
    h.refuses("brew", "carries no bottle of minecraft:awkward", ingredient="minecraft:nether_wart", potion="minecraft:awkward")
    done = h.call("brew", ingredient="minecraft:nether_wart", take=True, timeout_seconds=90)
    h.check("brew loads bottles, fuel and nether wart, waits and takes the awkward potions",
            done["confirmed"] and len(done["bottles_after"]) == 3 and all(b["potion"] == "minecraft:awkward" for b in done["bottles_after"])
            and "stopped" not in done, done)
    h.close()
    h.has(**{"minecraft:potion": 3, "minecraft:nether_wart": 1})
    h.do("clear @s", f"setblock {x + 1} {y} {z + 1} minecraft:air")


def the_end(h):
    """The real End: the dragon and its crystals are there when the player first comes."""
    h.area()
    h.refuses("dragon_status", "not in the End")
    h.do("effect give @s minecraft:slow_falling 60 0 true", "effect give @s minecraft:resistance 600 4 true",
         "execute in minecraft:the_end run tp @s 0 80 0")
    try:
        status = h.until("the dragon, its ten crystals and the fountain are there", lambda: (lambda s: s if s.get("dragon_seen") and s["crystals_seen"] == 10 and "exit_portal" in s else None)(
            h.call("dragon_status")), timeout=120)
        h.check("dragon_status lists the crystals, the dragon and the closed exit portal",
                status["crystals_seen"] == 10 and sum(c["in_cage"] for c in status["crystals"]) == 2 and status["dragon"]["max_health"] == 200
                and status["dragon"]["perched"] is False and status["exit_portal"]["open"] is False, status)
        h.until("the player has landed", lambda: h.call("player_status")["flags"]["on_ground"], timeout=60)
        h.do("give @s minecraft:bow", "give @s minecraft:arrow 16")
        h.has(**{"minecraft:bow": 1, "minecraft:arrow": 16})
        crystal = next(c for c in h.call("dragon_status")["crystals"] if not c["in_cage"])
        shot = h.call("shoot", entity_id=crystal["entity_id"], shots=6, min_health=0, timeout_seconds=90)
        h.check("shoot destroys an end crystal on its pillar", shot["confirmed"] and shot["target_dead"] and shot["target"] == "minecraft:end_crystal", (crystal, shot))
        h.check("dragon_status counts one crystal fewer", h.call("dragon_status")["crystals_seen"] == 9)
    finally:
        h.do("execute in minecraft:overworld run tp @s 8 -60 8", "effect clear @s", "clear @s")
