#!/usr/bin/env bash
# Increment VERSION_CODE monotonically and optionally set VERSION_NAME.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FILE="$ROOT/version.properties"
CODE="$(grep '^VERSION_CODE=' "$FILE" | cut -d= -f2)"
NAME="${1:-}"
NEXT=$((CODE + 1))
if [ -n "$NAME" ]; then
  sed -i "s/^VERSION_CODE=.*/VERSION_CODE=${NEXT}/; s/^VERSION_NAME=.*/VERSION_NAME=${NAME}/" "$FILE"
else
  sed -i "s/^VERSION_CODE=.*/VERSION_CODE=${NEXT}/" "$FILE"
fi
grep -E '^VERSION_' "$FILE"
