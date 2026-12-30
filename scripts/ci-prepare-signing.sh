#!/usr/bin/env bash
# Prepare release signing from YOUVIEW_SIGNING_BUNDLE or an explicit keystore path.
# Bundle format: <hexPassword>:<base64 PKCS12> (password has no colon; alias youview).
# Never falls back to a committed keystore. Writes the PKCS12 outside the workspace.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
YOUVIEW_KEY_ALIAS="${YOUVIEW_KEY_ALIAS:-youview}"

mask_value() {
  local value="${1:-}"
  if [[ -n "${GITHUB_ACTIONS:-}" && -n "$value" ]]; then
    # Mask exact value and common whitespace-trimmed form.
    printf '%s\n' "$value" | sed 's/^/::add-mask::/'
  fi
}

fail_missing() {
  echo "Release signing is not configured." >&2
  echo "Set repository secret YOUVIEW_SIGNING_BUNDLE as <hexPassword>:<base64PKCS12>," >&2
  echo "or export YOUVIEW_KEYSTORE + YOUVIEW_STORE_PASSWORD + YOUVIEW_KEY_PASSWORD locally." >&2
  exit 1
}

# Prefer an already-exported keystore path (local builds / tests with a throwaway).
if [[ -n "${YOUVIEW_KEYSTORE:-}" ]]; then
  if [[ -z "${YOUVIEW_STORE_PASSWORD:-}" || -z "${YOUVIEW_KEY_PASSWORD:-}" ]]; then
    echo "YOUVIEW_KEYSTORE is set but store/key passwords are missing." >&2
    exit 1
  fi
  if [[ ! -s "$YOUVIEW_KEYSTORE" ]]; then
    echo "Keystore file is missing or empty: $YOUVIEW_KEYSTORE" >&2
    exit 1
  fi
  mask_value "$YOUVIEW_STORE_PASSWORD"
  mask_value "$YOUVIEW_KEY_PASSWORD"
  export YOUVIEW_KEYSTORE YOUVIEW_STORE_PASSWORD YOUVIEW_KEY_ALIAS YOUVIEW_KEY_PASSWORD
  echo "Release signing ready from keystore path (alias ${YOUVIEW_KEY_ALIAS})"
  return 0 2>/dev/null || exit 0
fi

if [[ -z "${YOUVIEW_SIGNING_BUNDLE:-}" ]]; then
  fail_missing
fi

mask_value "$YOUVIEW_SIGNING_BUNDLE"

# Strip all whitespace so a pasted trailing newline/space still parses.
BUNDLE="$(printf '%s' "$YOUVIEW_SIGNING_BUNDLE" | tr -d '[:space:]')"
PASSWORD="${BUNDLE%%:*}"
B64="${BUNDLE#*:}"

if [[ -z "$PASSWORD" || -z "$B64" || "$PASSWORD" == "$BUNDLE" ]]; then
  echo "YOUVIEW_SIGNING_BUNDLE must be <hexPassword>:<base64PKCS12>." >&2
  exit 1
fi

# Hex password: no colon, only [0-9a-fA-F].
if ! [[ "$PASSWORD" =~ ^[0-9a-fA-F]+$ ]]; then
  echo "YOUVIEW_SIGNING_BUNDLE password must be hex (no colon)." >&2
  exit 1
fi

mask_value "$PASSWORD"
mask_value "$B64"

TMP_ROOT="${RUNNER_TEMP:-${TMPDIR:-/tmp}}"
# Keep the keystore outside the repo checkout.
KEYSTORE_DIR="$(mktemp -d "${TMP_ROOT}/youview-signing.XXXXXX")"
KEYSTORE_PATH="${KEYSTORE_DIR}/youview-release.p12"

cleanup_youview_signing() {
  rm -rf "$KEYSTORE_DIR" 2>/dev/null || true
}
# Caller should also trap; export path for cleanup helpers.
export YOUVIEW_SIGNING_CLEANUP_DIR="$KEYSTORE_DIR"

if ! printf '%s' "$B64" | base64 -d > "$KEYSTORE_PATH" 2>/dev/null; then
  cleanup_youview_signing
  echo "Failed to base64-decode YOUVIEW_SIGNING_BUNDLE keystore." >&2
  exit 1
fi

if [[ ! -s "$KEYSTORE_PATH" ]]; then
  cleanup_youview_signing
  echo "Decoded keystore is empty." >&2
  exit 1
fi

# Never print password or path contents.
export YOUVIEW_KEYSTORE="$KEYSTORE_PATH"
export YOUVIEW_STORE_PASSWORD="$PASSWORD"
export YOUVIEW_KEY_PASSWORD="$PASSWORD"
export YOUVIEW_KEY_ALIAS

echo "Release signing ready from YOUVIEW_SIGNING_BUNDLE (alias ${YOUVIEW_KEY_ALIAS})"
