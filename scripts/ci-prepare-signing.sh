#!/usr/bin/env bash
# Load release signing from the committed keystore config.
# YOUVIEW_* environment variables override the file for local builds.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PROPS="$ROOT/signing/keystore.properties"

load_prop() {
  local key="$1"
  grep -E "^${key}=" "$PROPS" | head -n 1 | cut -d= -f2-
}

if [[ ! -f "$PROPS" ]]; then
  echo "Missing committed signing config: $PROPS"
  exit 1
fi

STORE_FILE_REL="$(load_prop storeFile)"
STORE_PASSWORD_DEFAULT="$(load_prop storePassword)"
KEY_ALIAS_DEFAULT="$(load_prop keyAlias)"
KEY_PASSWORD_DEFAULT="$(load_prop keyPassword)"

if [[ -z "${YOUVIEW_KEYSTORE:-}" ]]; then
  if [[ "$STORE_FILE_REL" = /* ]]; then
    YOUVIEW_KEYSTORE="$STORE_FILE_REL"
  else
    YOUVIEW_KEYSTORE="$ROOT/$STORE_FILE_REL"
  fi
fi
YOUVIEW_STORE_PASSWORD="${YOUVIEW_STORE_PASSWORD:-$STORE_PASSWORD_DEFAULT}"
YOUVIEW_KEY_ALIAS="${YOUVIEW_KEY_ALIAS:-$KEY_ALIAS_DEFAULT}"
YOUVIEW_KEY_PASSWORD="${YOUVIEW_KEY_PASSWORD:-$KEY_PASSWORD_DEFAULT}"

missing=()
for name in YOUVIEW_KEYSTORE YOUVIEW_STORE_PASSWORD YOUVIEW_KEY_ALIAS YOUVIEW_KEY_PASSWORD; do
  if [[ -z "${!name:-}" ]]; then
    missing+=("$name")
  fi
done
if [[ "${#missing[@]}" -gt 0 ]]; then
  echo "Missing signing values: ${missing[*]}"
  exit 1
fi
if [[ ! -s "$YOUVIEW_KEYSTORE" ]]; then
  echo "Keystore file is missing or empty: $YOUVIEW_KEYSTORE"
  exit 1
fi

export YOUVIEW_KEYSTORE YOUVIEW_STORE_PASSWORD YOUVIEW_KEY_ALIAS YOUVIEW_KEY_PASSWORD

if [[ -n "${GITHUB_ENV:-}" ]]; then
  {
    echo "YOUVIEW_KEYSTORE=${YOUVIEW_KEYSTORE}"
    echo "YOUVIEW_STORE_PASSWORD=${YOUVIEW_STORE_PASSWORD}"
    echo "YOUVIEW_KEY_ALIAS=${YOUVIEW_KEY_ALIAS}"
    echo "YOUVIEW_KEY_PASSWORD=${YOUVIEW_KEY_PASSWORD}"
  } >> "$GITHUB_ENV"
fi

echo "Release signing ready from ${YOUVIEW_KEYSTORE} (alias ${YOUVIEW_KEY_ALIAS})"
