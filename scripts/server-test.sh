#!/usr/bin/env bash
# Checks the recipe and task tools on a real server. See scripts/smoke/server_test.py, or use --help.
exec python3 "$(dirname "$0")/smoke/server_test.py" "$@"
