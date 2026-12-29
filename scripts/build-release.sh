#!/usr/bin/env bash
# Build a signed release APK. Keystore and passwords come from the environment.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
: "${YOUVIEW_KEYSTORE:?Set YOUVIEW_KEYSTORE to the release keystore path}"
: "${YOUVIEW_STORE_PASSWORD:?Set YOUVIEW_STORE_PASSWORD}"
: "${YOUVIEW_KEY_ALIAS:?Set YOUVIEW_KEY_ALIAS}"
: "${YOUVIEW_KEY_PASSWORD:?Set YOUVIEW_KEY_PASSWORD}"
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
