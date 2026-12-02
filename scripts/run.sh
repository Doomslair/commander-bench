#!/usr/bin/env bash
# Runs the Commander Bench engine. Forge needs its card scripts (res/) in the working directory,
# so this script changes into vendor/forge/forge-gui and passes absolute paths for everything else.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
FORGE="${FORGE_HOME:-$ROOT/vendor/forge}"
JAR="$(ls "$FORGE"/forge-gui-desktop/target/forge-gui-desktop-*-jar-with-dependencies.jar 2>/dev/null | head -1 || true)"
CLASSES="$ROOT/engine/target/classes"
if [[ -z "$JAR" || ! -d "$CLASSES" ]]; then
  echo "Engine not built. Run scripts/setup.sh first." >&2
  exit 1
fi
COMMIT="${FORGE_COMMIT:-$(git -C "$FORGE" rev-parse HEAD 2>/dev/null || echo unknown)}"
CALLER="$PWD"
cd "$FORGE/forge-gui"
# bench.cwd: relative file arguments are resolved against the caller's directory.
exec java ${JAVA_OPTS:--Xmx6g} -XX:+DisableExplicitGC -Djava.awt.headless=true -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
  -Dbench.cwd="$CALLER" -Dbench.forgeCommit="$COMMIT" -Dbench.runs="${BENCH_RUNS:-$ROOT/runs}" -Dbench.dashboard="$ROOT/dashboard" \
  -cp "$CLASSES:$JAR" bench.Main "$@"
