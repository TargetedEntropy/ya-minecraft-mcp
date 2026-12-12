"""Tasks that get things: smelting, harvesting, bartering and trading."""


def run(h):
    smelting(h)
    harvesting(h)
    trading(h)
    bartering(h)


def smelting(h):
    x, y, z = h.area()
    h.do(f"setblock {x + 1} {y} {z + 1} minecraft:furnace", "give @s minecraft:raw_iron 3", "give @s minecraft:coal 4",
         "give @s minecraft:dirt 1")
    h.has(**{"minecraft:raw_iron": 3, "minecraft:coal": 4, "minecraft:dirt": 1})
    h.refuses("smelt", "No container is open", item="minecraft:raw_iron")
    h.open_block(x + 1, y, z + 1)
    h.refuses("smelt", "carries no", item="minecraft:raw_gold")
    h.refuses("smelt", "The furnace is empty")
    h.refuses("smelt", "need item", count=2)
    h.refuses("smelt", "is not a fuel", item="minecraft:raw_iron", fuel="minecraft:dirt")

    done = h.call("smelt", item="minecraft:raw_iron", count=2, timeout_seconds=90)
    h.check("smelt loads two raw iron and coal, waits and takes the ingots",
            done["confirmed"] and done["loaded"] == 2 and done["fuel"] == "minecraft:coal" and done["fuel_added"] in (1, 2)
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
            and picked.get("minecraft:wheat") == 3 and picked.get("minecraft:sweet_berries", 0) >= 2 and "stopped" not in done, done)
    young = h.call("block_at", x=x + 5, y=y, z=z)
    again = h.call("block_at", x=x + 3, y=y, z=z)
    h.check("harvest leaves the young wheat and plants new wheat",
            young["properties"]["age"] == "3" and (again["id"], again["properties"]["age"]) == ("minecraft:wheat", "0"), (young, again))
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
             f"summon minecraft:piglin {x + 5} {y} {z + 5} {{IsImmuneToZombification:1b}}")
        h.has(**{"minecraft:gold_ingot": 2})
        h.until("the piglin is there", lambda: h.call("nearby_entities", type="minecraft:piglin", radius=12)["items"])
        done = h.call("barter", count=2, timeout_seconds=120)
        h.check("barter drops two gold ingots, waits for the piglin and picks up what it gave",
                done["confirmed"] and done["dropped"] == 2 and done["picked_up"] and "stopped" not in done
                and all(e["item"] != "minecraft:gold_ingot" for e in done["picked_up"]), done)
    finally:
        h.do("difficulty peaceful", "kill @e[type=!minecraft:player,distance=..40]", "clear @s")
