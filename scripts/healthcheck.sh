#!/usr/bin/env bash
# CI-agnostic live compatibility check. Does not rebuild the APK.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT/tools/healthcheck"
if [ ! -d node_modules/playwright ]; then
  npm install --no-fund --no-audit
fi
if [ "${CI:-}" = "true" ]; then
  npx playwright install --with-deps firefox
else
  npx playwright install firefox
fi
node run.mjs "$@"
