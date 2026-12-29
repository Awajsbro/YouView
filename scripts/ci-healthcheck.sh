#!/usr/bin/env bash
# Run the live YouTube health check and map exit codes for CI.
# 0 = compatible, 1 = breakage (fail), 2 = bot-check/network (warn, do not fail).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
set +e
"$ROOT/scripts/healthcheck.sh"
code=$?
set -e
if [ "$code" -eq 0 ]; then
  echo "Health check compatible."
  exit 0
fi
if [ "$code" -eq 2 ]; then
  echo "::warning::YouTube bot-check or network block (exit 2); not treated as an app breakage."
  echo "Health check blocked by YouTube or the network; continuing."
  exit 0
fi
echo "Health check reported a compatibility breakage (exit ${code})."
exit 1
