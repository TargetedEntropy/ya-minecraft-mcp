"""The checks, in groups that do not depend on each other."""
from . import data, dev, memory, protocol, tasks, terrain, world
from .datapack import prepare

GROUPS = {
    "data": data.run,
    "protocol": protocol.run,
    "world": world.run,
    "memory": memory.run,
    "dev": dev.run,
    "tasks": tasks.run,
    "terrain": terrain.run,
}
