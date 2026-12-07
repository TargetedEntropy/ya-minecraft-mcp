"""Tools for developing mods."""


def run(h):
    x, y, z = h.area()
    h.works("logs", "YAMC MCP server listening", logger="yamcmcp", limit=20)
    h.works("exceptions", "distinct")
    h.works("asset_audit", "entries_with_problems", namespace="minecraft", limit=5)
    h.works("lang_audit", "reference_keys", namespace="minecraft")
    h.refuses("lang_audit", "No lang files", namespace="no_such_mod")
    h.works("thread_dump", "Render thread")
    h.works("profile", "busy_in", seconds=2)
    h.works("sound_log", "sounds")
    h.works("perf", "mspt_average")
    h.works("mixins", "configs")
    h.works("mixins", "applied", target="net.minecraft.client.Minecraft")
    h.works("keybinds", "key.jump", query="jump")
    h.works("key_press", "pressed", name="key.jump", ticks=2)
    h.works("gametest_run", "count", mode="list")
    inspecting(h, x, y, z)
    ticking(h)
    packets(h)
    configs(h)
    h.works("reload", "duration_ms", what="all")  # last, because its loading screen pauses the game for a while


def inspecting(h, x, y, z):
    h.works("block_inspect", "in_sync")
    h.do(f"setblock {x + 2} {y} {z} minecraft:hopper", f"summon minecraft:pig {x - 2} {y} {z} {{NoAI:1b}}")
    h.works("capabilities_at", "slot_count", x=x + 2, y=y, z=z)
    pigs = h.until("the summoned pig", lambda: h.call("nearby_entities", type="minecraft:pig", radius=8)["items"])
    h.works("entity_inspect", "goals", entity_id=pigs[0]["entity_id"])


def ticking(h):
    h.works("tick_control", '"frozen": true', action="freeze")
    h.works("tick_control", "stepped", action="step", ticks=5)
    h.works("tick_control", '"frozen": false', action="unfreeze")


def packets(h):
    h.works("packet_log", "active", action="start")
    h.works("look_at", yaw=90, pitch=0)
    h.until("recorded packets", lambda: h.call("packet_log", action="status")["total"] > 0)
    h.works("packet_log", "by_type", action="status")
    h.works("packet_log", "active", action="stop")


def configs(h):
    h.works("mod_config", "configs", mod_id="yamcmcp")
    if not h.game.neoforge:
        h.refuses("mod_config_set", "no shared config system", mod_id="minecraft", path="a", value="1")
        return
    h.refuses("mod_config_set", "own settings", mod_id="yamcmcp", path="tools.enableActions", value="false")

    def values():
        return [v for c in h.call("mod_config", mod_id="neoforge")["configs"] for v in c.get("values", [])]

    # Change one of NeoForge's own on/off settings, read it back, and restore it.
    setting = next(v for v in values() if isinstance(v.get("value"), bool) and "restart" not in v)
    path, old = setting["path"], setting["value"]
    try:
        for value in (not old, old):
            h.works("mod_config_set", f'"value": {str(value).lower()}', mod_id="neoforge", path=path, value=str(value).lower())
            now = next(v["value"] for v in values() if v["path"] == path)
            h.check(f"neoforge {path} reads back as {value}", now is value, now)
    finally:
        h.call("mod_config_set", mod_id="neoforge", path=path, value=str(old).lower())
