"""The checks, in groups that do not depend on each other."""
from . import book, data, dev, endgame, guide, hands, memory, plans, protocol, resources, safety, saves, survival, tasks, terrain, travel, world
from .datapack import prepare

GROUPS = {
    "data": data.run,
    "book": book.run,
    "protocol": protocol.run,
    "world": world.run,
    "memory": memory.run,
    "dev": dev.run,
    "tasks": tasks.run,
    "hands": hands.run,
    "safety": safety.run,
    "resources": resources.run,
    "travel": travel.run,
    "endgame": endgame.run,
    "terrain": terrain.run,
    "survival": survival.run,
    "guide": guide.run,
    "planning": plans.run,
    "saves": saves.run,
}
