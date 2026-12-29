#!/usr/bin/env bash
# Decode the release keystore from CI secrets. Fail clearly when anything is missing.
set -euo pipefail
missing=()
for name in YOUVIEW_KEYSTORE_BASE64 YOUVIEW_STORE_PASSWORD YOUVIEW_KEY_ALIAS YOUVIEW_KEY_PASSWORD; do
  if [ -z "${!name:-}" ]; then
    missing+=("$name")
  fi
done
if [ "${#missing[@]}" -gt 0 ]; then
  echo "Missing GitHub Actions secrets: ${missing[*]}"
  echo "Refusing to build or publish an unsigned or differently signed APK."
  exit 1
fi
DEST="${RUNNER_TEMP:-/tmp}/youview-release.jks"
printf '%s' "$YOUVIEW_KEYSTORE_BASE64" | base64 --decode > "$DEST"
if [ ! -s "$DEST" ]; then
  echo "YOUVIEW_KEYSTORE_BASE64 did not decode to a keystore."
  exit 1
fi
if [ -n "${GITHUB_ENV:-}" ]; then
  echo "YOUVIEW_KEYSTORE=${DEST}" >> "$GITHUB_ENV"
fi
echo "Decoded release keystore to ${DEST}"
