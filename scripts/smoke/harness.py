"""What the checks are written with."""
import itertools
import json
import re
import time

from mcp import ToolError

GROUND = -60  # where the feet are in a flat world
DIED = re.compile(r"\[CHAT\] (.*\b(?:was|died|drowned|fell|burned|blew up|hit the ground|froze|starved|suffocated|withered)\b.*)")


class PlayerDied(Exception):
    pass


class Harness:
    def __init__(self, game, mcp):
        self.game = game
        self.mcp = mcp
        self.call = mcp.call
        self.failed = 0
        self.peaceful = False  # set by the stage test: no monsters, so the night needs nothing
        self._sync = itertools.count(1)
        self._areas = itertools.count()

    # ---------------------------------------------------------------- results

    def check(self, what, ok, detail=""):
        if not ok:
            self.failed += 1
        text = "" if ok or detail == "" else f": {detail if isinstance(detail, str) else json.dumps(detail)}"
        print(f"{'PASS' if ok else 'FAIL'} {what}{text[:600]}", flush=True)
        if not ok:
            self.stop_if_dead()

    def works(self, tool, *expected, **arguments):
        """Checks that a call works and that its result has some text. Returns the result, or None if it failed."""
        try:
            result = self.call(tool, **arguments)
        except ToolError as e:
            self.check(tool, False, str(e))
            return None
        text = json.dumps(result)
        missing = [e for e in expected if e not in text]
        self.check(f"{tool} {json.dumps(arguments)}", not missing, f"no {missing} in {text}")
        return result

    def attempt(self, tool, **arguments):
        """A call whose refusal is a result too: {"confirmed": False, "refused": why}."""
        try:
            return self.call(tool, **arguments)
        except ToolError as e:
            return {"confirmed": False, "refused": str(e)[:300]}

    def refuses(self, tool, reason, **arguments):
        """Checks that a call fails for a reason."""
        try:
            self.check(f"{tool} refuses {json.dumps(arguments)}", False, self.call(tool, **arguments))
        except ToolError as e:
            self.check(f"{tool} refuses {json.dumps(arguments)}", reason in str(e), str(e))

    def stop_if_dead(self):
        try:
            if self.call("player_status")["health"] > 0:
                return
        except (ToolError, KeyError, TypeError):
            return  # not in a world
        deaths = DIED.findall(self.game.log.read_text(errors="replace"))
        raise PlayerDied(deaths[-1] if deaths else "for an unknown reason")

    # ---------------------------------------------------------------- waiting

    def until(self, what, condition, timeout=20):
        """Waits for a condition to be true, and returns its value. Fails the group if it does not happen."""
        deadline = time.monotonic() + timeout
        error = None
        while True:
            try:
                value = condition()
            except (ToolError, OSError, KeyError, TypeError) as e:
                value, error = None, e
            if value:
                return value
            if time.monotonic() > deadline:
                self.stop_if_dead()
                raise TimeoutError(f"waited {timeout} s for: {what}" + (f" (last error: {error!r})" if error else ""))
            time.sleep(0.1)

    def do(self, *commands):
        """Runs commands, and waits until the server has done them and the client knows what they changed."""
        for command in commands:
            self.call("run_command", command=command)
        # Messages arrive in order, but block changes are sent at the end of a tick, and sometimes arrive a little after them.
        for _ in range(2):
            marker = f"sync-{next(self._sync)}-done"
            seq = self.call("run_command", command=f'tellraw @s "{marker}"')["seq"]
            if not self.call("wait_for_event", types=["system_message"], contains=marker, since=seq, timeout_seconds=30)["matched"]:
                raise TimeoutError(f"the server did not finish: {commands}")
        self.ticks(2)

    def spawning(self, on):
        """Turns the spawning of mobs on or off: a flat world fills with slimes as soon as it is not peaceful."""
        for rule in ("doMobSpawning", "spawn_mobs"):  # the rule's name changed between versions
            try:
                self.call("run_command", command=f"gamerule {rule} {str(on).lower()}")
            except Exception:
                pass

    def ticks(self, n):
        """Waits until the game has run n more ticks: a time that does not depend on how fast the server is."""
        now = self.call("player_status")["game_time"]
        self.until(f"{n} more ticks", lambda: self.call("player_status")["game_time"] >= now + n)

    def tp(self, x, y, z, what="the player is there"):
        """Teleports the player (facing south, level) and waits until the client has them there."""
        self.do(f"tp @s {x} {y} {z} 0 0")
        self.until(what, lambda: self.call("player_status")["block_position"] == {"x": x, "y": y, "z": z})

    # ---------------------------------------------------------------- the world

    def area(self):
        """A part of the world that nothing else uses, with the player in it. Returns the player's position."""
        x, y, z = 32 * next(self._areas) + 8, GROUND, 8
        self.call("close_screen")
        # The server also answers while the game is paused, such as behind the loading screen of a reload.
        self.until("the game is not paused", lambda: self.call("move", keys=["sneak"], ticks=1))
        self.call("select_slot", slot=0)  # another group may have selected another
        # Undoes what a group that failed half way may have left: frozen ticks, or the player in another dimension.
        self.do("tick unfreeze", "gamemode survival", "clear @s", "effect clear @s",
                f"execute in minecraft:overworld run tp @s {x} {y} {z} 0 0")
        self.until("the area is loaded", lambda: self.call("block_at", x=x, y=y - 1, z=z)["id"] == "minecraft:grass_block")
        self.until("the player is there", lambda: self.call("player_status")["block_position"] == {"x": x, "y": y, "z": z})
        return x, y, z

    def wait_for_server(self):
        """Waits until the server lets the player use things. Since 1.21.4 it ignores that until the client has loaded."""
        x, y, z = self.area()
        self.do(f"setblock {x} {y} {z + 2} minecraft:lever[face=floor]")
        self.until("the server lets the player use a lever",
                   lambda: self.call("interact", action="use_on_block", x=x, y=y, z=z + 2)["confirmed"])

    def open_block(self, x, y, z):
        """Uses a block, and waits for its screen."""
        self.call("interact", action="use_on_block", x=x, y=y, z=z)
        self.until("the screen of a block", lambda: self.call("open_container")["open"])

    def close(self):
        self.call("close_screen")
        self.until("no screen", lambda: self.call("wait_until", condition="screen", screen="none", timeout_seconds=1)["met"])

    def has(self, **items):
        """Waits until the player has amounts of items."""
        for item, count in items.items():
            self.until(f"{count} {item}", lambda: self.call("wait_until", condition="item", item=item, count=count, timeout_seconds=1)["met"])
