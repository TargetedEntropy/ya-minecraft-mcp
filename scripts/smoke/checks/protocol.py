"""The MCP server itself: labels, arguments, cancelling and security."""
import threading
import time


def run(h):
    h.refuses("recipes_search", "Unknown argument 'outptu'", outptu="minecraft:chest")
    h.refuses("screenshot", "Unknown argument 'save_baseline'", save_baseline="smoke")
    h.refuses("mod_config", "Unknown argument 'path'", mod_id="yamcmcp", path="tools.enableActions", value="false")
    labels(h)
    cancelling(h)
    security(h)


def labels(h):
    """What clients use to decide what to approve, and which tools this loader has."""
    tools = {t["name"]: t["annotations"] for t in h.mcp.rpc("tools/list")["tools"]}

    def label(name):
        return tools[name]["readOnlyHint"], tools[name]["destructiveHint"]

    ok = (all(label(n) == (True, False) for n in ("screenshot", "mod_config", "block_at"))
          and all(label(n) == (False, False) for n in ("push_settings", "packet_log", "export_data", "look_at"))
          and all(label(n) == (False, True) for n in ("screenshot_save_baseline", "run_command"))
          and (label("mod_config_set") == (False, True) if h.game.neoforge else "mod_config_set" not in tools))
    h.check("tool labels and loader-specific tools", ok)


def cancelling(h):
    """Cancelling a call ends it early, but only from the same session."""

    def cancel_from(session):
        replies = []
        call = {"jsonrpc": "2.0", "id": 77, "method": "tools/call", "params": {"name": "profile", "arguments": {"seconds": 6}}}
        waiting = threading.Thread(target=lambda: replies.append(h.mcp.request(call, session="one")[1]))
        start = time.monotonic()
        waiting.start()
        time.sleep(1)  # until the call is running
        h.mcp.request({"jsonrpc": "2.0", "method": "notifications/cancelled", "params": {"requestId": 77}}, session=session)
        waiting.join()
        return time.monotonic() - start, str(replies[0])

    seconds, reply = cancel_from("one")
    h.check("a client can cancel its own call", seconds < 5 and "Request cancelled" in reply, f"{seconds:.1f} s, {reply}")
    seconds, reply = cancel_from("two")
    h.check("a client cannot cancel another's call", seconds > 5 and "busy_in" in reply, f"{seconds:.1f} s, {reply}")


def security(h):
    logs = str(h.call("logs", logger="yamcmcp", limit=200))
    h.check("the logs tool shows the connect line without the token", "To connect Claude Code" in logs and h.mcp.token not in logs)
    status, _ = h.mcp.request({}, headers={"Origin": "null"})
    h.check("a null Origin is refused", status == 403, f"HTTP {status}")
    files = [h.game.log, h.game.dir / "logs/latest.log", h.game.dir / "logs/debug.log"]
    leaks = [str(f) for f in files if f.exists() and h.mcp.token in f.read_text(errors="replace")]
    h.check("the token is not in the log files", not leaks, leaks)
