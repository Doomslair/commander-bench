#!/usr/bin/env bash
# Runs scripts/run.sh with GC logging and reports the run's memory:
#   peak heap after GC  - the largest heap occupancy right after a collection (live data plus old-generation
#                         garbage not yet collected): comparable between runs with the same JVM options
#   peak heap after a full GC - the live data at the full collections (the steadiest of the three, if any ran)
#   peak RSS            - the process's resident memory, sampled every 0.5 s (follows the heap's committed size)
# Usage: scripts/peak-memory.sh OUT_FILE run.sh-arguments...   (JAVA_OPTS as for run.sh)
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$1"; shift
GCLOG="$(mktemp)"
export JAVA_OPTS="${JAVA_OPTS:--Xmx6g -XX:+UseParallelGC} -Xlog:gc:file=$GCLOG"
"$ROOT/scripts/run.sh" "$@" &
PID=$!
PEAK=0
while kill -0 "$PID" 2>/dev/null; do
  RSS=$(awk '/VmRSS/{print $2}' /proc/"$PID"/status 2>/dev/null || echo 0)
  [[ "${RSS:-0}" -gt "$PEAK" ]] && PEAK=$RSS
  sleep 0.5
done
wait "$PID" && RC=0 || RC=$?
HEAP=$(grep -oE -- '->[0-9]+M' "$GCLOG" | tr -dc '0-9\n' | sort -n | tail -1)
FULL=$(grep 'Pause Full' "$GCLOG" | grep -oE -- '->[0-9]+M' | tr -dc '0-9\n' | sort -n | tail -1)
NFULL=$(grep -c 'Pause Full' "$GCLOG" || true)
GCS=$(grep -c 'Pause' "$GCLOG" || true)
printf 'peak heap after GC: %s MB\npeak heap after a full GC (live data): %s MB (%s full GCs)\npeak RSS: %s MB\nGC pauses: %s\nexit: %s\n' \
  "${HEAP:-?}" "${FULL:-none}" "$NFULL" "$((PEAK / 1024))" "$GCS" "$RC" > "$OUT"
cat "$OUT"
rm -f "$GCLOG"
exit "$RC"
