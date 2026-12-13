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
    scripting(h)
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


def scripting(h):
    h.area()
    give = {"tool": "run_command", "arguments": {"command": "give @s minecraft:stone 3"}, "label": "give stone"}
    has = {"tool": "wait_until", "arguments": {"condition": "item", "item": "minecraft:stone", "count": 3, "timeout_seconds": 5}}
    refused = {"tool": "eat", "arguments": {"item": "minecraft:stone"}, "expect_error": "is not food"}
    good = h.call("run_steps", steps=[give, {**has, "expect": {"met": True}}, refused])
    h.check("run_steps runs steps in order and checks their results",
            good["passed"] and (good["steps_run"], good["steps_passed"]) == (3, 3) and "result" not in good["results"][0]
            and good["results"][0]["label"] == "give stone", good)
    bad = h.call("run_steps", steps=[{**has, "expect": {"met": False, "nope.0": 1}}, give])
    h.check("run_steps stops at the first step that fails, and says why",
            not bad["passed"] and bad["first_failed"] == 1 and bad["steps_run"] == 1 and "met should be false, and is true" in bad["results"][0]["problem"]
            and "nope.0 should be 1, and is missing" in bad["results"][0]["problem"] and bad["results"][0]["result"]["met"] is True, bad)
    on = h.call("run_steps", steps=[{"tool": "eat", "arguments": {"item": "minecraft:stone"}}, has], keep_going=True, include_results=True)
    h.check("run_steps with keep_going runs the rest", not on["passed"] and on["steps_run"] == 2 and on["steps_passed"] == 1
            and "is not food" in on["results"][0]["error"] and on["results"][1]["result"]["met"] is True, on)
    h.refuses("run_steps", "there is no tool 'nope'", steps=[give, {"tool": "nope"}])
    h.refuses("run_steps", "cannot run itself", steps=[{"tool": "run_steps", "arguments": {"steps": []}}])
    h.refuses("run_steps", "unknown member 'args'", steps=[{"tool": "player_status", "args": {}}])
    h.check("run_steps refuses a list with a mistake before it does anything",
            h.call("wait_until", condition="item", item="minecraft:stone", count=7, timeout_seconds=1)["met"] is False)
    h.do("clear @s")
