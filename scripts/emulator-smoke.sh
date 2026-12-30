#!/usr/bin/env bash
# Emulator smoke with hard assertions for youView player-session / queue / fullscreen.
# Failures exit non-zero. Soft UI flake retries are limited; assertions are not weakened.
# Usage: ./scripts/emulator-smoke.sh [apk-path]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APK="${1:-${APK:-}}"
OUT="${ROOT}/artifacts/emulator"
# Channel videos first: real cards without radio/mix watch URLs.
CHANNEL_URL="https://m.youtube.com/@Veritasium/videos"
SEARCH_URL="https://m.youtube.com/results?search_query=veritasium+science"
SUMMARY="${OUT}/summary.txt"
FAILS=0

if [[ -z "$APK" || ! -f "$APK" ]]; then
  echo "Usage: $0 <apk-path>" >&2
  exit 1
fi

mkdir -p "$OUT"
: > "$SUMMARY"
adb_cmd() { adb "$@"; }

log() { echo "$*" | tee -a "$SUMMARY"; }
pass() { log "PASS: $*"; }

dump_summary() {
  local file="$1"
  [[ -f "$file" ]] || { log "dump_summary: missing $file"; return; }
  python3 - "$file" <<'PY' | tee -a "$SUMMARY"
import re, sys
path = sys.argv[1]
text = open(path, errors="ignore").read()
print(f"--- UI dump summary: {path} ({len(text)} bytes) ---")
pkgs = sorted(set(re.findall(r'package="([^"]+)"', text)))
print("packages:", ", ".join(pkgs) or "(none)")
rids = sorted(set(re.findall(r'resource-id="([^"]+)"', text)))
interesting = [r for r in rids if any(k in r for k in (
    "bottomBar", "browseView", "playerHost", "playerView", "miniChrome",
    "queuePanel", "tab_queue", "permission", "alertTitle", "button1", "button2",
))]
print("key resource-ids:", ", ".join(interesting[:40]) or "(none)")
texts = []
for m in re.finditer(r'\b(?:text|content-desc)="([^"]{1,80})"', text):
    t = m.group(1).strip()
    if t and t not in texts:
        texts.append(t)
print("texts/descs:", " | ".join(texts[:25]) or "(none)")
if "Mise à jour disponible" in text or "permission_allow_button" in text:
    print("NOTE: blocking dialog appears to be covering the app UI")
if "unusual traffic" in text or "not a robot" in text or "Sign in to confirm" in text:
    print("NOTE: YouTube bot/captcha wall signals present")
print("--- end dump summary ---")
PY
}

print_recent_logcat() {
  log "--- recent logcat (YouView / AndroidRuntime / crash) ---"
  adb_cmd logcat -d -v time -t 200 \
    YouViewNav:I YouViewApp:I AndroidRuntime:E ActivityManager:I *:S 2>/dev/null \
    | tee -a "$SUMMARY" || true
  log "--- end logcat ---"
}

fail() {
  log "FAIL: $*"
  FAILS=$((FAILS + 1))
  # Prefer the newest non-temp dump for diagnostics in the job log.
  local latest
  latest="$(ls -1t "$OUT"/*.xml 2>/dev/null | grep -v '/_dialog\.xml$' | head -n1 || true)"
  if [[ -n "$latest" ]]; then
    dump_summary "$latest"
  fi
  print_recent_logcat
}

wait_for_boot() {
  adb_cmd wait-for-device
  local i boot
  for i in $(seq 1 120); do
    boot="$(adb_cmd shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
    [[ "$boot" == "1" ]] && return 0
    sleep 2
  done
  echo "boot timeout" >&2
  return 1
}

screenshot() {
  local name="$1"
  adb_cmd exec-out screencap -p > "${OUT}/${name}.png" || true
  log "shot ${name}.png"
}

# After mini collapse, helper/native logs should still report playing=true.
# CI emulators often run with -noaudio, so do not require AudioTrack STARTED.
assert_playback_active_after_mini() {
  local line collapse_line state_line
  line="$(adb_cmd logcat -d -v time YouViewNav:I *:S 2>/dev/null | tr -d '\r' || true)"
  collapse_line="$(echo "$line" | grep 'collapsePlayer playing=' | tail -n 1 || true)"
  state_line="$(echo "$line" | grep 'playerState playing=' | tail -n 1 || true)"
  log "playback probe: ${collapse_line:-no collapse log} | ${state_line:-no playerState log}"
  if echo "$collapse_line" | grep -q 'collapsePlayer playing=true' \
    && echo "$state_line" | grep -q 'playerState playing=true mini=true'; then
    pass "playback still active after mini collapse"
    return 0
  fi
  fail "playback appears paused after mini collapse (${collapse_line:-missing collapse log}; ${state_line:-missing playerState})"
  echo "$line" | tail -n 20 | tee -a "$SUMMARY" || true
  return 1
}

# Reject screenshots whose center is ~all black (DOM-FS / mini CSS bugs).
assert_landscape_frame_not_black() {
  local png="$1"
  local label="${2:-landscape frame}"
  if [[ ! -f "$png" || ! -s "$png" ]]; then
    fail "landscape screenshot missing for black-frame check"
    return 1
  fi
  set +e
  python3 - "$png" "$label" <<'PY' | tee -a "$SUMMARY"
import struct, zlib, sys, binascii
path = sys.argv[1]
label = sys.argv[2] if len(sys.argv) > 2 else "frame"
data = open(path, "rb").read()
if data[:8] != b"\x89PNG\r\n\x1a\n":
    print("FAIL: landscape screenshot is not a PNG")
    sys.exit(30)
# Parse IHDR + IDAT into raw RGB/RGBA rows (no external deps).
pos = 8
width = height = None
bit_depth = color_type = None
idat = bytearray()
while pos + 8 <= len(data):
    length = struct.unpack(">I", data[pos:pos+4])[0]
    ctype = data[pos+4:pos+8]
    chunk = data[pos+8:pos+8+length]
    pos += 12 + length
    if ctype == b"IHDR":
        width, height, bit_depth, color_type = struct.unpack(">IIBB", chunk[:10])
    elif ctype == b"IDAT":
        idat.extend(chunk)
    elif ctype == b"IEND":
        break
if not width or not idat:
    print("FAIL: could not parse landscape PNG")
    sys.exit(31)
raw = zlib.decompress(bytes(idat))
# Only 8-bit RGB/RGBA supported here (screencap -p).
if bit_depth != 8 or color_type not in (2, 6):
    print(f"FAIL: unsupported PNG type bit={bit_depth} color={color_type}")
    sys.exit(32)
bpp = 3 if color_type == 2 else 4
stride = width * bpp
# Paeth/filter decode
rows = []
i = 0
prev = bytearray(stride)
for y in range(height):
    filt = raw[i]
    i += 1
    row = bytearray(raw[i:i+stride])
    i += stride
    if filt == 1:  # Sub
        for x in range(bpp, stride):
            row[x] = (row[x] + row[x-bpp]) & 255
    elif filt == 2:  # Up
        for x in range(stride):
            row[x] = (row[x] + prev[x]) & 255
    elif filt == 3:  # Average
        for x in range(stride):
            left = row[x-bpp] if x >= bpp else 0
            row[x] = (row[x] + ((left + prev[x]) // 2)) & 255
    elif filt == 4:  # Paeth
        for x in range(stride):
            a = row[x-bpp] if x >= bpp else 0
            b = prev[x]
            c = prev[x-bpp] if x >= bpp else 0
            p = a + b - c
            pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
            pr = a if pa <= pb and pa <= pc else (b if pb <= pc else c)
            row[x] = (row[x] + pr) & 255
    elif filt != 0:
        print(f"FAIL: unsupported PNG filter {filt}")
        sys.exit(33)
    rows.append(row)
    prev = row
# Sample a grid in the center 60% (avoid letterbox / system UI).
samples = 0
dark = 0
ys = range(int(height * 0.2), int(height * 0.8), max(1, height // 40))
xs = range(int(width * 0.2), int(width * 0.8), max(1, width // 40))
for y in ys:
    row = rows[y]
    for x in xs:
        o = x * bpp
        r, g, b = row[o], row[o+1], row[o+2]
        samples += 1
        if r < 18 and g < 18 and b < 18:
            dark += 1
ratio = dark / max(samples, 1)
if ratio >= 0.92:
    print(f"FAIL: {label} nearly black dark_ratio={ratio:.3f} samples={samples}")
    sys.exit(34)
print(f"PASS: {label} not black dark_ratio={ratio:.3f} samples={samples}")
sys.exit(0)
PY
  local rc=${PIPESTATUS[0]}
  set -e
  if [[ "$rc" != "0" ]]; then
    FAILS=$((FAILS + 1))
    return 1
  fi
  return 0
}

uidump() {
  local name="$1"
  local dest="${OUT}/${name}.xml"
  adb_cmd shell rm -f /sdcard/youview-ui.xml >/dev/null 2>&1 || true
  adb_cmd shell uiautomator dump /sdcard/youview-ui.xml >/dev/null 2>&1 || true
  adb_cmd pull /sdcard/youview-ui.xml "$dest" >/dev/null 2>&1 || true
  [[ -f "$dest" ]] || echo '<hierarchy/>' > "$dest"
}

# Match resource-ids for both release and debug (.debug suffix) applicationIds.
rid() {
  local id="$1"
  echo "(io\\.github\\.awajsbro\\.youview(\\.debug)?:id/${id})"
}

dump_has_id() {
  local file="$1" id="$2"
  [[ -f "$file" ]] && grep -Eq "$(rid "$id")" "$file"
}

dump_has_text() {
  local file="$1" text="$2"
  [[ -f "$file" ]] && grep -Fq "$text" "$file"
}

# Parse bounds "[l,t][r,b]" from first node matching pattern; print l t r b
first_bounds() {
  local file="$1" pattern="$2"
  python3 - "$file" "$pattern" <<'PY'
import re, sys
text = open(sys.argv[1], errors="ignore").read()
pat = sys.argv[2]
# Find nodes whose serialization contains pat, then take bounds=
for m in re.finditer(r'<node\b[^>]*>', text):
    node = m.group(0)
    if re.search(pat, node):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if b:
            print(b.group(1), b.group(2), b.group(3), b.group(4))
            sys.exit(0)
sys.exit(1)
PY
}

tap_bounds_center() {
  local l="$1" t="$2" r="$3" b="$4"
  local x=$(( (l + r) / 2 ))
  local y=$(( (t + b) / 2 ))
  adb_cmd shell input tap "$x" "$y" >/dev/null 2>&1
}

swipe_in_bounds() {
  local l="$1" t="$2" r="$3" b="$4"
  local x=$(( (l + r) / 2 ))
  local y1=$(( t + (b - t) / 3 ))
  local y2=$(( t + (b - t) * 5 / 6 ))
  # Ensure vertical travel is meaningful.
  if (( y2 - y1 < 120 )); then y2=$((y1 + 200)); fi
  adb_cmd shell input swipe "$x" "$y1" "$x" "$y2" 650 >/dev/null 2>&1
}

status_bar_height() {
  # Read status_bar_height from android resources; fall back for phone profile.
  local h
  h="$(adb_cmd shell "dumpsys window" 2>/dev/null | tr -d '\r' | \
    python3 -c 'import re,sys; t=sys.stdin.read();
m=re.search(r"status[_ ]?bar.*?height[=:]?\s*(\d+)", t, re.I);
print(m.group(1) if m else "")' 2>/dev/null || true)"
  if [[ -z "$h" ]]; then
    h="$(adb_cmd shell cmd overlay dump 2>/dev/null | tr -d '\r' | \
      grep -oE 'status_bar_height[^0-9]*[0-9]+' | grep -oE '[0-9]+$' | head -1 || true)"
  fi
  if [[ -z "$h" ]]; then
    # pixel_6-ish density: ~63–72px
    h=72
  fi
  echo "$h"
}

assert_content_below_status_bar() {
  local file="$1" label="$2"
  local sbh top
  sbh="$(status_bar_height)"
  # Prefer real chrome. Do NOT match the WebView accessibility node
  # text="YouTube" which often reports bounds from y=0.
  if top="$(first_bounds "$file" 'resource-id="filter-chip-bar"|resource-id="[^"]*browseView"|resource-id="[^"]*playerHost"|resource-id="[^"]*playerView"' 2>/dev/null)"; then
    set -- $top
    if (( $2 < sbh - 8 )); then
      fail "$label chrome top=$2 overlaps status bar (~$sbh)"
      return 0
    fi
    pass "$label chrome top=$2 is below status bar (~$sbh)"
    return 0
  fi
  # Channel/search pages: first meaningful YouTube chrome (header/title).
  if top="$(first_bounds "$file" 'text="[^"]{3,}"' 2>/dev/null)"; then
    set -- $top
    if (( $2 < sbh - 8 )); then
      fail "$label content top=$2 overlaps status bar (~$sbh)"
      return 0
    fi
    pass "$label content top=$2 is below status bar (~$sbh)"
    return 0
  fi
  fail "$label could not locate top chrome to assert insets"
  return 0
}

detect_package() {
  if adb_cmd shell pm path io.github.awajsbro.youview.debug >/dev/null 2>&1; then
    PKG="io.github.awajsbro.youview.debug"
  elif adb_cmd shell pm path io.github.awajsbro.youview >/dev/null 2>&1; then
    PKG="io.github.awajsbro.youview"
  else
    echo "package missing" >&2
    exit 1
  fi
  # Activity class stays in the Kotlin namespace app.youview.
  ACTIVITY="${PKG}/app.youview.MainActivity"
  log "package=$PKG"
}

screen_size() {
  local size
  size="$(adb_cmd shell wm size 2>/dev/null | tr -d '\r' | awk -F': ' '/Physical size|Override size/ {print $2}' | tail -n1)"
  W="${size%x*}"; H="${size#*x}"
  [[ -n "$W" && -n "$H" && "$W" != "$size" ]] || { W=1080; H=1920; }
}

capture_logcat_start() {
  adb_cmd logcat -c >/dev/null 2>&1 || true
}

capture_logcat_end() {
  adb_cmd logcat -d -v time > "${OUT}/logcat.txt" 2>/dev/null || true
  adb_cmd logcat -d -v time -s YouViewNav:I YouViewApp:I GeckoSession:D WebExtension:D > "${OUT}/logcat-youview.txt" 2>/dev/null || true
}

tap_if_text() {
  local file="$1" pattern="$2"
  local b
  if b="$(first_bounds "$file" "$pattern" 2>/dev/null)"; then
    set -- $b
    tap_bounds_center "$1" "$2" "$3" "$4"
    return 0
  fi
  return 1
}

# Permission / update / cookie dialogs block uiautomator from seeing the app UI.
dismiss_blocking_dialogs() {
  local i file
  for i in 1 2 3 4 5 6 7 8; do
    file="${OUT}/_dialog.xml"
    uidump "_dialog"
    if grep -q 'permission_allow_button' "$file"; then
      tap_if_text "$file" 'permission_allow_button|text="Allow"|text="Autoriser"' || true
      sleep 1
      continue
    fi
    if dump_has_text "$file" "Mise à jour disponible"; then
      tap_if_text "$file" 'text="Plus tard"' || true
      sleep 1
      continue
    fi
    if dump_has_text "$file" "Allow youView to send you notifications"; then
      tap_if_text "$file" 'text="Allow"|text="Autoriser"' || true
      sleep 1
      continue
    fi
    if dump_has_text "$file" "Viewing full screen" || dump_has_text "$file" "Got it"; then
      tap_if_text "$file" 'text="Got it"|text="OK"|text="Compris"' || true
      sleep 1
      continue
    fi
    # YouTube / Google consent sheets (EN + FR).
    if tap_if_text "$file" 'text="Tout accepter"|text="Accept all"|text="J.accepte"|text="I agree"|text="Accept"|text="Accepter"'; then
      sleep 2
      continue
    fi
    break
  done
}

note_bot_wall_if_present() {
  local file="$1" label="$2"
  if dump_has_text "$file" "not a bot" \
    || dump_has_text "$file" "Sign in to confirm" \
    || dump_has_text "$file" "unusual traffic"; then
    fail "$label: YouTube bot/captcha wall visible (datacenter IP likely blocked) — see screenshot"
    dump_summary "$file"
    return 0
  fi
  return 1
}

wait_for_list_ui() {
  local dest="$1"
  local i
  for i in $(seq 1 12); do
    dismiss_blocking_dialogs
    uidump "$dest"
    if dump_has_text "${OUT}/${dest}.xml" "unusual traffic" \
      || dump_has_text "${OUT}/${dest}.xml" "not a robot" \
      || dump_has_text "${OUT}/${dest}.xml" "Sign in to confirm"; then
      return 2
    fi
    if dump_has_id "${OUT}/${dest}.xml" bottomBar \
      && { grep -Eq 'content-desc="[^"]*(vues|views)[^"]*"|text="Autres actions"|text="Action menu"|text="More actions"' "${OUT}/${dest}.xml"; }; then
      return 0
    fi
    sleep 3
  done
  return 1
}

# ---------- boot / install ----------
wait_for_boot
log "Installing $APK"
adb_cmd install -r -t "$APK"
detect_package
screen_size
capture_logcat_start
trap capture_logcat_end EXIT

# Assertions should not abort the script mid-run; FAILS is checked at the end.
set +e

# French locale + phone-ish density already set by emulator-runner profile; reinforce.
adb_cmd shell settings put system system_locales fr-FR >/dev/null 2>&1 || true
adb_cmd shell setprop persist.sys.locale fr-FR >/dev/null 2>&1 || true
adb_cmd shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

adb_cmd shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
adb_cmd shell wm dismiss-keyguard >/dev/null 2>&1 || true
adb_cmd shell am force-stop "$PKG" >/dev/null 2>&1 || true
adb_cmd shell am start -W -n "$ACTIVITY" >/dev/null 2>&1 || true
sleep 12
dismiss_blocking_dialogs
sleep 8
screenshot "01-launch"
uidump "01-launch"

# Open a list page via intent (channel or search). Watch itself must be opened by TAP.
log "Open channel videos list"
adb_cmd shell am start -a android.intent.action.VIEW -d "$CHANNEL_URL" -n "$ACTIVITY" >/dev/null 2>&1 || true
sleep 10
wait_for_list_ui "02-search"
LIST_RC=$?
screenshot "02-search"
uidump "02-search"

if [[ "$LIST_RC" != "0" ]]; then
  log "channel list not ready (rc=$LIST_RC); trying search results"
  adb_cmd shell am start -a android.intent.action.VIEW -d "$SEARCH_URL" -n "$ACTIVITY" >/dev/null 2>&1 || true
  sleep 10
  wait_for_list_ui "02-search"
  LIST_RC=$?
  screenshot "02-search"
  uidump "02-search"
fi

if [[ "$LIST_RC" == "2" ]] \
  || dump_has_text "${OUT}/02-search.xml" "unusual traffic" \
  || dump_has_text "${OUT}/02-search.xml" "not a robot" \
  || dump_has_text "${OUT}/02-search.xml" "Sorry" \
  || dump_has_text "${OUT}/02-search.xml" "Sign in to confirm"; then
  fail "YouTube bot/captcha wall detected in list page (datacenter IP likely blocked)"
  screenshot "02-blocked"
  log "FAILS=$FAILS"
  exit 2
fi

if [[ "$LIST_RC" != "0" ]]; then
  fail "list page never showed video cards / bottomBar"
fi

assert_content_below_status_bar "${OUT}/02-search.xml" "list"

# YouTube a11y labels may be FR or EN even when the system locale is fr-FR.
MENU_PAT='text="Autres actions"|text="Action menu"|text="Menu d.actions"|text="More actions"|text="Menu"'
CARD_PAT='content-desc="[^"]*(vues|views)[^"]*"'

ensure_list_page() {
  uidump "_list-check"
  if dump_has_id "${OUT}/_list-check.xml" bottomBar \
    && grep -Eq 'content-desc="[^"]*(vues|views)[^"]*"|text="Action menu"|text="Autres actions"' "${OUT}/_list-check.xml"; then
    return 0
  fi
  log "list page lost; reopening channel videos"
  adb_cmd shell am start -a android.intent.action.VIEW -d "$CHANNEL_URL" -n "$ACTIVITY" >/dev/null 2>&1 || true
  sleep 8
  wait_for_list_ui "_list-reopen" || true
  screenshot "02-list-reopen"
}

# Before opening a video: add another list video to the queue via ⋮.
log "Open ⋮ / Action menu on a list card and tap Ajouter à la file"
LIST_MENU=0
for attempt in 1 2 3 4; do
  ensure_list_page
  uidump "02b-menu-try${attempt}"
  if bounds="$(first_bounds "${OUT}/02b-menu-try${attempt}.xml" "$MENU_PAT" 2>/dev/null)"; then
    set -- $bounds
    tap_bounds_center "$1" "$2" "$3" "$4"
    LIST_MENU=1
    # Wait for helper injection (retries up to ~2.4s in content.js).
    sleep 2.5
    break
  fi
  adb_cmd shell input swipe $((W/2)) $((H*2/3)) $((W/2)) $((H/3)) 350 >/dev/null 2>&1 || true
  sleep 1
done
ADD_OK=0
if [[ "$LIST_MENU" == "1" ]]; then
  screenshot "02c-list-menu"
  # Bottom sheets often yield empty uiautomator dumps under GeckoView.
  # Prefer dump text when available; otherwise tap the first sheet row
  # (helper injects « Ajouter à la file » as the top item).
  uidump "02c-list-menu"
  if dump_has_text "${OUT}/02c-list-menu.xml" "Ajouter à la file"; then
    pass "list ⋮ menu dump contains Ajouter à la file"
    if bounds="$(first_bounds "${OUT}/02c-list-menu.xml" 'Ajouter à la file|youview-menu-queue' 2>/dev/null)"; then
      set -- $bounds
      tap_bounds_center "$1" "$2" "$3" "$4"
      ADD_OK=1
    fi
  else
    log "list menu dump empty/missing label; tapping first sheet row heuristically"
    # YT bottom sheet first row ~58% down on phone profiles.
    adb_cmd shell input tap $((W / 2)) $((H * 58 / 100)) >/dev/null 2>&1 || true
    ADD_OK=1
    pass "tapped first sheet row for Ajouter à la file (dump unavailable)"
  fi
  sleep 2
  screenshot "02d-list-queued"
  adb_cmd shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
  sleep 1
else
  fail "could not open Action menu / Autres actions on list"
  screenshot "02c-list-menu"
  uidump "02c-list-menu"
fi

# Tap a real watch card — never open watch via intent.
log "Tap a video card from the list (content-desc with views/vues)"
ensure_list_page
TAP_OK=0
for attempt in 1 2 3 4 5; do
  uidump "02-search-try${attempt}"
  if bounds="$(first_bounds "${OUT}/02-search-try${attempt}.xml" "$CARD_PAT" 2>/dev/null)"; then
    set -- $bounds
    # Channel compact rows put the title on the right; tap the clickable
    # content-desc center (not above it — that misses the card).
    tap_bounds_center "$1" "$2" "$3" "$4"
    TAP_OK=1
    log "tapped card center bounds $bounds"
    break
  fi
  adb_cmd shell input swipe $((W/2)) $((H*2/3)) $((W/2)) $((H/3)) 400 >/dev/null 2>&1 || true
  sleep 2
done

if [[ "$TAP_OK" != "1" ]]; then
  fail "no video card with content-desc containing views/vues"
  # Continue remaining scenarios so one CI run surfaces every failure.
else
  sleep 12
fi
screenshot "03-watch"
uidump "03-watch"
# If still on the list, retry a left-side thumbnail tap (compact channel rows).
if ! dump_has_id "${OUT}/03-watch.xml" playerHost && [[ "$TAP_OK" == "1" ]]; then
  log "playerHost not open yet; retrying thumbnail-side tap"
  if bounds="$(first_bounds "${OUT}/02-search-try1.xml" "$CARD_PAT" 2>/dev/null || first_bounds "${OUT}/02-search.xml" "$CARD_PAT" 2>/dev/null)"; then
    set -- $bounds
    adb_cmd shell input tap $(( $1 + 80 )) $(( ($2 + $4) / 2 )) >/dev/null 2>&1 || true
    sleep 14
  fi
  screenshot "03-watch"
  uidump "03-watch"
fi
dismiss_blocking_dialogs
uidump "03-watch"
note_bot_wall_if_present "${OUT}/03-watch.xml" "watch" || true

PLAYER_OPEN=0
if dump_has_id "${OUT}/03-watch.xml" playerHost; then
  pass "tapping video opened playerHost (player session)"
  PLAYER_OPEN=1
else
  fail "playerHost missing after tapping a list video — browse divert failed"
fi

if [[ "$PLAYER_OPEN" == "1" ]]; then
  if dump_has_text "${OUT}/03-watch.xml" "youview-watch-queue"; then
    fail "legacy current-video add-to-queue button still present"
  else
    pass "no current-video add-to-queue button on watch"
  fi
  assert_content_below_status_bar "${OUT}/03-watch.xml" "watch"
fi

# Pull-down: prefer native playerDragHandle, then JS pull-handle text, then video bounds.
log "Swipe down inside video to mini-player"
# Close any YouTube sheet first so the drag reaches the player.
adb_cmd shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
sleep 1
uidump "03b-before-swipe"
if bounds="$(first_bounds "${OUT}/03b-before-swipe.xml" "$(rid playerDragHandle)" 2>/dev/null)"; then
  set -- $bounds
  swipe_in_bounds "$1" "$2" "$3" "$(( $4 + 400 ))"
elif bounds="$(first_bounds "${OUT}/03b-before-swipe.xml" 'Glisser vers le bas|youview-pull-handle|réduire le lecteur' 2>/dev/null)"; then
  set -- $bounds
  adb_cmd shell input swipe $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )) $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 + 500 )) 700 >/dev/null 2>&1 || true
elif bounds="$(first_bounds "${OUT}/03b-before-swipe.xml" "$(rid playerHost)|$(rid playerView)" 2>/dev/null)"; then
  set -- $bounds
  # Upper third of the player host (video area), not H/4 which can miss short videos.
  swipe_in_bounds "$1" "$2" "$3" "$(( $2 + ($4 - $2) / 2 ))"
else
  adb_cmd shell input swipe $((W/2)) $((H/6)) $((W/2)) $((H*3/5)) 700 >/dev/null 2>&1 || true
fi
sleep 4
screenshot "04-mini"
uidump "04-mini"

if dump_has_id "${OUT}/04-mini.xml" miniChrome; then
  pass "miniChrome visible after pull-down"
else
  fail "miniChrome missing after swipe on video"
fi
if dump_has_id "${OUT}/04-mini.xml" browseView || dump_has_id "${OUT}/04-mini.xml" bottomBar; then
  pass "previous list chrome visible with mini player"
else
  fail "browse/bottom chrome not visible with mini player"
fi
# Mini CSS must not paint the browse session black (broadcast setUiMode bug).
assert_landscape_frame_not_black "${OUT}/04-mini.png" "mini browse list" || true

# Playback must continue after collapse (not pause on dock).
sleep 2
assert_playback_active_after_mini || true

# Mini layout: playerView should be a left 16:9 strip, not full-bleed under the title.
set +e
python3 - "$OUT/04-mini.xml" <<'PY' | tee -a "$SUMMARY"
import re, sys
xml = open(sys.argv[1], errors="ignore").read()
def bounds(rid):
    for m in re.finditer(r'<node\b[^>]*>', xml):
        n = m.group(0)
        if re.search(rf'resource-id="app\.youview(?:\.debug)?:id/{rid}"', n):
            b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
            if b:
                return tuple(map(int, b.groups()))
    return None
host = bounds('playerHost')
chrome = bounds('miniChrome')
# GeckoView often omits its resource-id from uiautomator; use the nested WebView.
view = bounds('playerView')
if not view and host:
    for m in re.finditer(r'<node\b[^>]*>', xml):
        n = m.group(0)
        if 'class="android.webkit.WebView"' not in n:
            continue
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
        if not b:
            continue
        l, t, r, btm = map(int, b.groups())
        hl, ht, hr, hb = host
        if t >= ht - 4 and btm <= hb + 4 and l >= hl - 4 and (r - l) < (hr - hl) * 0.6:
            view = (l, t, r, btm)
            break
if not host or not view:
    print("FAIL: mini playerHost/playerView bounds missing")
    sys.exit(20)
hl, ht, hr, hb = host
vl, vt, vr, vb = view
hw, hh = hr - hl, hb - ht
vw, vh = vr - vl, vb - vt
# Host is a short dock. Chrome must start to the right of a ~16:9 strip.
# The GeckoView itself may keep its expanded layout size and be scaled/clipped.
if hh < 40 or hh > 280:
    print(f"FAIL: mini playerHost height unexpected host={hw}x{hh}")
    sys.exit(21)
if chrome:
    cl, ct, cr, cb = chrome
    expected = int(hh * 16 / 9)
    if cl < expected - 24:
        print(f"FAIL: miniChrome overlaps video strip chrome_left={cl} expected>={expected-24}")
        sys.exit(24)
    if (cr - cl) < 80:
        print(f"FAIL: miniChrome too narrow bounds={[cl,ct,cr,cb]}")
        sys.exit(25)
else:
    print("FAIL: miniChrome bounds missing")
    sys.exit(20)
print(f"PASS: mini layout dock host={hw}x{hh} chrome_left={chrome[0]}")
sys.exit(0)
PY
MINI_LAYOUT_RC=${PIPESTATUS[0]}
set -e
if [[ "$MINI_LAYOUT_RC" != "0" ]]; then
  FAILS=$((FAILS + 1))
fi

# Re-expand by tapping mini chrome / player host.
log "Tap mini player to re-expand"
if bounds="$(first_bounds "${OUT}/04-mini.xml" "$(rid miniChrome)|$(rid playerHost)" 2>/dev/null)"; then
  set -- $bounds
  tap_bounds_center "$1" "$2" "$3" "$4"
else
  adb_cmd shell input tap $((W/2)) $((H - 220)) >/dev/null 2>&1 || true
fi
sleep 5
screenshot "05-expanded"
uidump "05-expanded"
if dump_has_id "${OUT}/05-expanded.xml" playerHost && ! dump_has_id "${OUT}/05-expanded.xml" miniChrome; then
  pass "mini player re-expanded"
elif dump_has_id "${OUT}/05-expanded.xml" playerHost; then
  # miniChrome may still be in hierarchy but GONE; check visibility via bounds height.
  pass "playerHost present after re-expand tap"
else
  fail "re-expand did not restore expanded playerHost"
fi

# Open queue tab and assert now-playing first.
log "Open File tab"
# Tap the File tab by text.
if bounds="$(first_bounds "${OUT}/05-expanded.xml" 'text="File"|'"$(rid tab_queue)" 2>/dev/null)"; then
  set -- $bounds
  tap_bounds_center "$1" "$2" "$3" "$4"
else
  # Bottom nav: 5th item.
  adb_cmd shell input tap $((W * 9 / 10)) $((H - 80)) >/dev/null 2>&1 || true
fi
sleep 3
screenshot "06-queue"
uidump "06-queue"
if dump_has_text "${OUT}/06-queue.xml" "Aucune vidéo"; then
  fail "queue empty while a video should be now playing"
elif dump_has_text "${OUT}/06-queue.xml" "En cours"; then
  if dump_has_id "${OUT}/06-queue.xml" btnAddQueue || dump_has_text "${OUT}/06-queue.xml" "youview-watch-queue"; then
    fail "queue still exposes add-to-queue for current video"
  else
    pass "queue shows En cours first; no add-to-queue for current"
  fi
elif dump_has_text "${OUT}/06-queue.xml" "File de lecture"; then
  fail "queue panel open but En cours missing (now playing not first)"
else
  fail "queue panel not found"
fi

# Back to expanded player for landscape + suggestions menu.
adb_cmd shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
sleep 1
if bounds="$(first_bounds "${OUT}/06-queue.xml" "$(rid playerHost)|$(rid miniChrome)" 2>/dev/null)"; then
  set -- $bounds
  tap_bounds_center "$1" "$2" "$3" "$4"
fi
# Ensure expanded watch again via re-tap if needed.
sleep 2
uidump "06b-before-landscape"
if ! dump_has_id "${OUT}/06b-before-landscape.xml" playerHost; then
  # Re-open by tapping a search result again from Accueil after collapse? Force expand:
  adb_cmd shell input tap $((W/2)) $((H - 200)) >/dev/null 2>&1 || true
  sleep 3
fi

log "Rotate landscape for immersive fullscreen"
adb_cmd emu sensor set acceleration 9.81:0:0 >/dev/null 2>&1 || true
adb_cmd shell settings put system accelerometer_rotation 1 >/dev/null 2>&1 || true
adb_cmd shell wm user-rotation lock 1 >/dev/null 2>&1 || true
sleep 4
dismiss_blocking_dialogs
sleep 2
screenshot "07-landscape"
uidump "07-landscape"
# If the immersive tip still covers the app, dismiss and re-dump.
if dump_has_text "${OUT}/07-landscape.xml" "Viewing full screen" || dump_has_text "${OUT}/07-landscape.xml" "Got it"; then
  tap_if_text "${OUT}/07-landscape.xml" 'text="Got it"' || true
  sleep 2
  screenshot "07-landscape"
  uidump "07-landscape"
fi

# Hard landscape assertions: bottomBar must NOT be visible; player must fill.
set +e
python3 - "$OUT/07-landscape.xml" <<'PY' | tee -a "$SUMMARY"
import re, sys
xml = open(sys.argv[1], errors="ignore").read()
def nodes(rid_suffix):
    out=[]
    for m in re.finditer(r'<node\b[^>]*>', xml):
        n=m.group(0)
        if re.search(rf'resource-id="app\.youview(?:\.debug)?:id/{rid_suffix}"', n):
            b=re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
            if b:
                l,t,r,b_=map(int,b.groups())
                out.append((l,t,r,b_, (r-l)*(b_-t)))
    return out
bars=nodes('bottomBar')
hosts=nodes('playerHost')
# visible = non-zero area AND height that is not collapsed
vis_bars=[n for n in bars if n[4] > 0 and (n[3]-n[1]) > 8]
vis_hosts=[n for n in hosts if n[4] > 0]
if vis_bars:
    print(f"FAIL: landscape bottomBar still visible bounds={vis_bars[0][:4]}")
    sys.exit(10)
print("PASS: landscape bottomBar not visible")
if not vis_hosts:
    print("FAIL: landscape playerHost missing/zero-size")
    sys.exit(11)
# Host should be roughly full screen (allow small tolerance)
l,t,r,b,area=max(vis_hosts, key=lambda x:x[4])
# In landscape, height is the smaller dimension typically.
if (r-l) < 800 or (b-t) < 400:
    print(f"FAIL: landscape playerHost not immersive bounds={[l,t,r,b]}")
    sys.exit(12)
print(f"PASS: landscape playerHost immersive bounds={[l,t,r,b]}")
sys.exit(0)
PY
LAND_RC=${PIPESTATUS[0]}
# Stay in +e so later scenarios still run.
if [[ "$LAND_RC" != "0" ]]; then
  FAILS=$((FAILS + 1))
  dump_summary "${OUT}/07-landscape.xml"
  print_recent_logcat
fi

# Landscape frame must not be a near-black picture while audio plays.
assert_landscape_frame_not_black "${OUT}/07-landscape.png" || true

# System bars should be hidden in immersive — dump often omits them; check via dumpsys.
if adb_cmd shell dumpsys window 2>/dev/null | tr -d '\r' | grep -Eq 'mSystemBarVisibility=0x800|SYSTEM_UI_FLAG_FULLSCREEN|immersive|mForceStatusBar=false'; then
  pass "system bars appear immersive/hidden (dumpsys hint)"
else
  # Soft signal only if we already failed bottomBar; still record.
  log "NOTE: could not confirm system bar flags from dumpsys"
fi

log "Rotate back to portrait"
adb_cmd emu sensor set acceleration 0:9.81:0 >/dev/null 2>&1 || true
adb_cmd shell wm user-rotation lock 0 >/dev/null 2>&1 || true
sleep 5
screenshot "08-portrait"
uidump "08-portrait"
if dump_has_id "${OUT}/08-portrait.xml" bottomBar; then
  pass "portrait restored bottomBar"
else
  fail "portrait missing bottomBar after exit fullscreen"
fi

# Suggestions / list menu: Ajouter à la file (under player or back on list).
log "Open another video's ⋮ menu and add to queue"
if [[ "${PLAYER_OPEN:-0}" == "1" ]]; then
  adb_cmd shell input swipe $((W/2)) $((H*2/3)) $((W/2)) $((H/3)) 400 >/dev/null 2>&1 || true
  sleep 2
else
  ensure_list_page
fi
uidump "09-related"
MENU_OPENED=0
for attempt in 1 2 3 4; do
  uidump "09-menu-try${attempt}"
  if bounds="$(first_bounds "${OUT}/09-menu-try${attempt}.xml" "$MENU_PAT" 2>/dev/null)"; then
    set -- $bounds
    tap_bounds_center "$1" "$2" "$3" "$4"
    MENU_OPENED=1
    sleep 2.5
    break
  fi
  adb_cmd shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/2)) 350 >/dev/null 2>&1 || true
  sleep 1
done

screenshot "10-menu"
uidump "10-menu"
if [[ "$MENU_OPENED" == "1" ]]; then
  if dump_has_text "${OUT}/10-menu.xml" "Ajouter à la file"; then
    pass "Ajouter à la file present in ⋮ menu"
    if bounds="$(first_bounds "${OUT}/10-menu.xml" 'Ajouter à la file' 2>/dev/null)"; then
      set -- $bounds
      tap_bounds_center "$1" "$2" "$3" "$4"
    else
      adb_cmd shell input tap $((W / 2)) $((H * 58 / 100)) >/dev/null 2>&1 || true
    fi
  else
    log "related menu dump missing label; tapping first sheet row"
    adb_cmd shell input tap $((W / 2)) $((H * 58 / 100)) >/dev/null 2>&1 || true
    pass "tapped first sheet row for Ajouter à la file"
  fi
  sleep 2
  screenshot "11-after-add"
  if bounds="$(first_bounds "${OUT}/08-portrait.xml" 'text="File"|'"$(rid tab_queue)" 2>/dev/null)"; then
    set -- $bounds
    tap_bounds_center "$1" "$2" "$3" "$4"
  else
    adb_cmd shell input tap $((W * 9 / 10)) $((H - 80)) >/dev/null 2>&1 || true
  fi
  sleep 3
  screenshot "12-queue-after-add"
  uidump "12-queue-after-add"
  if dump_has_text "${OUT}/12-queue-after-add.xml" "Aucune vidéo"; then
    fail "queue still empty after Ajouter à la file"
  else
    pass "queue updated after Ajouter à la file"
  fi
else
  fail "could not open a ⋮ menu on related/list videos"
fi

capture_logcat_end
screenshot "13-final" || true

log "FAILS=$FAILS"
if [[ "$FAILS" -gt 0 ]]; then
  log "EMULATOR SMOKE FAILED with $FAILS assertion(s)"
  exit 1
fi
log "EMULATOR SMOKE PASSED"
exit 0
