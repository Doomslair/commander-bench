#!/usr/bin/env bash
# Runs the JUnit suite: pure logic (stats, library alignment, comparison) and short real Forge games
# (pinger damage vs. removal, demonstrated loop, determinism, decklist import). ~1 minute.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
exec mvn -q -B -f "$ROOT/engine/pom.xml" test "$@"
