#!/usr/bin/env bash
# Runs every case N times (slow vs fast) and prints a Markdown table.
# Usage: scripts/benchmark.sh [runs]   (needs curl and python3)
set -euo pipefail
RUNS=${1:-7}
URL=${BASE_URL:-http://localhost:8080}
curl -sS "$URL/api/benchmark?runs=$RUNS" | python3 -c '
import json, sys
rows = json.load(sys.stdin)
print("| Case | Slow (median ms) | Fast (median ms) | Speed-up | Same result |")
print("|---|---:|---:|---:|:-:|")
for r in rows:
    same = "yes" if r["sameResult"] else "NO"
    print("| {} | {} | {} | {}x | {} |".format(r["caseId"], r["slowMedianMs"], r["fastMedianMs"], r["speedup"], same))
'
