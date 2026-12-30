#!/usr/bin/env bash
# Decode YOUVIEW_SIGNING_BUNDLE (or YOUVIEW_KEYSTORE) and verify the certificate
# fingerprint matches release-cert-sha256.txt. Does not build or publish.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
EXPECTED_FILE="${1:-$ROOT/release-cert-sha256.txt}"

# shellcheck source=ci-prepare-signing.sh
source "$ROOT/scripts/ci-prepare-signing.sh"

cleanup() {
  if [[ -n "${YOUVIEW_SIGNING_CLEANUP_DIR:-}" ]]; then
    rm -rf "$YOUVIEW_SIGNING_CLEANUP_DIR" 2>/dev/null || true
  fi
}
trap cleanup EXIT

normalize_fp() {
  tr -d '[:space:]:' | tr 'a-f' 'A-F'
}

EXPECTED="$(normalize_fp < "$EXPECTED_FILE")"
if [[ ! "$EXPECTED" =~ ^[0-9A-F]{64}$ ]]; then
  echo "Expected fingerprint in $EXPECTED_FILE is not 64 hex chars." >&2
  exit 1
fi

# keytool prints "SHA256: AB:CD:..." — pass the password via env, not argv.
ACTUAL_RAW="$(
  keytool -list -v \
    -keystore "$YOUVIEW_KEYSTORE" \
    -storepass:env YOUVIEW_STORE_PASSWORD \
    -alias "$YOUVIEW_KEY_ALIAS" 2>/dev/null \
    | grep -E '^\s*SHA256:' | head -n 1 | awk '{print $2}'
)"
if [[ -z "$ACTUAL_RAW" ]]; then
  echo "Could not read certificate SHA-256 from keystore (alias ${YOUVIEW_KEY_ALIAS})." >&2
  exit 1
fi
ACTUAL="$(printf '%s' "$ACTUAL_RAW" | normalize_fp)"

if [[ "$ACTUAL" != "$EXPECTED" ]]; then
  echo "Signing certificate SHA-256 mismatch." >&2
  echo "  expected: $EXPECTED" >&2
  echo "  actual:   $ACTUAL" >&2
  exit 1
fi

echo "YOUVIEW signing material matches release-cert-sha256.txt (alias ${YOUVIEW_KEY_ALIAS})"
