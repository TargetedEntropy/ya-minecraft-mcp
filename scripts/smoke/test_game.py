"""python3 -m unittest discover scripts/smoke"""
import unittest
from pathlib import Path

from game import is_our_game

JAVA = [b"/usr/lib/jvm/java-21/bin/java", b"-cp", b"/home/u/git/other/versions/1.21.1-neoforge/build/classes", b"Main"]


class IsOurGameTest(unittest.TestCase):
    def test_the_game_in_our_folder(self):
        here = Path("run-test/1.21.1-neoforge").resolve()
        self.assertTrue(is_our_game(JAVA, str(here), "run-test/1.21.1-neoforge"))

    def test_not_another_projects_game_with_the_same_build_folder(self):
        self.assertFalse(is_our_game(JAVA, "/home/u/git/other/run/1.21.1-neoforge", "run-test/1.21.1-neoforge"))

    def test_not_another_build_of_ours(self):
        other = Path("run-test/26.3-neoforge").resolve()
        self.assertFalse(is_our_game(JAVA, str(other), "run-test/1.21.1-neoforge"))

    def test_not_a_process_that_is_not_java(self):
        here = Path("run-test/1.21.1-neoforge").resolve()
        self.assertFalse(is_our_game([b"/bin/sh", b"-c", b"gradlew"], str(here), "run-test/1.21.1-neoforge"))
        self.assertFalse(is_our_game([], str(here), "run-test/1.21.1-neoforge"))


if __name__ == "__main__":
    unittest.main()
