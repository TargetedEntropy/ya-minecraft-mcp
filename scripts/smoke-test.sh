#!/usr/bin/env bash
# Launch one node's dev test client (auto-joins world "mcptest"), call a battery of tools over MCP,
# print one line per tool and exit non-zero if any failed.
#   scripts/smoke-test.sh 1.21.1-fabric [--keep]     (--keep leaves the client running)
# Needs xvfb-run when there is no display.
set -uo pipefail
NODE=${1:?usage: smoke-test.sh <node> [--keep]}
KEEP=${2:-}
cd "$(dirname "$0")/.."
LOG=build/smoke/$NODE.log
mkdir -p build/smoke
PORT=25599

port_busy() { (exec 3<>/dev/tcp/127.0.0.1/$PORT) 2>/dev/null; }
if port_busy; then echo "port $PORT already in use (another client running?)"; exit 2; fi

# Fresh game folders show the accessibility onboarding screen instead of the title screen.
mkdir -p "run-test/$NODE"
[ -f "run-test/$NODE/options.txt" ] || printf 'onboardAccessibility:false\npauseOnLostFocus:false\ntutorialStep:none\nsoundCategory_master:0.0\n' >"run-test/$NODE/options.txt"

# Headless (Xvfb) has no GLX visual for NeoForge's early loading window on newer versions: turn it off.
if [ -z "${DISPLAY:-}" ] && [[ "$NODE" == *-neoforge ]]; then
    mkdir -p "run-test/$NODE/config"
    F="run-test/$NODE/config/fml.toml"
    if [ -f "$F" ]; then sed -i 's/^earlyWindowControl = true/earlyWindowControl = false/' "$F"; else echo 'earlyWindowControl = false' >"$F"; fi
fi

RUN=(./gradlew ":$NODE:runTestClient" --no-configuration-cache)
[ -z "${DISPLAY:-}" ] && RUN=(xvfb-run -a "${RUN[@]}")
"${RUN[@]}" >"$LOG" 2>&1 &
GRADLE_PID=$!

game_pids() { # JVMs running this node's game (their command line names the node's build dir)
    for p in $(pgrep java); do tr '\0' ' ' <"/proc/$p/cmdline" 2>/dev/null | grep -q "versions/$NODE/" && echo "$p"; done
}
stop() {
    [ "$KEEP" = "--keep" ] && return
    local pids; pids="$(game_pids) $GRADLE_PID"
    kill $pids 2>/dev/null
    for _ in $(seq 1 20); do kill -0 $pids 2>/dev/null || break; sleep 1; done
    kill -9 $pids 2>/dev/null
    wait "$GRADLE_PID" 2>/dev/null
}
trap stop EXIT

TOKEN_FILE=run-test/$NODE/config/yamcmcp-token.txt
for _ in $(seq 1 600); do
    grep -q 'YAMC MCP server listening' "$LOG" 2>/dev/null && break
    if ! kill -0 "$GRADLE_PID" 2>/dev/null || grep -qE 'Incompatible mods found|Crash report|---- Minecraft Crash|Mixin apply.* failed|BUILD FAILED' "$LOG"; then
        echo "client failed before the server started; see $LOG"; grep -E 'ERROR|Exception|error:|requires|Caused by' "$LOG" | head -15; exit 1
    fi
    sleep 1
done
grep -q 'YAMC MCP server listening' "$LOG" || { echo "server did not start; see $LOG"; exit 1; }
TOKEN=$(cat "$TOKEN_FILE")

call() { # tool json-args -> prints result JSON
    curl -s -m 60 "http://127.0.0.1:$PORT/mcp" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
        -H 'Accept: application/json, text/event-stream' \
        -d "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"$1\",\"arguments\":$2}}"
}

# text of a tool result, evaluated with python: t is the parsed JSON
pj() { python3 -c 'import sys,json; t=json.loads(json.load(sys.stdin)["result"]["content"][0]["text"]); print(eval(sys.argv[1]))' "$1"; }

# Wait until the player is in the world.
for _ in $(seq 1 300); do call player_status '{}' | grep -q 'health' && break; sleep 1; done
sleep 3

FAIL=0
result() { # PASS|FAIL description
    [ "$1" = PASS ] || FAIL=$((FAIL + 1))
    printf '%s %s\n' "$1" "$2"
}
expect() { # expected isError (true|false), tool, args, [expected substring]
    local out verdict=FAIL
    out=$(call "$2" "$3")
    grep -q "\"isError\":$1" <<<"$out" && grep -q -- "${4:-}" <<<"$out" && verdict=PASS
    result "$verdict" "$(printf '%-18s %s' "$2" "${out:0:160}")"
}
check() { expect false "$@"; }  # tool args [expected substring]
refuses() { expect true "$@"; } # tool args expected error text

check player_status '{}' health
check player_inventory '{}'
check world_info '{}'
check mods_list '{"query":"yamc"}' yamcmcp
check send_chat '{"message":"smoke test chat"}'
check run_command '{"command":"time set day"}'
sleep 2
check events_since '{"since":0,"limit":1000}' join_world
check chat_history '{"limit":5}' 'smoke test chat'
check block_at '{"x":0,"y":64,"z":0}'
check scan_area '{"radius":3}'
check nearby_entities '{"radius":32}'
check look_target '{}'
check hud '{}'
check registry_list '{}'
check registry_entry '{"registry":"minecraft:worldgen/biome","id":"minecraft:plains"}' plains
check registry_entry '{"registry":"minecraft:item","id":"minecraft:diamond"}' diamond
check tags_of '{"registry":"minecraft:item","id":"minecraft:oak_planks"}' planks
check tag_members '{"registry":"minecraft:item","tag":"minecraft:logs"}' log
check recipe_get '{"id":"minecraft:oak_planks"}' oak_planks
check recipes_search '{"output":"minecraft:crafting_table"}' crafting_table
check craft_plan '{"item":"minecraft:chest"}'
check item_tooltip '{"item":"minecraft:diamond_sword"}'
check advancements '{}'
check statistics '{}'
check loot_table '{"id":"minecraft:blocks/oak_log"}'
check structure_info '{"id":"minecraft:village_plains"}'
check locate_biome '{"biome":"minecraft:plains"}'
check locate_structure '{"structure":"#minecraft:village","radius_chunks":100}' search_limit_chunks
result "$(call locate_structure '{"structure":"minecraft:stronghold"}' | pj '"PASS" if t["found"] and "search_limit_chunks" not in t else "FAIL"')" "stronghold search reports no limit"
check fishing_status '{}' holding_rod
check highlight '{"x":0,"y":64,"z":0,"label":"smoke"}' marker_id
check screenshot '{}'
check screenshot '{"max_width":320,"dy":6,"pitch":60}' distance_from_player
check screenshot '{"max_width":320,"yaw":180}' distance_from_player
check clear_highlights '{}'
check look_at '{"yaw":0,"pitch":0}'
check select_slot '{"slot":1}'
check export_data '{"what":["tags"]}' directory
# Mod development tools
check logs '{"logger":"yamcmcp","limit":20}' 'YAMC MCP server listening'
LOGS=$(call logs '{"logger":"yamcmcp","limit":200}')
result "$(grep -q 'To connect Claude Code' <<<"$LOGS" && ! grep -qF -- "$TOKEN" <<<"$LOGS" && echo PASS || echo FAIL)" "logs tool shows the connect line without the token"
check exceptions '{}' distinct
check asset_audit '{"namespace":"minecraft","limit":5}' entries_with_problems
check block_inspect '{}' in_sync
check reload '{"what":"all"}' duration_ms
read -r PX PY PZ < <(call block_inspect '{}' | pj '"%d %d %d" % (t["client"]["pos"]["x"], t["client"]["pos"]["y"], t["client"]["pos"]["z"])')
call run_command "{\"command\":\"setblock $((PX + 2)) $PY $PZ minecraft:hopper\"}" >/dev/null
call run_command "{\"command\":\"summon minecraft:pig $((PX - 2)) $PY $PZ\"}" >/dev/null
sleep 2
check capabilities_at "{\"x\":$((PX + 2)),\"y\":$PY,\"z\":$PZ}" slot_count
EID=$(call nearby_entities '{"type":"minecraft:pig","radius":16}' | pj 't["items"][0]["entity_id"]')
check entity_inspect "{\"entity_id\":${EID:-0}}" goals
check tick_control '{"action":"freeze"}' '"frozen\\":true'
check tick_control '{"action":"step","ticks":5}' stepped
check tick_control '{"action":"unfreeze"}' '"frozen\\":false'
check gametest_run '{"mode":"list"}' count
check packet_log '{"action":"start"}' active
check look_at '{"yaw":90,"pitch":0}'
sleep 1
check packet_log '{"action":"status"}' by_type
check packet_log '{"action":"stop"}' active
check mod_config '{"mod_id":"yamcmcp"}' configs
refuses mod_config '{"mod_id":"yamcmcp","path":"tools.enableActions","value":"false"}' 'only reads'
if [[ "$NODE" == *-neoforge ]]; then
    refuses mod_config_set '{"mod_id":"yamcmcp","path":"tools.enableActions","value":"false"}' 'own settings'
    # Flip one of NeoForge's own on/off settings, read it back, and restore it.
    setting() { call mod_config '{"mod_id":"neoforge"}' | pj "$1"; }
    read -r CPATH OLD < <(setting 'next("%s %s" % (v["path"], str(v["value"]).lower()) for c in t["configs"] for v in c.get("values", []) if isinstance(v.get("value"), bool) and "restart" not in v)')
    NEW=$([ "$OLD" = true ] && echo false || echo true)
    for V in "$NEW" "$OLD"; do
        check mod_config_set "{\"mod_id\":\"neoforge\",\"path\":\"$CPATH\",\"value\":\"$V\"}" "value\\\\\":$V"
        NOW=$(setting "next(str(v['value']).lower() for c in t['configs'] for v in c.get('values', []) if v['path'] == '$CPATH')")
        result "$([ -n "$V" ] && [ "$NOW" = "$V" ] && echo PASS || echo FAIL)" "neoforge $CPATH reads back as $V (got $NOW)"
    done
else
    refuses mod_config_set '{"mod_id":"minecraft","path":"a","value":"1"}' 'no shared config system'
fi
check keybinds '{"query":"jump"}' key.jump
check key_press '{"name":"key.jump","ticks":2}' pressed
check perf '{}' mspt_average
check mixins '{}' configs
check mixins '{"target":"net.minecraft.client.Minecraft"}' applied
check open_inventory '{}'
sleep 1
check screen_widgets '{}' widgets
check widget_click '{"index":"0"}' handled
check close_screen '{}'
refuses screenshot '{"save_baseline":"smoke"}' screenshot_save_baseline
check screenshot_save_baseline '{"max_width":320,"hide_hud":true,"name":"smoke"}' baseline_saved
check screenshot '{"max_width":320,"hide_hud":true,"compare_baseline":"smoke"}' differing_pixels

# The labels clients use to decide what to approve, and which tools this loader has.
LABELS=$(curl -s -m 10 "http://127.0.0.1:$PORT/mcp" -H "Authorization: Bearer $TOKEN" -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}' | python3 -c '
import json, sys
node, t = sys.argv[1], {x["name"]: x["annotations"] for x in json.load(sys.stdin)["result"]["tools"]}
reads = lambda n: t[n]["readOnlyHint"] and not t[n]["destructiveHint"]
changes = lambda n: not t[n]["readOnlyHint"] and not t[n]["destructiveHint"]
destroys = lambda n: not t[n]["readOnlyHint"] and t[n]["destructiveHint"]
ok = (all(map(reads, ["screenshot", "mod_config", "block_at"])) and all(map(changes, ["push_settings", "packet_log", "export_data", "look_at"]))
      and all(map(destroys, ["screenshot_save_baseline", "run_command"]))
      and (destroys("mod_config_set") if node.endswith("-neoforge") else "mod_config_set" not in t))
print("PASS" if ok else "FAIL")' "$NODE")
result "${LABELS:-FAIL}" "tool labels and loader-specific tools"

# Security: a null Origin is refused, and the token is not in the game's logs.
CODE=$(curl -s -m 10 -o /dev/null -w '%{http_code}' "http://127.0.0.1:$PORT/mcp" -H 'Origin: null' -H "Authorization: Bearer $TOKEN" -d '{}')
result "$([ "$CODE" = 403 ] && echo PASS || echo FAIL)" "null Origin refused (HTTP $CODE)"
LEAKS=$(grep -lF -- "$TOKEN" "$LOG" "run-test/$NODE/logs/latest.log" "run-test/$NODE/logs/debug.log" 2>/dev/null)
result "$([ -z "$LEAKS" ] && echo PASS || echo FAIL)" "token not in the log files ${LEAKS:+(found in: $LEAKS)}"

echo "$NODE: $FAIL failed"
[ "$FAIL" = 0 ]
