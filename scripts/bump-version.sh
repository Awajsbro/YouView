#!/usr/bin/env bash
# Increment VERSION_CODE monotonically. VERSION_NAME defaults to 1.0.<code>
# so local builds stay aligned with ci-release-version.sh.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FILE="$ROOT/version.properties"
CODE="$(grep '^VERSION_CODE=' "$FILE" | cut -d= -f2)"
NAME="${1:-}"
NEXT=$((CODE + 1))
if [ -z "$NAME" ]; then
  NAME="1.0.${NEXT}"
fi
sed -i "s/^VERSION_CODE=.*/VERSION_CODE=${NEXT}/; s/^VERSION_NAME=.*/VERSION_NAME=${NAME}/" "$FILE"
grep -E '^VERSION_' "$FILE"
