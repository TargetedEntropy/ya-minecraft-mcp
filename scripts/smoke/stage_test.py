"""Starts one build's test client in a new normal world (survival, a fixed seed) and plays stages of the game through
the tools only, as a model would: no commands that give items or change the world. Each stage runs on peaceful, unless
it needs monsters (MONSTER_STAGES): then on normal. The whole game's stages (whole.STAGES) run only when named.

  scripts/stage-test.sh 1.21.1-fabric [--keep] [--only STAGE ...]

Exits with 1 if a stage failed. The stages are in stages.py; each builds on the one before."""
import argparse
import os
import sys
import traceback
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import stages  # noqa: E402
from game import PORT, Game, StartError  # noqa: E402
from harness import Harness, PlayerDied  # noqa: E402
from launcher import cleaning_up  # noqa: E402
from mcp import Client  # noqa: E402
import whole  # noqa: E402

ALL = {**stages.STAGES, **whole.STAGES}

# The stages that are about monsters (blazes and endermen are not there on peaceful), or played among them: the rest
# runs on peaceful, where nothing but the stage itself can end it.
MONSTER_STAGES = {"blaze_rods", "fortress", "dragon", "blazes", "lava_probe"}


def difficulty(h, stage):
    """Peaceful, unless the stage needs monsters: then normal, as the world was made."""
    h.peaceful = stage not in MONSTER_STAGES
    h.call("run_command", command=f"difficulty {'peaceful' if h.peaceful else 'normal'}")
    whole.WAY["until_night"] = not h.peaceful
    print(f"  {stage}: {'peaceful' if h.peaceful else 'normal'}", flush=True)


def main():
    parser = argparse.ArgumentParser(prog="stage-test.sh", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("node")
    parser.add_argument("--keep", action="store_true")
    parser.add_argument("--only", nargs="+", choices=list(ALL), default=list(stages.STAGES))
    parser.add_argument("--seed", type=int, help="the world's seed (default: 12345, which every stage but the whole game uses)")
    args = parser.parse_args()
    os.chdir(Path(__file__).resolve().parents[2])
    game = Game(args.node, ["-PsmokeNormal=true"] + ([f"-PsmokeSeed={args.seed}"] if args.seed is not None else []))
    with cleaning_up(game.stop, keep=args.keep):
        return run(game, args.only)


def run(game, names):
    try:
        game.start()
        h = Harness(game, Client(PORT, game.token))
        h.until("the player is in the world", lambda: "health" in h.call("player_status"), timeout=300)
        h.until("the game is not paused", lambda: h.call("move", keys=["sneak"], ticks=1), timeout=120)
        h.close()  # the world's loading screen can still be up
        # Since 1.21.4 the server ignores what the player does until the client has loaded, or 3 seconds have passed;
        # and the player has to have landed.
        h.ticks(80)
        h.until("the player stands", lambda: h.call("player_status")["flags"]["on_ground"], timeout=60)
        h.spawn = h.call("player_status")["block_position"]  # dry land, for stages that start again from the surface
        for name in names:
            try:
                difficulty(h, name)
                ALL[name](h)
            except PlayerDied:
                raise
            except Exception as e:  # a later stage needs this one, so the rest is not run
                h.check(f"stage {name}", False, traceback.format_exc(limit=-3))
                print(f"  in full: {e}", flush=True)
                break
        h.stop_if_dead()
    except PlayerDied as e:
        h.failed += 1
        print(f"FAIL the player died ({e}), so the rest was not run")
        try:
            print(f"  {h.call('chat_history', limit=3)}", flush=True)
        except Exception as e2:
            print(f"  (no chat: {e2})")
    except (StartError, TimeoutError) as e:
        print(e)
        return 1
    print(f"{game.node}: {h.failed} failed")
    return 1 if h.failed else 0


if __name__ == "__main__":
    sys.exit(main())
