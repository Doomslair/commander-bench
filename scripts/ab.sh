#!/usr/bin/env bash
# Paired A/B screen of a change to Forge, without rebuilding Forge.
#
#   scripts/ab.sh CLASSDIR [SUITE] [NAME]
#
# CLASSDIR holds compiled Forge classes to try (javac -d CLASSDIR -cp <forge jar> Changed.java ...).
# SUITE defaults to bench/speed-suite-quick.json (5 games, a few minutes).
# The current build (A) and the build with CLASSDIR ahead of Forge's jar (B) play the suite at the same time,
# two games each on a 4-core machine, so both see the same machine load. Run one after the other, identical
# builds differ by several percent; run together, the paired change is usually within about 1%.
# Prints whether every game played the same (an exact change) and the time change of the games that ended the same way.
set -euo pipefail
cd "$(dirname "$0")/.."
CLASSDIR=${1:?usage: scripts/ab.sh CLASSDIR [SUITE] [NAME]}
SUITE=${2:-bench/speed-suite-quick.json}
NAME=${3:-$(basename "$CLASSDIR")}
CLASSDIR=$(cd "$CLASSDIR" && pwd)
export JAVA_OPTS=${JAVA_OPTS:-"-Xmx3g -XX:+UseParallelGC"}
mkdir -p runs
scripts/run.sh speed --suite "$SUITE" --threads 2 --out "runs/ab-$NAME-a" > "runs/ab-$NAME-a.log" 2>&1 &
a=$!
BENCH_EXTRA_CP="$CLASSDIR" scripts/run.sh speed --suite "$SUITE" --threads 2 --out "runs/ab-$NAME-b" > "runs/ab-$NAME-b.log" 2>&1 &
b=$!
wait $a
wait $b
scripts/run.sh speed-compare --a "runs/ab-$NAME-a" --b "runs/ab-$NAME-b" 2>/dev/null | grep -aE "all |identical|ended the same|differs"
