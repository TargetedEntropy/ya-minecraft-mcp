"""Tasks that get things: smelting, harvesting, bartering and trading."""


def run(h):
    smelting(h)
    harvesting(h)
    trading(h)
    bartering(h)
    building(h)


def smelting(h):
    x, y, z = h.area()
    h.do(f"setblock {x + 1} {y} {z + 1} minecraft:furnace", "give @s minecraft:raw_iron 3", "give @s minecraft:coal 4",
         "give @s minecraft:dirt 1", "give @s minecraft:stick 16")  # more sticks than coal: coal is still the better fuel
    h.has(**{"minecraft:raw_iron": 3, "minecraft:coal": 4, "minecraft:dirt": 1})
    h.refuses("smelt", "No container is open", item="minecraft:raw_iron")
    h.open_block(x + 1, y, z + 1)
    h.refuses("smelt", "carries no", item="minecraft:raw_gold")
    h.refuses("smelt", "The furnace is empty")
    h.refuses("smelt", "need item", count=2)
    h.refuses("smelt", "is not a fuel", item="minecraft:raw_iron", fuel="minecraft:dirt")

    done = h.call("smelt", item="minecraft:raw_iron", count=2, timeout_seconds=90)
    h.check("smelt loads two raw iron and coal, waits and takes the ingots",
            done["confirmed"] and done["loaded"] == 2 and done["fuel"] == "minecraft:coal" and done["fuel_added"] == 1
            and done["taken"] == [{"item": "minecraft:iron_ingot", "count": 2}] and done["left_in_input"] == 0 and "stopped" not in done, done)

    later = h.call("smelt", item="minecraft:raw_iron", wait=False, fuel_count=0)
    h.check("smelt with wait=false loads and returns", later["confirmed"] and later["loaded"] == 1 and later["left_in_input"] == 1
            and "fuel" not in later and "note" in later, later)
    rest = h.call("smelt", timeout_seconds=60)
    h.check("smelt without item waits for what is cooking and takes it",
            rest["confirmed"] and rest["taken"] == [{"item": "minecraft:iron_ingot", "count": 1}], rest)

    dirt = h.call("smelt", item="minecraft:dirt", timeout_seconds=60)
    h.check("smelt stops when nothing cooks", not dirt["confirmed"] and "nothing is cooking" in dirt.get("stopped", "")
            and dirt["left_in_input"] == 1, dirt)
    h.close()

    # A blast furnace cooks twice as fast and burns its fuel twice as fast: nine items need two coal, not one.
    h.do("clear @s", f"setblock {x + 1} {y} {z + 1} minecraft:blast_furnace", "give @s minecraft:raw_iron 9", "give @s minecraft:coal 4")
    h.has(**{"minecraft:raw_iron": 9, "minecraft:coal": 4})
    h.open_block(x + 1, y, z + 1)
    fast = h.call("smelt", item="minecraft:raw_iron", count=9, timeout_seconds=120)
    h.check("smelt gives a blast furnace enough fuel for all of the input",
            fast["confirmed"] and fast["fuel_added"] == 2 and fast["taken"] == [{"item": "minecraft:iron_ingot", "count": 9}], fast)
    h.close()
    h.do("clear @s")


def harvesting(h):
    x, y, z = h.area()
    h.refuses("harvest", "No crop")
    h.do(f"fill {x + 2} {y - 1} {z} {x + 5} {y - 1} {z} minecraft:farmland[moisture=7]",
         f"fill {x + 2} {y} {z} {x + 4} {y} {z} minecraft:wheat[age=7]", f"setblock {x + 5} {y} {z} minecraft:wheat[age=3]",
         f"setblock {x + 2} {y} {z + 3} minecraft:sweet_berry_bush[age=3]")
    h.until("the crops are there", lambda: h.call("block_at", x=x + 4, y=y, z=z)["id"] == "minecraft:wheat")
    h.refuses("harvest", "No crop", crop="minecraft:carrots")
    done = h.call("harvest")
    picked = {e["item"]: e["count"] for e in done["picked_up"]}
    h.check("harvest breaks the ready wheat, picks berries, picks up the drops and replants",
            done["confirmed"] and done["harvested"] == {"minecraft:wheat": 3, "minecraft:sweet_berry_bush": 1} and done["replanted"] == 3
            and picked.get("minecraft:wheat") == 3 and "stopped" not in done
            # Berries that land inside the bush stay there: the player does not walk into what hurts.
            and (picked.get("minecraft:sweet_berries", 0) >= 2 or done.get("drops_left_nearby", 0) >= 1),
            (done, (x, y, z), h.call("player_status")["position"]))
    young = h.call("block_at", x=x + 5, y=y, z=z)
    again = h.call("block_at", x=x + 3, y=y, z=z)
    h.check("harvest leaves the young wheat and plants new wheat",
            young["properties"]["age"] in ("3", "4") and again["id"] == "minecraft:wheat" and again["properties"]["age"] in ("0", "1"), (young, again))
    h.do("clear @s", f"fill {x + 2} {y - 1} {z} {x + 5} {y} {z} minecraft:air", f"fill {x + 2} {y - 1} {z} {x + 5} {y - 1} {z} minecraft:grass_block",
         f"setblock {x + 2} {y} {z + 3} minecraft:air", "kill @e[type=minecraft:item,distance=..20]")


def trading(h):
    x, y, z = h.area()
    h.refuses("trade", "No trader's screen", index=0)
    h.do(f'summon minecraft:villager {x + 2} {y} {z + 2} {{NoAI:1b,Invulnerable:1b,'
         f'VillagerData:{{profession:"minecraft:librarian",level:2,type:"minecraft:plains"}},'
         f'Offers:{{Recipes:[{{buy:{{id:"minecraft:emerald",count:5}},sell:{{id:"minecraft:bookshelf",count:1}},maxUses:12}},'
         f'{{buy:{{id:"minecraft:paper",count:24}},sell:{{id:"minecraft:emerald",count:1}},maxUses:12}}]}}}}',
         "give @s minecraft:emerald 12")
    h.has(**{"minecraft:emerald": 12})
    try:
        villagers = h.until("the villager", lambda: h.call("nearby_entities", type="minecraft:villager", radius=8)["items"])
        h.call("interact", action="interact_entity", entity_id=villagers[0]["entity_id"])
        h.until("the trading screen", lambda: h.call("open_container")["open"])
        h.refuses("trade", "0: 5 minecraft:emerald -> 1 minecraft:bookshelf; 1: 24 minecraft:paper -> 1 minecraft:emerald")
        h.refuses("trade", "There is no offer 5", index=5)
        h.refuses("trade", "No offer sells", item="minecraft:diamond")
        bought = h.call("trade", item="minecraft:bookshelf", times=2)
        h.check("trade buys two bookshelves and says what was paid",
                bought["confirmed"] and bought["traded"] == 2 and bought["offer"] == 0 and bought["got"] == [{"item": "minecraft:bookshelf", "count": 2}]
                and bought["paid"] == [{"item": "minecraft:emerald", "count": 10}] and "still_held" not in bought, bought)
        poor = h.call("trade", index=0)
        h.check("trade stops when the player cannot pay, and keeps the emeralds",
                not poor["confirmed"] and poor["traded"] == 0 and "enough to pay" in poor.get("stopped", "") and poor["paid"] == [], poor)
        h.close()
        h.has(**{"minecraft:emerald": 2, "minecraft:bookshelf": 2})
    finally:
        h.call("close_screen")
        h.do("kill @e[type=minecraft:villager,distance=..10]", "clear @s")


def bartering(h):
    x, y, z = h.area()
    h.refuses("barter", "no grown piglin")
    try:  # piglins only exist above peaceful
        h.do("difficulty easy", "item replace entity @s armor.head with minecraft:golden_helmet", "give @s minecraft:gold_ingot 2",
             f"summon minecraft:piglin {x + 3} {y} {z + 3} {{IsImmuneToZombification:1b,CanPickUpLoot:1b}}")
        h.has(**{"minecraft:gold_ingot": 2})
        h.until("the piglin is there", lambda: h.call("nearby_entities", type="minecraft:piglin", radius=12)["items"])
        done = h.call("barter", count=2, timeout_seconds=120)
        h.check("barter drops two gold ingots, waits for the piglin and picks up what it gave",
                done["confirmed"] and done["dropped"] == 2 and done["picked_up"] and "stopped" not in done
                and all(e["item"] != "minecraft:gold_ingot" for e in done["picked_up"]), done)
    finally:
        h.do("difficulty peaceful", "kill @e[type=!minecraft:player,distance=..40]", "clear @s")


def building(h):
    """A portal frame, four wide and five high, three blocks south of the player."""
    x, y, z = h.area()
    frame = f"{x} {y} {z + 3} {x + 3} {y + 4} {z + 3}"
    h.do(f"fill {frame} minecraft:obsidian", f"fill {x + 1} {y + 1} {z + 3} {x + 2} {y + 3} {z + 3} minecraft:air")
    h.until("the frame is there", lambda: h.call("block_at", x=x + 3, y=y + 4, z=z + 3)["id"] == "minecraft:obsidian")
    h.works("region_save", "different_states", name="smoke-portal", x1=x, y1=y, z1=z + 3, x2=x + 3, y2=y + 4, z2=z + 3)
    h.do(f"fill {frame} minecraft:air", "give @s minecraft:obsidian 10")
    h.until("the frame is gone", lambda: h.call("block_at", x=x, y=y, z=z + 3)["id"] == "minecraft:air")
    h.has(**{"minecraft:obsidian": 10})
    h.refuses("build", "Saved: ", name="nope")

    part = h.call("build", name="smoke-portal")
    h.check("build places what is carried, lowest first, and says what is missing",
            not part["confirmed"] and part["placed"] == 10 and part["remaining"] == 4 and part["missing_items"] == {"minecraft:obsidian": 4}
            and part["not_placed"] == {"no_item": 4} and "stopped" not in part, part)
    h.do("give @s minecraft:obsidian 4")
    h.has(**{"minecraft:obsidian": 4})
    rest = h.call("build", name="smoke-portal")
    h.check("build finishes the frame, walking to what is out of reach",
            rest["confirmed"] and rest["placed"] == 4 and rest["remaining"] == 0 and h.call("region_compare", name="smoke-portal")["same"], rest)

    h.do("give @s minecraft:flint_and_steel")
    h.has(**{"minecraft:flint_and_steel": 1})
    h.tp(x + 1, y, z + 1)
    lit = h.call("place_block", x=x + 1, y=y + 1, z=z + 3, item="minecraft:flint_and_steel")
    h.check("place_block lights the portal with flint and steel",
            lit["confirmed"] and h.call("block_at", x=x + 2, y=y + 2, z=z + 3)["id"] == "minecraft:nether_portal", lit)
    h.do(f"fill {frame} minecraft:air", "clear @s")
