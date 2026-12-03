#!/usr/bin/env bash
# Starts Forge's desktop game (the patched build from setup.sh) with Commander Bench built in:
# the "Commander Bench" button on Forge's home screen opens deck testing, goldfish runs and tournaments.
# Forge's crash reporter (Sentry) is switched off, so nothing is sent anywhere.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
FORGE="${FORGE_HOME:-$ROOT/vendor/forge}"
JAR="$(ls "$FORGE"/forge-gui-desktop/target/forge-gui-desktop-*-jar-with-dependencies.jar 2>/dev/null | head -1 || true)"
if [[ -z "$JAR" ]]; then
  echo "Forge is not built. Run scripts/setup.sh first." >&2
  exit 1
fi
CLASSES="$ROOT/engine/target/classes"
if [[ ! -d "$CLASSES/bench/ui" ]]; then
  echo "Commander Bench is not built (the home-screen button will be missing). Run scripts/setup.sh." >&2
fi
COMMIT="${FORGE_COMMIT:-$(git -C "$FORGE" rev-parse HEAD 2>/dev/null || echo unknown)}"
mkdir -p "${BENCH_RUNS:-$ROOT/runs}"
cd "$FORGE/forge-gui"   # Forge loads its card data (res/) from here
# JVM module access Forge's own launcher passes (from forge-gui-desktop/pom.xml).
OPENS=(
  --add-opens java.desktop/java.beans=ALL-UNNAMED
  --add-opens java.desktop/javax.swing.border=ALL-UNNAMED
  --add-opens java.desktop/javax.swing.event=ALL-UNNAMED
  --add-opens java.desktop/sun.swing=ALL-UNNAMED
  --add-opens java.desktop/java.awt.image=ALL-UNNAMED
  --add-opens java.desktop/java.awt.color=ALL-UNNAMED
  --add-opens java.desktop/sun.awt.image=ALL-UNNAMED
  --add-opens java.desktop/javax.swing=ALL-UNNAMED
  --add-opens java.desktop/java.awt=ALL-UNNAMED
  --add-opens java.base/java.util=ALL-UNNAMED
  --add-opens java.base/java.lang=ALL-UNNAMED
  --add-opens java.base/java.lang.reflect=ALL-UNNAMED
  --add-opens java.base/java.text=ALL-UNNAMED
  --add-opens java.desktop/java.awt.font=ALL-UNNAMED
  --add-opens java.base/jdk.internal.misc=ALL-UNNAMED
  --add-opens java.base/sun.nio.ch=ALL-UNNAMED
  --add-opens java.base/java.nio=ALL-UNNAMED
  --add-opens java.base/java.math=ALL-UNNAMED
  --add-opens java.base/java.util.concurrent=ALL-UNNAMED
  --add-opens java.base/java.net=ALL-UNNAMED
)
# Bench runs are saved to runs/ in this repository.
exec java ${FORGE_JAVA_OPTS:--Xmx6g -XX:+UseParallelGC} -XX:-DontCompileHugeMethods -Dsentry.enabled=false -Dfile.encoding=UTF-8 "${OPENS[@]}" \
  -Dbench.forgeCommit="$COMMIT" -Dbench.runs="${BENCH_RUNS:-$ROOT/runs}" \
  -cp "$CLASSES:$JAR" forge.view.Main "$@"
