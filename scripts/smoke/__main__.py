"""Starts one build's test client in a new flat, peaceful world, checks the tools over MCP, and prints a line for each check.

  scripts/smoke-test.sh 1.21.1-fabric [--keep] [--only GROUP ...]

--keep leaves the game running, and its world is deleted by the next run. --only runs some groups of checks. Exits with 1 if
a check failed. Needs xvfb-run when there is no display."""
import argparse
import os
import sys
import traceback
from pathlib import Path

import checks
from game import PORT, Game, StartError
from harness import Harness, PlayerDied
from launcher import cleaning_up
from mcp import Client


def main():
    parser = argparse.ArgumentParser(prog="smoke-test.sh", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("node")
    parser.add_argument("--keep", action="store_true")
    parser.add_argument("--only", nargs="+", choices=list(checks.GROUPS), default=list(checks.GROUPS))
    args = parser.parse_args()
    os.chdir(Path(__file__).resolve().parents[2])
    game = Game(args.node)
    with cleaning_up(game.stop, keep=args.keep):
        return run(game, args.only)


def run(game, groups):
    try:
        game.start()
        h = Harness(game, Client(PORT, game.token))
        h.until("the player is in the world", lambda: "health" in h.call("player_status"), timeout=300)
        h.wait_for_server()
        checks.prepare(h)
        for name in groups:
            try:
                checks.GROUPS[name](h)
            except PlayerDied:
                raise
            except Exception as e:  # the other groups do not depend on this one
                h.check(f"group {name}", False, traceback.format_exc(limit=-3))
                print(f"  in full: {e}", flush=True)  # check() shortens details, and the end is often what matters
        h.stop_if_dead()
    except PlayerDied as e:
        h.failed += 1
        print(f"FAIL the player died ({e}), so the rest was not run; failures just before this may be due to it")
    except (StartError, TimeoutError) as e:
        print(e)
        return 1
    print(f"{game.node}: {h.failed} failed")
    return 1 if h.failed else 0


if __name__ == "__main__":
    sys.exit(main())
