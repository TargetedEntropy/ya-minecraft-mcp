"""The checks, in groups that do not depend on each other."""
from . import book, data, dev, memory, protocol, saves, tasks, terrain, world
from .datapack import prepare

GROUPS = {
    "data": data.run,
    "book": book.run,
    "protocol": protocol.run,
    "world": world.run,
    "memory": memory.run,
    "dev": dev.run,
    "tasks": tasks.run,
    "terrain": terrain.run,
    "saves": saves.run,
}
