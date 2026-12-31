#!/usr/bin/env bash
# xArt Sh — on-device acceptance test (runs against an already-booted emulator).
# Every phase writes its own evidence file and is guarded, so one failing phase
# never hides the others.
set -u

EVID="${EVID:-/tmp/evidence}"
PKG="${PACKAGE_ID:-com.xart.sh.manager}"
ACT="org.thunderdog.challegram.MainActivity"
APK="${APK:-}"
mkdir -p "$EVID/phases"

say() { printf '%s %s\n' "$(date -u +%H:%M:%S)" "$*" >> "$EVID/progress.txt"; printf '[test] %s\n' "$*"; }

alive() {  # alive <label>
  local pid
  pid="$(adb shell pidof "$PKG" 2>/dev/null | tr -d '\r')"
  printf '%s pid=[%s]\n' "$1" "$pid"
}

fatal_since() {  # fatal_since <label>
  adb logcat -d -v threadtime 2>/dev/null \
    | grep -E "FATAL EXCEPTION|E AndroidRuntime.*(Process: ${PKG}|java\.)|E xart-startup" \
    | tail -20
}

shot() {  # shot <name>
  adb exec-out screencap -p > "$EVID/phases/$1.png" 2>/dev/null || true
  printf '%s.png %s bytes\n' "$1" "$(stat -c%s "$EVID/phases/$1.png" 2>/dev/null || echo 0)"
}

hier() {  # hier <name>
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
  adb shell cat /sdcard/ui.xml > "$EVID/phases/$1.xml" 2>/dev/null || true
  wc -c < "$EVID/phases/$1.xml" 2>/dev/null || echo 0
}

top_activity() {
  adb shell dumpsys activity activities 2>/dev/null \
    | grep -E "topResumedActivity|ResumedActivity" | head -2
}

# ---------------------------------------------------------------- phase 1: cold
say "phase 1: fresh install + cold start"
adb uninstall "$PKG" >/dev/null 2>&1 || true
{
  echo "--- install ---"
  adb install -r -t "$APK" 2>&1
  echo "install exit=$?"
  adb logcat -c
  echo "--- am start -W ---"
  adb shell am start -W -n "${PKG}/${ACT}" 2>&1
  echo "am start exit=$?"
} > "$EVID/phases/01-cold-start.txt"
sleep 20
{
  echo "--- alive ---"; alive phase1
  echo "--- top activity ---"; top_activity
  echo "--- fatals ---"; fatal_since phase1
  echo "--- screenshot ---"; shot 01-home
  echo "--- ui hierarchy ---"; hier 01-home
} > "$EVID/phases/01-cold-result.txt"
say "phase 1 done"

# ---------------------------------------------------- phase 2: force stop + relaunch
say "phase 2: force-stop + relaunch"
adb logcat -c
{
  echo "--- am force-stop ---"
  adb shell am force-stop "$PKG" 2>&1
  sleep 2
  echo "--- pid after force-stop ---"; alive phase2-after-stop
  echo "--- relaunch ---"
  adb shell am start -W -n "${PKG}/${ACT}" 2>&1
} > "$EVID/phases/02-relaunch.txt"
sleep 15
{
  echo "--- alive ---"; alive phase2
  echo "--- top activity ---"; top_activity
  echo "--- fatals ---"; fatal_since phase2
  echo "--- screenshot ---"; shot 02-relaunch
} > "$EVID/phases/02-relaunch-result.txt"
say "phase 2 done"

# ------------------------------------------------- phase 3: background / foreground
say "phase 3: background -> foreground"
adb logcat -c
adb shell input keyevent KEYCODE_HOME >/dev/null 2>&1 || true
sleep 5
{
  echo "--- pid in background ---"; alive phase3-bg
  echo "--- am start (bring to front) ---"
  adb shell am start -n "${PKG}/${ACT}" 2>&1
} > "$EVID/phases/03-bg-fg.txt"
sleep 8
{
  echo "--- alive ---"; alive phase3
  echo "--- top activity ---"; top_activity
  echo "--- fatals ---"; fatal_since phase3
  echo "--- screenshot ---"; shot 03-foreground
} > "$EVID/phases/03-bg-fg-result.txt"
say "phase 3 done"

# --------------------------------------------------------------- phase 4: rotation
say "phase 4: rotation"
adb logcat -c
adb shell settings put system accelerometer_rotation 0 >/dev/null 2>&1 || true
adb shell settings put system user_rotation 1 >/dev/null 2>&1 || true
sleep 6
{
  echo "--- pid after landscape ---"; alive phase4-land
  echo "--- top activity ---"; top_activity
  echo "--- fatals ---"; fatal_since phase4-land
  echo "--- screenshot ---"; shot 04-landscape
} > "$EVID/phases/04-rotation.txt"
adb shell settings put system user_rotation 0 >/dev/null 2>&1 || true
sleep 6
{
  echo "--- pid after portrait ---"; alive phase4-port
  echo "--- fatals ---"; fatal_since phase4-port
} >> "$EVID/phases/04-rotation.txt"
say "phase 4 done"

# ------------------------------------------------------- phase 5: app's own logs
say "phase 5: app-private logs"
adb shell "run-as ${PKG} sh -c 'ls -la files/logs; echo ---crash---; cat files/logs/xart-startup-crash.txt; echo ---trace---; cat files/logs/xart-startup-trace.txt; echo ---xart-sh.log tail---; tail -80 files/logs/xart-sh.log'" \
  > "$EVID/phases/05-app-logs.txt" 2>&1 || true

# ------------------------------------------ phase 6: full logcat around the launch
adb logcat -d -v threadtime > "$EVID/06-logcat-full.txt" 2>&1 || true
grep -nE "FATAL EXCEPTION|AndroidRuntime|E xart-startup|I ShadBootstrap|tgx *:|Process ${PKG}" \
  "$EVID/06-logcat-full.txt" | tail -200 > "$EVID/07-logcat-relevant.txt" 2>/dev/null || true
say "all phases done"
