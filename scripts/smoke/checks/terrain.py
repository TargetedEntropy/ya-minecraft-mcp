"""Finding things. The Nether of a flat world is a normal one, with real terrain. The player ends up back in the Overworld, and
Harness.area() takes it back there if a check fails on the way."""


def run(h):
    h.area()
    h.works("locate_structure", "search_limit_chunks", structure="#minecraft:village", radius_chunks=100)
    stronghold = h.call("locate_structure", structure="minecraft:stronghold")
    h.check("a stronghold search reports no limit", stronghold["found"] and "search_limit_chunks" not in stronghold, stronghold)
    h.works("locate_biome", '"found": true', biome="minecraft:plains")

    h.do("execute in minecraft:the_nether run tp @s 8 128 8")  # on its roof
    h.until("the player is in the Nether", lambda: h.call("player_status")["dimension"] == "minecraft:the_nether")
    h.works("locate_biome", '"found": true', biome="minecraft:crimson_forest")
    h.works("locate_structure", '"found": true', "search_limit_chunks", structure="minecraft:fortress", radius_chunks=100)
    h.works("events_since", "dimension_change", since=0, limit=1000)
    h.do("execute in minecraft:overworld run tp @s 8 -60 8")
    h.until("the player is back", lambda: h.call("player_status")["dimension"] == "minecraft:overworld")
