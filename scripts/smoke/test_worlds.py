"""python3 -m unittest discover scripts/smoke"""
import json
import tempfile
import unittest
from pathlib import Path

from worlds import Worlds


class WorldsTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.dir = Path(self._tmp.name) / "game"
        self.worlds = Worlds(self.dir)

    def make(self, name):
        world = self.dir / "saves" / name
        world.mkdir(parents=True)
        (world / "level.dat").write_text("x")
        return world

    def test_deletes_only_worlds_it_made(self):
        mine, other = self.make(self.worlds.new()), self.make("mcptest")
        lookalike = self.make("yamc-smoke-12345678901")  # the right name, but not on the list
        self.worlds.delete_all()
        self.assertFalse(mine.exists())
        self.assertTrue((other / "level.dat").exists())
        self.assertTrue((lookalike / "level.dat").exists())
        self.assertFalse(self.worlds.list.exists())

    def test_a_name_that_does_not_match_is_kept_even_if_listed(self):
        self.make("mcptest")
        outside = self.dir.parent / "outside"
        outside.mkdir()
        self.worlds.list.write_text("mcptest\n../../outside\n.\nyamc-smoke-12345678901x\n")
        self.worlds.delete_all()
        self.assertTrue((self.dir / "saves/mcptest/level.dat").exists())
        self.assertTrue(outside.exists())
        self.assertEqual(4, len(self.worlds.list.read_text().split()))

    def test_links_are_not_followed(self):
        outside = self.dir.parent / "outside"
        outside.mkdir()
        (outside / "keep").write_text("x")
        linked = self.dir / "saves" / self.worlds.new()
        linked.parent.mkdir(parents=True)
        linked.symlink_to(outside)
        real = self.make(self.worlds.new())
        (real / "link").symlink_to(outside)
        self.worlds.delete_all()
        self.assertFalse(real.exists())
        self.assertTrue((outside / "keep").exists())
        self.assertTrue(linked.is_symlink())

    def test_worlds_of_failed_runs_and_their_memory_are_deleted(self):
        name = self.worlds.new()
        self.worlds.new()  # never got as far as creating it
        world = self.make(name)
        memory = self.dir / "yamcmcp-memory"
        memory.mkdir()
        (memory / "a.json").write_text(json.dumps({"world": f"singleplayer:{name}:5"}))
        (memory / "b.json").write_text(json.dumps({"world": "singleplayer:mcptest:5"}))
        (memory / "c.json").write_text("damaged")
        Worlds(self.dir).delete_all()  # another run
        self.assertFalse(world.exists())
        self.assertEqual({"b.json", "c.json"}, {p.name for p in memory.iterdir()})


if __name__ == "__main__":
    unittest.main()
