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
echo "==> Checking out Forge $FORGE_COMMIT and applying patches/forge"
git -C "$FORGE" fetch --quiet origin "$FORGE_COMMIT" 2>/dev/null || true
# --force drops earlier patch versions; the patches are re-applied right after.
git -C "$FORGE" checkout --quiet --force "$FORGE_COMMIT"
# Files a patch adds are untracked after it is applied; remove them so the patch applies again (build output is kept).
git -C "$FORGE" clean -fdq -- ':(glob)*/src/main/java/**'
for p in "$ROOT"/patches/forge/*.patch; do
  [ -e "$p" ] || continue
  git -C "$FORGE" apply --whitespace=nowarn "$p"
  echo "    applied $(basename "$p")"
done

# Rebuild Forge when there is no jar yet, or when the commit or the patches changed since the last build.
STAMP="$FORGE/.commander-bench-build"
WANT="$( { echo "$FORGE_COMMIT"; cat "$ROOT"/patches/forge/*.patch 2>/dev/null; } | sha256sum | cut -c1-16)"
JAR="$(ls "$FORGE"/forge-gui-desktop/target/forge-gui-desktop-*-jar-with-dependencies.jar 2>/dev/null | head -1 || true)"
if [ -z "$JAR" ] || [ "$(cat "$STAMP" 2>/dev/null || true)" != "$WANT" ]; then
  echo "==> Building Forge (desktop game and its modules, tests skipped; several minutes)"
  (cd "$FORGE" && mvn -q -B -DskipTests -pl forge-gui-desktop -am install)
  JAR="$(ls "$FORGE"/forge-gui-desktop/target/forge-gui-desktop-*-jar-with-dependencies.jar | head -1)"
  echo "$WANT" > "$STAMP"
fi

echo "==> Installing the Forge jar into the local Maven repository as commanderbench.vendor:forge-all:local"
mvn -q -B install:install-file -Dfile="$JAR" -DgroupId=commanderbench.vendor -DartifactId=forge-all \
  -Dversion=local -Dpackaging=jar -DgeneratePom=true

echo "==> Building the bench engine"
mvn -q -B -f "$ROOT/engine/pom.xml" -DskipTests package

echo
echo "Done. Next:"
echo "  scripts/import-deck.sh mydeck.txt   # import a decklist into Forge (or run it with no file and paste)"
echo "  scripts/forge.sh                    # open Forge's desktop game and playtest it"
echo "  scripts/test.sh                     # tests"
