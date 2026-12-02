#!/usr/bin/env bash
# One-time setup: fetch and build the Forge rules engine at a pinned commit, then build the bench engine.
# Needs: git, Java 17+ (21 recommended), Maven 3.8+. Takes ~5-10 minutes and ~3 GB of disk (Forge's card data).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FORGE="$ROOT/vendor/forge"
FORGE_REPO="${FORGE_REPO:-https://github.com/Card-Forge/forge.git}"
FORGE_COMMIT="${FORGE_COMMIT:-154fbc3cae08ba640b6d909ba9f4ccc023d0bc2b}"

need() { command -v "$1" >/dev/null 2>&1 || { echo "Missing $1. $2" >&2; exit 1; }; }
need git "Install git."
need java "Install a JDK 17 or newer (e.g. Temurin 21)."
need mvn "Install Apache Maven 3.8+."

if [ ! -d "$FORGE/.git" ]; then
  echo "==> Cloning Forge (GPL-3.0) into vendor/forge"
  mkdir -p "$ROOT/vendor"
  git clone --filter=blob:none "$FORGE_REPO" "$FORGE"
fi
echo "==> Checking out Forge $FORGE_COMMIT"
git -C "$FORGE" fetch --quiet origin "$FORGE_COMMIT" 2>/dev/null || true
git -C "$FORGE" checkout --quiet "$FORGE_COMMIT"

JAR="$(ls "$FORGE"/forge-gui-desktop/target/forge-gui-desktop-*-jar-with-dependencies.jar 2>/dev/null | head -1 || true)"
if [ -z "$JAR" ]; then
  echo "==> Building Forge (desktop module and its dependencies, tests skipped)"
  (cd "$FORGE" && mvn -q -B -DskipTests -pl forge-gui-desktop -am install)
  JAR="$(ls "$FORGE"/forge-gui-desktop/target/forge-gui-desktop-*-jar-with-dependencies.jar | head -1)"
fi

echo "==> Installing the Forge jar into the local Maven repository as commanderbench.vendor:forge-all:local"
mvn -q -B install:install-file -Dfile="$JAR" -DgroupId=commanderbench.vendor -DartifactId=forge-all \
  -Dversion=local -Dpackaging=jar -DgeneratePom=true

echo "==> Building the bench engine"
mvn -q -B -f "$ROOT/engine/pom.xml" -DskipTests package

echo
echo "Done. Next:"
echo "  scripts/run.sh proof            # prove the engine reuse in ~30 s"
echo "  scripts/run.sh server           # dashboard on http://127.0.0.1:8787"
echo "  scripts/test.sh                 # unit + engine tests"
