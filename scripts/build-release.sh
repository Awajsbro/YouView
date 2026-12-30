#!/usr/bin/env bash
# Build a signed release APK. Requires YOUVIEW_SIGNING_BUNDLE or YOUVIEW_KEYSTORE (+ passwords).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"

# shellcheck source=ci-prepare-signing.sh
source "$ROOT/scripts/ci-prepare-signing.sh"

cleanup() {
  if [[ -n "${YOUVIEW_SIGNING_CLEANUP_DIR:-}" ]]; then
    rm -rf "$YOUVIEW_SIGNING_CLEANUP_DIR" 2>/dev/null || true
  fi
}
trap cleanup EXIT

export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
cd "$ROOT"
./gradlew :app:assembleArm64Release :app:testArm64DebugUnitTest
APK="$ROOT/app/build/outputs/apk/arm64/release/app-arm64-release.apk"
if [ ! -f "$APK" ]; then
  # Older AGP path fallback
  APK="$ROOT/app/build/outputs/apk/release/app-arm64-release.apk"
fi
if [ ! -f "$APK" ]; then
  echo "Release APK was not produced."
  exit 1
fi
BUILD_TOOLS="$(ls -1d "$ANDROID_HOME"/build-tools/* | sort -V | tail -n 1)"
"$BUILD_TOOLS/apksigner" verify --verbose "$APK"
"$ROOT/scripts/verify-apk-cert.sh" "$APK"

# aapt drops '_'-prefixed assets unless ignoreAssetsPattern is overridden.
# Fail the release if WebExtension locale packs did not land in the APK.
missing_locales=0
mapfile -t apk_entries < <(unzip -Z1 "$APK")
for path in \
  "assets/extensions/ublock/_locales/en/messages.json" \
  "assets/extensions/bgplay/_locales/en/messages.json" \
  "assets/extensions/ycs/_locales/en/messages.json"
do
  found=0
  for entry in "${apk_entries[@]}"; do
    if [ "$entry" = "$path" ]; then
      found=1
      break
    fi
  done
  if [ "$found" -eq 0 ]; then
    echo "Missing required extension locale asset in APK: $path" >&2
    missing_locales=1
  fi
done
if [ "$missing_locales" -ne 0 ]; then
  echo "Release APK is missing _locales packs; check androidResources.ignoreAssetsPattern." >&2
  exit 1
fi
echo "Extension _locales packs present in APK."

echo "Signed APK: $APK"
sha256sum "$APK"
