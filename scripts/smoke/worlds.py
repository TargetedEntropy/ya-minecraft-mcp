"""Worlds made for one run each. Only deletes worlds that this made."""
import json
import re
import shutil
import time
from pathlib import Path

NAME = re.compile(r"yamc-smoke-\d{10,20}")


class Worlds:
    def __init__(self, game_dir):
        self.game_dir = Path(game_dir)
        self.saves = self.game_dir / "saves"
        self.list = self.game_dir / ".smoke-worlds"

    def _listed(self):
        return self.list.read_text().split() if self.list.is_file() else []

    def new(self):
        """A name for a world that does not exist. It is put on the list first, so that it is known even if the run fails."""
        name = f"yamc-smoke-{time.time_ns()}"
        if (self.saves / name).exists():
            raise RuntimeError(f"world {name} already exists")
        self.list.parent.mkdir(parents=True, exist_ok=True)
        with self.list.open("a") as f:
            f.write(name + "\n")
        return name

    def delete_all(self):
        """Deletes the worlds on the list. The game must not be running."""
        kept = []
        for name in self._listed():
            world = self.saves / name
            if not NAME.fullmatch(name) or world.is_symlink() or self.saves.is_symlink() or (world.exists() and not world.is_dir()):
                print(f"not deleting {world}: it is not a world that this made")
                kept.append(name)
                continue
            if world.is_dir():
                shutil.rmtree(world)  # does not follow links inside it
            self._delete_memory(name)
        if kept:
            self.list.write_text("".join(n + "\n" for n in kept))
        else:
            self.list.unlink(missing_ok=True)

    def _delete_memory(self, name):
        """Deletes what the mod remembered about a world."""
        for file in (self.game_dir / "yamcmcp-memory").glob("*.json"):
            try:
                world = json.loads(file.read_text()).get("world", "")
            except (ValueError, OSError):
                continue
            if world.startswith(f"singleplayer:{name}:"):
                file.unlink()
