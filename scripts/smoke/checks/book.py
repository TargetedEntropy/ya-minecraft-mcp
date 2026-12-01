"""Recipes from the recipe book, which is all that other servers send since 1.21.2. Here it can be compared with all recipes."""
import json


def run(h):
    if h.game.node.startswith("1.21.1-"):
        found = h.call("recipes_search", output="minecraft:stick", source="client")
        h.check("1.21.1 has every recipe on the client", found["source"] == "client" and "limits" not in found, found)
        return
    h.do("recipe take @s *")
    h.until("the recipe book is empty", lambda: h.call("recipe_types", source="client")["total_recipes"] == 0)
    h.refuses("recipe_get", "may still exist", id="minecraft:stick", source="client")
    h.refuses("craft_plan", "may still exist", item="minecraft:chest", source="client")
    h.do("recipe give @s *")
    h.until("the recipes are unlocked", lambda: h.call("recipe_types", source="client")["total_recipes"] > 1000)

    found = h.call("recipes_search", type="minecraft:crafting", output="minecraft:crafting_table", source="client")
    h.check("a search says what the recipe book leaves out", found["source"] == "recipe_book" and len(found["limits"]) == 3
            and found["total"] >= 1, found)
    table = found["items"][0]
    h.check("recipe_get finds a recipe by the id from a search",
            h.call("recipe_get", id=table["id"], source="client", include_raw=False)["pattern"] == ["AA", "AA"], table)
    h.refuses("recipes_search", "needs the server's recipe ids", namespace="minecraft", source="client")
    h.refuses("craft_plan", "needs the server's recipe ids", item="minecraft:chest", exclude_namespaces=["x"], source="client")
    empty = h.call("recipes_search", namespace="", regex=" ", output="minecraft:chest", source="client")
    h.check("empty filters are the same as none", empty["total"] >= 1, empty)
    h.works("craft_plan", "recipe_book", item="minecraft:chest", exclude_namespaces=[], source="client")
    h.refuses("recipe_conflicts", "needs every recipe", source="client")
    h.check("singleplayer uses all recipes by default", h.call("recipe_types")["source"] == "integrated_server")
    plan = h.call("craft_plan", item="minecraft:chest", use_inventory=False, source="client")
    h.check("craft_plan plans with the recipe book", plan["missing"] and plan["steps"][-1]["output"] == "minecraft:chest"
            and len(plan["limits"]) == 3, plan)
    craftable = h.call("craftable_now", source="client")
    h.check("craftable_now uses the recipe book", craftable["source"] == "recipe_book", craftable)

    h.check("the limits say that any recipe may have other rules", "other rules" in " ".join(found["limits"]), found["limits"])
    compare(h)
    empty = [r for r in every(h, "client", output="minecraft:diamond") if "minecraft:dirt" in json.dumps(r) and "barrier" not in json.dumps(r)]
    h.check("recipes whose ingredient matches nothing say so", len(empty) == 2
            and all("no item matches" in str(r.get("possibly_incomplete")) and "yamcsmoke:empty" in json.dumps(r) for r in empty), empty)
    trims = [r for r in every(h, "client", type="minecraft:smithing") if "trim_smithing_template" in json.dumps(r)]
    h.check("armor trims show no example as their result", trims
            and all("result" not in r and "depends on the items" in str(r.get("possibly_incomplete")) for r in trims), trims[:1])

    before = {r["id"] for r in every(h, "client")}
    h.do("reload")
    h.until("the ids are the same after a reload", lambda: {r["id"] for r in every(h, "client")} == before)
    h.check("the ids are the same after a reload", True)

    h.area()
    h.do("give @s minecraft:oak_planks 8")
    h.until("the planks arrived", lambda: "oak_planks" in json.dumps(h.call("player_inventory")))
    made = h.call("craft", recipe=table["id"], crafts=2, source="client")
    h.check("craft crafts a recipe from the recipe book", (made["made"], made["confirmed"]) == (2, True), made)


def every(h, source, **filters):
    recipes, cursor = [], {}
    while True:
        page = h.call("recipes_search", source=source, page_size=500, **filters, **cursor)
        recipes += page["items"]
        if "next_cursor" not in page:
            return recipes
        cursor = {"cursor": page["next_cursor"]}


def content(recipe):
    """What a recipe takes and makes, without its id."""
    def ingredient(i):
        # The recipe book shows the items of a custom ingredient, but not that it is one.
        fields = {k: v for k, v in i.items() if k != "custom_type"}
        return {**fields, "tags": sorted(i.get("tags", [])), "items": sorted(i["items"])}
    fields = {k: recipe.get(k) for k in ("type", "result", "pattern", "cooking_time_ticks", "experience")}
    key = {k: ingredient(i) for k, i in recipe.get("key", {}).items()}
    # Only shaped recipes have an order.
    ingredients = sorted(json.dumps(ingredient(i), sort_keys=True) for i in recipe.get("ingredients", []))
    return json.dumps([fields, key, ingredients], sort_keys=True)


def compare(h):
    server = every(h, "server")
    full = {content(r) for r in server}
    book = every(h, "client")
    read = [r for r in book if "possibly_incomplete" not in r]
    different = [r for r in read if content(r) not in full and not copies_a_map(r)]
    h.check("what the recipe book shows is the same as the server's recipe", len(read) > 1000 and not different,
            f"{len(different)} of {len(read)} differ: {json.dumps(different[:3])}")
    h.check("most of the recipe book can be planned with", len(read) > 0.97 * len(book), f"{len(read)} of {len(book)}")


def copies_a_map(recipe):
    """
    On 26.1 and 26.2, the recipe that copies a map has a display for each number of copies. The server's recipe has
    only one amount for all of them, so only the fewest can be compared with it, but the amounts are known.
    """
    if recipe["type"] != "minecraft:crafting" or recipe.get("result", {}).get("id") != "minecraft:filled_map":
        return False
    items = [i["items"] for i in recipe.get("ingredients", [])]
    return items == [["minecraft:filled_map"]] + [["minecraft:map"]] * (recipe["result"]["count"] - 1)
