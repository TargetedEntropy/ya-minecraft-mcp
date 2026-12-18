"""Directions and distances between positions given as {"x", "y", "z"}."""


def flat_distance(a, b):
    """How far apart, by x and z only."""
    return ((a["x"] - b["x"]) ** 2 + (a["z"] - b["z"]) ** 2) ** 0.5


def toward(here, there):
    """The compass direction in which there lies from here, by the longer of the two ways."""
    dx, dz = there["x"] - here["x"], there["z"] - here["z"]
    return ("east" if dx > 0 else "west") if abs(dx) >= abs(dz) else ("south" if dz > 0 else "north")
