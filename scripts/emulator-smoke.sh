#!/usr/bin/env bash
# Emulator smoke: install the x86_64 APK, drive youView, capture screenshots + UI dumps.
# UI steps are best-effort; APK install failure is fatal.
# Usage: ./scripts/emulator-smoke.sh [apk-path]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APK="${1:-${APK:-}}"
OUT="${ROOT}/artifacts/emulator"
SEARCH_URL="https://m.youtube.com/results?search_query=official+music+video"
# Stable public VOD used when feed tap is unreliable in headless emu.
WATCH_URL="https://m.youtube.com/watch?v=aqz-KE-bpKQ"

if [[ -z "$APK" ]]; then
  echo "Usage: $0 <apk-path>  (or set APK)" >&2
  exit 1
fi
if [[ ! -f "$APK" ]]; then
  echo "APK not found: $APK" >&2
  exit 1
fi

mkdir -p "$OUT"
SUMMARY="${OUT}/summary.txt"
: > "$SUMMARY"

adb_cmd() { adb "$@"; }

log() {
  echo "$*" | tee -a "$SUMMARY"
}

wait_for_boot() {
  log "Waiting for device boot..."
  adb_cmd wait-for-device
  local i boot anim
  for i in $(seq 1 90); do
    boot="$(adb_cmd shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
    anim="$(adb_cmd shell getprop init.svc.bootanim 2>/dev/null | tr -d '\r' || true)"
    if [[ "$boot" == "1" && ( "$anim" == "stopped" || -z "$anim" ) ]]; then
      log "Device boot completed."
      return 0
    fi
    sleep 2
  done
  echo "Timed out waiting for sys.boot_completed." >&2
  return 1
}

screenshot() {
  local name="$1"
  local dest="${OUT}/${name}.png"
  if adb_cmd exec-out screencap -p > "$dest"; then
    log "Screenshot: $dest"
  else
    log "Screenshot failed: $name"
    rm -f "$dest"
    return 1
  fi
}

uidump() {
  local name="$1"
  local dest="${OUT}/${name}.xml"
  adb_cmd shell uiautomator dump /sdcard/youview-ui.xml >/dev/null 2>&1 || true
  adb_cmd pull /sdcard/youview-ui.xml "$dest" >/dev/null 2>&1 || true
  if [[ -f "$dest" ]]; then
    log "UI dump: $dest"
  fi
}

dump_has() {
  local file="$1"
  local needle="$2"
  [[ -f "$file" ]] && grep -q "$needle" "$file"
}

detect_package() {
  if adb_cmd shell pm path app.youview.debug >/dev/null 2>&1; then
    PKG="app.youview.debug"
  elif adb_cmd shell pm path app.youview >/dev/null 2>&1; then
    PKG="app.youview"
  else
    echo "Neither app.youview nor app.youview.debug is installed." >&2
    return 1
  fi
  ACTIVITY="${PKG}/app.youview.MainActivity"
  log "Using package ${PKG} (${ACTIVITY})"
}

screen_size() {
  local size
  size="$(adb_cmd shell wm size 2>/dev/null | tr -d '\r' | awk -F': ' '/Physical size|Override size/ { print $2 }' | tail -n 1)"
  W="${size%x*}"
  H="${size#*x}"
  if [[ -z "$W" || -z "$H" || "$W" == "$size" ]]; then
    W=1080
    H=1920
  fi
  CX=$((W / 2))
  CY=$((H / 2))
}

wait_for_boot

log "Installing ${APK}..."
if ! adb_cmd install -r -t "$APK"; then
  echo "APK install failed." >&2
  exit 1
fi

detect_package
screen_size

adb_cmd shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
adb_cmd shell wm dismiss-keyguard >/dev/null 2>&1 || true

log "Launching ${PKG}..."
adb_cmd shell am force-stop "$PKG" >/dev/null 2>&1 || true
adb_cmd shell am start -W -n "$ACTIVITY" >/dev/null 2>&1 || \
  adb_cmd shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
sleep 25
screenshot "01-launch" || true
uidump "01-launch"

log "Opening search..."
adb_cmd shell am start -a android.intent.action.VIEW -d "$SEARCH_URL" -n "$ACTIVITY" >/dev/null 2>&1 || true
sleep 15
screenshot "02-search" || true
uidump "02-search"

if dump_has "${OUT}/02-search.xml" 'app.youview:id/bottomBar'; then
  log "OK: bottomBar present on search"
else
  log "WARN: bottomBar missing on search dump"
fi

log "Opening watch URL (forces player session divert)..."
adb_cmd shell am start -a android.intent.action.VIEW -d "$WATCH_URL" -n "$ACTIVITY" >/dev/null 2>&1 || true
sleep 18
screenshot "03-watch" || true
uidump "03-watch"

if dump_has "${OUT}/03-watch.xml" 'app.youview:id/playerHost'; then
  log "OK: playerHost visible on watch (player session active)"
else
  log "FAIL?: playerHost missing on watch — browse divert may have failed"
fi
if dump_has "${OUT}/03-watch.xml" 'youview-watch-queue'; then
  log "FAIL?: legacy youview-watch-queue still present"
else
  log "OK: no legacy watch queue button"
fi

log "Swipe down on player for mini-player..."
# From upper-middle toward lower-middle.
adb_cmd shell input swipe "$CX" $((H / 4)) "$CX" $((H * 3 / 4)) 700 >/dev/null 2>&1 || true
sleep 4
screenshot "04-after-pull" || true
uidump "04-after-pull"

if dump_has "${OUT}/04-after-pull.xml" 'app.youview:id/miniChrome'; then
  log "OK: miniChrome after pull-down"
else
  log "WARN: miniChrome not found after pull (gesture may need playerHost)"
fi

# Re-expand via tap if mini is showing.
adb_cmd shell input tap "$CX" $((H - 200)) >/dev/null 2>&1 || true
sleep 3
adb_cmd shell am start -a android.intent.action.VIEW -d "$WATCH_URL" -n "$ACTIVITY" >/dev/null 2>&1 || true
sleep 10

log "Rotate to landscape via sensors..."
adb_cmd emu sensor set acceleration 9.81:0:0 >/dev/null 2>&1 || true
adb_cmd shell settings put system accelerometer_rotation 1 >/dev/null 2>&1 || true
# FULL_SENSOR listens to the accelerometer; also nudge user rotation as fallback.
adb_cmd shell wm user-rotation lock 1 >/dev/null 2>&1 || true
sleep 6
screenshot "05-landscape" || true
uidump "05-landscape"

if dump_has "${OUT}/05-landscape.xml" 'app.youview:id/bottomBar' && \
   ! grep -q 'playerHost' "${OUT}/05-landscape.xml" 2>/dev/null; then
  log "WARN: landscape dump still shows bottomBar without clear fullscreen"
fi
if dump_has "${OUT}/05-landscape.xml" 'app.youview:id/playerHost'; then
  log "OK: playerHost present in landscape"
fi

log "Rotate back to portrait..."
adb_cmd emu sensor set acceleration 0:9.81:0 >/dev/null 2>&1 || true
adb_cmd shell wm user-rotation lock 0 >/dev/null 2>&1 || true
sleep 5
screenshot "06-portrait" || true
uidump "06-portrait"

log "Smoke artifacts written to ${OUT}"
ls -l "$OUT" | tee -a "$SUMMARY" || true
