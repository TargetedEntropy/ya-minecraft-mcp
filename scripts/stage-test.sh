#!/usr/bin/env bash
# Starts one build's test client in a normal world and plays stages of the game with the tools only. See scripts/smoke/stage_test.py.
exec python3 "$(dirname "$0")/smoke/stage_test.py" "$@"
