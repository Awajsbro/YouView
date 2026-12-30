#!/usr/bin/env bash
# Build a test/debug APK signed with the Android debug keystore (no release key).
# applicationId gets the .debug suffix; ENABLE_TEST_HOOKS is on via version name.
#
# Usage:
#   ./scripts/build-test-apk.sh           # arm64 debug (default; device / arm64 emulator)
#   ./scripts/build-test-apk.sh x86_64    # x86_64 debug (CI emulator-smoke)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FLAVOR="${1:-arm64}"
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"

case "$FLAVOR" in
  x86_64|x86-64|emulator)
    TASK=":app:assembleX86_64Debug"
    APK_GLOB="app/build/outputs/apk/x86_64/debug/*.apk"
    ;;
  arm64|aarch64|device)
    TASK=":app:assembleArm64Debug"
    APK_GLOB="app/build/outputs/apk/arm64/debug/*.apk"
    ;;
  *)
    echo "Unknown flavor '$FLAVOR' (use x86_64 or arm64)" >&2
    exit 1
    ;;
esac

# Force test hooks on even if version.properties is plain semver.
# Always use a high versionCode so UpdateChecker does not show "Update available"
# against production manifests. Do not inherit ambient YOUVIEW_VERSION_CODE from
# release/CI (e.g. 39) — that was shipping test APKs that prompted for updates.
# Optional override: YOUVIEW_TEST_VERSION_CODE / YOUVIEW_TEST_VERSION_NAME.
export YOUVIEW_VERSION_CODE="${YOUVIEW_TEST_VERSION_CODE:-100000}"
export YOUVIEW_VERSION_NAME="${YOUVIEW_TEST_VERSION_NAME:-1.0.0-test}"
if [[ "$YOUVIEW_VERSION_NAME" != *[Tt][Ee][Ss][Tt]* ]]; then
  export YOUVIEW_VERSION_NAME="1.0.0-test"
fi

cd "$ROOT"
./gradlew "$TASK"

APK="$(ls -1 $APK_GLOB 2>/dev/null | head -n 1 || true)"
if [[ -z "$APK" || ! -f "$APK" ]]; then
  echo "Test APK was not produced for $TASK" >&2
  find app/build/outputs/apk -type f -name '*.apk' 2>/dev/null || true
  exit 1
fi

echo "Test APK: $APK"
echo "applicationId: io.github.awajsbro.youview.debug"
echo "versionName: $YOUVIEW_VERSION_NAME (ENABLE_TEST_HOOKS expected true)"
echo "Install: adb install -r \"$APK\""
echo "Hooks example:"
echo "  adb shell am broadcast -a app.youview.DEBUG_SEEK_NEAR_END -p io.github.awajsbro.youview.debug"
sha256sum "$APK"
