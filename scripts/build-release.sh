#!/usr/bin/env bash
# Build a signed release APK.
# Defaults come from signing/keystore.properties; YOUVIEW_* env vars override them.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# shellcheck source=ci-prepare-signing.sh
source "$ROOT/scripts/ci-prepare-signing.sh"
export ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
cd "$ROOT"
./gradlew :app:assembleRelease :app:testDebugUnitTest
APK="$ROOT/app/build/outputs/apk/release/app-release.apk"
if [ ! -f "$APK" ]; then
  echo "Release APK was not produced."
  exit 1
fi
BUILD_TOOLS="$(ls -1d "$ANDROID_HOME"/build-tools/* | sort -V | tail -n 1)"
"$BUILD_TOOLS/apksigner" verify --verbose "$APK"
echo "Signed APK: $APK"
sha256sum "$APK"
