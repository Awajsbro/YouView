#!/usr/bin/env bash
# Fail if the APK signer certificate SHA-256 differs from release-cert-sha256.txt.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APK="${1:-}"
EXPECTED_FILE="${2:-$ROOT/release-cert-sha256.txt}"

if [[ -z "$APK" || ! -f "$APK" ]]; then
  echo "Usage: $0 <apk> [expected-fingerprint-file]" >&2
  exit 1
fi
if [[ ! -f "$EXPECTED_FILE" ]]; then
  echo "Missing expected certificate fingerprint file: $EXPECTED_FILE" >&2
  exit 1
fi

normalize_fp() {
  # Strip whitespace/colons and uppercase for comparison.
  tr -d '[:space:]:' | tr 'a-f' 'A-F'
}

EXPECTED="$(normalize_fp < "$EXPECTED_FILE")"
if [[ ! "$EXPECTED" =~ ^[0-9A-F]{64}$ ]]; then
  echo "Expected fingerprint in $EXPECTED_FILE is not 64 hex chars." >&2
  exit 1
fi

ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
if [[ ! -d "$ANDROID_HOME/build-tools" ]]; then
  echo "Android build-tools not found under ANDROID_HOME=$ANDROID_HOME" >&2
  exit 1
fi
BUILD_TOOLS="$(ls -1d "$ANDROID_HOME"/build-tools/* | sort -V | tail -n 1)"
APKSIGNER="$BUILD_TOOLS/apksigner"
if [[ ! -x "$APKSIGNER" ]]; then
  echo "apksigner not found in $BUILD_TOOLS" >&2
  exit 1
fi

CERTS_OUT="$("$APKSIGNER" verify --print-certs "$APK" 2>&1)"
# apksigner prints: "Signer #1 certificate SHA-256 digest: ab:cd:..."
ACTUAL_RAW="$(printf '%s\n' "$CERTS_OUT" | grep -Eo 'SHA-256 digest:[[:space:]]*[0-9A-Fa-f:]+' | head -n 1 | awk '{print $NF}')"
if [[ -z "$ACTUAL_RAW" ]]; then
  echo "Could not parse APK signer SHA-256 from apksigner output:" >&2
  printf '%s\n' "$CERTS_OUT" >&2
  exit 1
fi
ACTUAL="$(printf '%s' "$ACTUAL_RAW" | normalize_fp)"

if [[ "$ACTUAL" != "$EXPECTED" ]]; then
  echo "APK signer certificate SHA-256 mismatch." >&2
  echo "  expected: $EXPECTED" >&2
  echo "  actual:   $ACTUAL" >&2
  exit 1
fi

echo "APK signer certificate SHA-256 matches release-cert-sha256.txt"
