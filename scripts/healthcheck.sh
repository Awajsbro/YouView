#!/usr/bin/env bash
# CI-agnostic live compatibility check. Does not rebuild the APK.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT/tools/healthcheck"
if [ ! -d node_modules/playwright ]; then
  npm install --no-fund --no-audit
fi
npx playwright install firefox
node run.mjs "$@"
