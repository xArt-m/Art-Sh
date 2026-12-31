#!/usr/bin/env bash
# xArt Sh — emulator start-up smoke test.
#
# Boots an Android emulator, installs the debug APK built in this run, launches
# the launcher Activity and records EVERYTHING that happens:
#   * progress.txt            — a timestamped marker before/after each step, so a
#                               mid-way failure is still visible;
#   * 00-apk.txt              — which .apk was picked and how;
#   * 03-install.txt          — adb install output;
#   * 04-am-start.txt         — `am start -W` output (incl. the launched component);
#   * 05-process.txt          — pidof before/after launch (empty = process died);
#   * 06-logcat-full.txt      — complete logcat from before launch to 30s after;
#   * 07-logcat-relevant.txt  — filtered for crashes/exits/our own tags;
#   * 08-exit-info.txt        — ActivityManager's own record of why a process exited;
#   * 09-app-logs.txt         — the app's own files/logs (StartupCrashLogger files).
#
# Never fails the shell: every step is guarded, so the evidence is always written.
set -u

EVID="${EVID:-/tmp/evidence}"
APK_DIR="${APK_DIR:-/tmp/apk}"
PKG="${PACKAGE_ID:-com.xart.sh.manager}"
ACTIVITY="org.thunderdog.challegram.MainActivity"
API="${EMU_API:-34}"
IMAGE="system-images;android-${API};google_apis;x86_64"

mkdir -p "$EVID"

progress() {
  printf '%s %s\n' "$(date -u +%H:%M:%S)" "$*" >> "$EVID/progress.txt"
  printf '[smoke] %s\n' "$*"
}

finish() {
  progress "done (exit marker)"
}
trap finish EXIT

: > "$EVID/progress.txt"
progress "script start; pwd=$(pwd); apk dir=${APK_DIR}"

# ---------------------------------------------------------------- pick the APK
{
  echo "--- ls ${APK_DIR} ---"
  ls -la "$APK_DIR" 2>&1 | head -40
  echo "--- find *.apk ---"
  find "$APK_DIR" -name '*.apk' -printf '%p %s bytes\n' 2>&1 | head -20
} > "$EVID/00-apk.txt"

# The API-34 google_apis x86_64 image reports abilist "x86_64,arm64-v8a", so a
# 32-bit "-x86-" APK fails with INSTALL_FAILED_NO_MATCHING_ABIS. Prefer -x64-.
APK="$(find "$APK_DIR" -name '*.apk' 2>/dev/null | grep -E -- '-(x64|x86_64)-' | head -1 || true)"
if [ -z "$APK" ]; then
  APK="$(find "$APK_DIR" -name '*.apk' 2>/dev/null | grep -iE 'x86' | head -1 || true)"
fi
if [ -z "$APK" ]; then
  APK="$(find "$APK_DIR" -name '*.apk' 2>/dev/null | head -1 || true)"
fi
echo "picked: [${APK}]" >> "$EVID/00-apk.txt"
progress "apk picked: [${APK}]"

# --------------------------------------------- device already attached?
# (reactivecircus/android-emulator-runner boots the AVD and calls this script)
adb start-server >/dev/null 2>&1 || true
ATTACHED="$(adb devices 2>/dev/null | awk 'NR>1 && $2=="device" {print $1}' | head -1)"
if [ -n "$ATTACHED" ]; then
  progress "using already-booted device ${ATTACHED}"
  # capture-only mode: skip SDK/AVD/emulator boot entirely
  SKIP_BOOT=1
else
  SKIP_BOOT=0
fi

# ------------------------------------------------------------- SDK / emulator
if [ "$SKIP_BOOT" = "0" ]; then
SDK="${ANDROID_HOME:-$ANDROID_SDK_ROOT}"
if [ -z "${SDK:-}" ] || [ ! -d "$SDK" ]; then
  SDK="$HOME/android-sdk"
fi
export ANDROID_HOME="$SDK" ANDROID_SDK_ROOT="$SDK"
export PATH="$SDK/emulator:$SDK/platform-tools:$SDK/cmdline-tools/latest/bin:$PATH"
progress "sdk=${SDK}"

if ! command -v adb >/dev/null 2>&1; then
  progress "adb NOT found in PATH"
fi

# make sure the emulator + image exist (idempotent; sdkmanager from the image)
if ! command -v emulator >/dev/null 2>&1 || [ ! -d "$SDK/system-images/android-${API}" ]; then
  progress "installing emulator + ${IMAGE}"
  yes | sdkmanager --licenses >/dev/null 2>&1 || true
  sdkmanager --install "emulator" "platform-tools" "$IMAGE" > "$EVID/01-sdkmanager.txt" 2>&1 || true
  progress "sdkmanager done"
fi

ls -l /dev/kvm 2>&1 | head -3 >> "$EVID/progress.txt" || true

adb start-server >/dev/null 2>&1 || true
EMU_PID=""
RUNNING="$(adb devices 2>/dev/null | awk 'NR>1 && $2=="device" {print $1}' | head -1)"

if [ -n "$RUNNING" ]; then
  progress "device already attached: ${RUNNING}"
else
  progress "creating AVD"
  printf 'no\n' | timeout 120 avdmanager create avd --force -n smoke -k "$IMAGE" \
      --abi x86_64 --device "pixel_2" > "$EVID/01-avdmanager.txt" 2>&1 || true
  if [ ! -f "$HOME/.android/avd/smoke.ini" ]; then
    progress "avdmanager produced no AVD; writing the AVD files manually"
    mkdir -p "$HOME/.android/avd/smoke.avd"
    printf 'avd.ini.encoding=UTF-8\npath=%s/.android/avd/smoke.avd\npath.rel=avd/smoke.avd\ntarget=android-%s\n' \
      "$HOME" "$API" > "$HOME/.android/avd/smoke.ini"
    printf 'abi.type=x86_64\nhw.cpu.arch=x86_64\nhw.lcd.density=420\nhw.lcd.height=1920\nhw.lcd.width=1080\nhw.ramSize=3072\nimage.sysdir.1=system-images/android-%s/google_apis/x86_64/\ntag.id=google_apis\ntag.display=Google APIs\ndisk.dataPartition.size=6G\n' \
      "$API" > "$HOME/.android/avd/smoke.avd/config.ini"
  fi
  echo "--- avd dir ---" >> "$EVID/01-avdmanager.txt"
  ls -la "$HOME/.android/avd" >> "$EVID/01-avdmanager.txt" 2>&1 || true

  progress "starting emulator"
  nohup emulator -avd smoke -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect \
    -no-snapshot -memory 3072 -no-metrics > "$EVID/01-emulator.log" 2>&1 &
  EMU_PID=$!

  progress "waiting for device"
  timeout 300 adb wait-for-device || progress "adb wait-for-device timed out"
fi

BOOTED=0
for i in $(seq 1 120); do
  B="$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')"
  if [ "$B" = "1" ]; then BOOTED=1; progress "boot completed after ${i} polls"; break; fi
  sleep 3
done
[ "$BOOTED" = "1" ] || progress "BOOT NOT COMPLETED (continuing anyway)"

adb shell getprop ro.build.version.sdk >> "$EVID/00-apk.txt" 2>&1 || true
adb shell getprop ro.product.cpu.abilist >> "$EVID/00-apk.txt" 2>&1 || true

fi

# --------------------------------------------------------------------- install
progress "installing apk"
if [ -n "$APK" ]; then
  adb install -r -t "$APK" > "$EVID/03-install.txt" 2>&1
  echo "install exit=$?" >> "$EVID/03-install.txt"
else
  echo "NO APK TO INSTALL" > "$EVID/03-install.txt"
fi
cat "$EVID/03-install.txt"
progress "install step finished"

# ----------------------------------------------------------- launch + capture
adb logcat -c >/dev/null 2>&1 || true
progress "launching ${PKG}/${ACTIVITY}"
adb shell am start -W -n "${PKG}/${ACTIVITY}" > "$EVID/04-am-start.txt" 2>&1
echo "am start exit=$?" >> "$EVID/04-am-start.txt"
cat "$EVID/04-am-start.txt"

sleep 30

{
  echo "--- pid right after launch+30s ---"
  adb shell pidof "$PKG" 2>&1
  echo "(nothing above = the process is GONE: the app died)"
  echo "--- resumed activity ---"
  adb shell dumpsys activity activities 2>&1 | grep -E "mResumedActivity|topResumedActivity|ResumedActivity" | head -5
} > "$EVID/05-process.txt"
cat "$EVID/05-process.txt"
progress "process check done"

adb logcat -d -v threadtime > "$EVID/06-logcat-full.txt" 2>&1 || true
grep -nE "FATAL EXCEPTION|AndroidRuntime|Caused by|UnsatisfiedLinkError|NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError|NoSuchFieldError|VerifyError|ExceptionInInitializerError|Tracer|ShadBootstrap|ShadAdapter|xart-startup|System\.exit|Process ${PKG}|died|ANR in" \
  "$EVID/06-logcat-full.txt" > "$EVID/07-logcat-relevant.txt" 2>/dev/null || true
progress "logcat captured"

adb shell dumpsys activity exit-info "$PKG" > "$EVID/08-exit-info.txt" 2>&1 || true
adb shell "run-as ${PKG} sh -c 'ls -la files/logs 2>&1; echo ---crash---; cat files/logs/xart-startup-crash.txt 2>&1; echo ---trace---; cat files/logs/xart-startup-trace.txt 2>&1'" \
  > "$EVID/09-app-logs.txt" 2>&1 || true
progress "app logs captured"

echo "== progress =="; cat "$EVID/progress.txt"
echo "== relevant logcat (first 150) =="; head -150 "$EVID/07-logcat-relevant.txt" 2>/dev/null || true

adb emu kill >/dev/null 2>&1 || true
if [ -n "$EMU_PID" ]; then kill "$EMU_PID" >/dev/null 2>&1 || true; fi
progress "emulator stopped"
