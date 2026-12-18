"""Small reads that the stages share: what the player carries, and what a block is."""


def carried(h, item):
    """How many of an item are in the hotbar and the main inventory."""
    inventory = h.call("player_inventory")
    return sum(s["count"] for s in inventory["hotbar"] + inventory["main"] if s.get("id") == item)


def solid(block):
    """Whether a block from block_at or blocks_at is solid, and not air."""
    return block.get("solid") and not block.get("air")
