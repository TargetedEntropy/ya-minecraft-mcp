#!/usr/bin/env bash
# Starts one build's test client and checks the tools over MCP. See scripts/smoke/__main__.py, or use --help.
exec python3 "$(dirname "$0")/smoke" "$@"
