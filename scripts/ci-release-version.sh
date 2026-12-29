#!/usr/bin/env bash
# Derive a monotonically increasing versionCode from git history.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
COUNT="$(git rev-list --count HEAD)"
BASE="$(grep '^VERSION_CODE=' version.properties | cut -d= -f2)"
NAME="$(grep '^VERSION_NAME=' version.properties | cut -d= -f2)"
if [ "$COUNT" -lt "$BASE" ]; then
  COUNT="$BASE"
fi
echo "VERSION_CODE=${COUNT}"
echo "VERSION_NAME=${NAME}"
echo "TAG=v${COUNT}"
