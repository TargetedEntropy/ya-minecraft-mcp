"""Starts Mojang's own server without mods, joins it with one build's test client, and checks what only a real server can show.

  scripts/server-test.sh 1.21.4-fabric --accept-eula

--accept-eula means that you accept Mojang's EULA (https://aka.ms/MinecraftEULA) for this temporary server. It is only
reachable from this computer, and is deleted afterwards. Not for 1.21.1, which does not use the recipe book. Build the
NeoForge build of the version first: that downloads the server. Exits with 1 if a check failed."""
import argparse
import json
import os
import re
import sys
import time
import traceback
from pathlib import Path

from checks import datapack
from game import PORT, Game, StartError
from harness import Harness
from launcher import cleaning_up
from mcp import Client, ToolError
from server import PLAYER, PORT as SERVER_PORT, Server

BLOCKED = "tools.tasksOnMultiplayer=false"


def set_tasks_allowed(game, allowed):
    """Changes the test client's setting. Without it in the config, tasks are off."""
    file = game.dir / "config" / ("yamcmcp-client.toml" if game.neoforge else "yamcmcp.properties")
    text = file.read_text() if file.is_file() else ""
    value = str(allowed).lower()
    new, found = re.subn(r"(?m)^(\s*tasksOnMultiplayer\s*=\s*)\w+", lambda m: m[1] + value, text)
    if not found:
        if not allowed:
            return
        raise RuntimeError(f"{file} does not have tasksOnMultiplayer")  # the game adds it when it starts
    file.write_text(new)


def join(game):
    game.start(server=f"127.0.0.1:{SERVER_PORT}")
    h = Harness(game, Client(PORT, game.token))
    h.until("the player is on the server", lambda: "health" in h.call("player_status"), timeout=120)
    return h


def sticks(h):
    return h.call("recipes_search", output="minecraft:stick", type="minecraft:crafting")


def unlock_all(server, h, more_than=1000):
    server.do(f"recipe give {PLAYER} *", "Unlocked")
    h.until("the recipes are unlocked", lambda: h.call("recipe_types")["total_recipes"] > more_than)


def by_default(server, game):
    """The checks with the setting that tasks are off. Returns how many failed, a recipe for sticks, and the ids of all of them."""
    h = join(game)
    h.check("this is another server", not h.call("world_info")["singleplayer"])
    h.refuses("craft_plan", "may still exist", item="minecraft:chest")
    unlock_all(server, h)
    found = sticks(h)
    h.check("the recipe book is used", found["source"] == "recipe_book" and found["limits"], found)
    ids = sorted(r["id"] for r in found["items"])
    stick = next(r["id"] for r in found["items"] if "minecraft:oak_planks" in json.dumps(r))
    plan = h.call("craft_plan", item="minecraft:chest")
    h.check("craft_plan plans with the recipe book", plan["source"] == "recipe_book" and plan["steps"], plan)
    h.refuses("recipe_types", "integrated server", source="server")

    h.refuses("craft", BLOCKED, recipe=stick)
    h.refuses("craft", BLOCKED, recipe="minecraft:no_such_recipe")  # not told to look for another one
    h.refuses("go_to", BLOCKED, x=5, y=-60, z=5)
    h.refuses("transfer_items", BLOCKED, item="minecraft:dirt", count=1, to="container")
    h.refuses("restock", BLOCKED, keep=["minecraft:torch=64"])

    before = h.call("recipe_types")["total_recipes"]
    datapack.write(server.world, game.node)
    server.do("reload", "Reloading")

    def unlocked():
        server.send(f"recipe give {PLAYER} *")  # the server reloads in the background, and only then has more to unlock
        time.sleep(1)
        try:
            return h.call("recipe_types")["total_recipes"] > before
        except ToolError as e:  # until() would try again until the time is up
            raise RuntimeError(f"{e} If the client was disconnected, see {game.dir}/debug.") from e

    h.until("the datapack's recipes are unlocked", unlocked, timeout=60)
    empty = [r for r in h.call("recipes_search", output="minecraft:diamond", page_size=100)["items"] if "yamcsmoke:empty" in json.dumps(r)]
    h.check("new recipes are seen, and one whose ingredient matches nothing says so",
            len(empty) == 2 and all("no item matches" in str(r.get("possibly_incomplete")) for r in empty), empty)
    h.check("the ids are the same after a datapack is added", sorted(r["id"] for r in sticks(h)["items"]) == ids)
    return h.failed, stick, ids


def when_allowed(server, game, stick, ids):
    h = join(game)
    h.check("the ids are the same after rejoining",
            h.until("the recipe book arrived", lambda: sorted(r["id"] for r in sticks(h)["items"])) == ids)
    server.do(f"give {PLAYER} minecraft:oak_planks 4", "Gave")
    h.until("the planks arrived", lambda: "oak_planks" in json.dumps(h.call("player_inventory")))
    # The server may ignore clicks until the client has loaded, and then craft makes nothing. Errors are not tried again.
    for _ in range(10):
        made = h.call("craft", recipe=stick, crafts=2)
        if made["made"]:
            break
        time.sleep(2)
    h.check("craft makes sticks when it is allowed", (made["made"], made["confirmed"]) == (8, True), made)
    count = server.do(f"clear {PLAYER} minecraft:stick 0", "item")  # 0 only counts them
    h.check("the server also has the sticks", re.search(r"\b8\b.*item", count), count)
    sneak_click(server, h)
    return h.failed


def sneak_click(server, h):
    """The server must know that the player sneaks before the click, or it opens the table instead of placing the block."""
    x, y, z = 100, -60, 100
    server.do(f"tp {PLAYER} {x} {y} {z} 0 0", "Teleported")
    server.do(f"setblock {x + 2} {y} {z} minecraft:crafting_table", "Changed")
    server.do(f"item replace entity {PLAYER} weapon.mainhand with minecraft:stone 8", "Replaced")
    h.until("the player is there", lambda: h.call("player_status")["block_position"] == {"x": x, "y": y, "z": z})  # tp'd by the server
    h.until("the client sees the table", lambda: h.call("block_at", x=x + 2, y=y, z=z)["id"] == "minecraft:crafting_table")
    h.has(**{"minecraft:stone": 8})
    placed = h.call("interact", action="use_on_block", x=x + 2, y=y, z=z, face="up", sneak=True)

    def on_server():
        return "Test passed" in server.do(f"execute if block {x + 2} {y + 1} {z} minecraft:stone", "Test ")

    try:  # the client may report before the server is done
        there = h.until("the server has the block", on_server, timeout=10)
    except TimeoutError:
        there = False
    h.check("interact with sneak places a block on the server", placed.get("sneaking") and "screen" not in placed.get("changes", {})
            and there, placed)
    h.check("no screen opened", not h.call("open_container")["open"])


def main():
    parser = argparse.ArgumentParser(prog="server-test.sh", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("node")
    parser.add_argument("--accept-eula", action="store_true", required=True)
    args = parser.parse_args()
    version = args.node.rsplit("-", 1)[0]
    if version == "1.21.1":
        parser.error("1.21.1 does not use the recipe book")
    os.chdir(Path(__file__).resolve().parents[2])
    game = Game(args.node)
    server = Server(version, Path("build/server-test").resolve() / f"{args.node}.log")

    def clean_up():
        try:
            game.stop()
        finally:
            try:
                set_tasks_allowed(game, False)
            finally:
                server.stop()

    with cleaning_up(clean_up):
        try:
            set_tasks_allowed(game, False)
            # On 26.3, the game disconnects if it gets a recipe with a new tag before it has handled the tag itself, so a
            # reload that adds both can fail. The tag is there from the start, and only the recipes are added later.
            server.start(lambda world: datapack.write(world, args.node, only="tags/"))
            failed, stick, ids = by_default(server, game)
            game.stop()
            set_tasks_allowed(game, True)
            failed += when_allowed(server, game, stick, ids)
        except (StartError, ToolError, TimeoutError, RuntimeError):
            traceback.print_exc()
            failed = "could not finish: at least 1"
    print(f"{args.node}: {failed} failed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
