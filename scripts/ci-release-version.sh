#!/usr/bin/env bash
# Derive a monotonically increasing versionCode from git history.
# versionName tracks the same counter as 1.0.<versionCode> so every release
# is distinguishable without a manual bump commit.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
COUNT="$(git rev-list --count HEAD)"
BASE="$(grep '^VERSION_CODE=' version.properties | cut -d= -f2)"
if [ "$COUNT" -lt "$BASE" ]; then
  COUNT="$BASE"
fi
# Patch = versionCode. Keep major.minor fixed; never emit "test"/"-pr" markers
# here (those gate ENABLE_TEST_HOOKS for debug APKs only).
NAME="1.0.${COUNT}"
echo "VERSION_CODE=${COUNT}"
echo "VERSION_NAME=${NAME}"
echo "TAG=v${COUNT}"
