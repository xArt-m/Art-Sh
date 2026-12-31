# xArt Sh 1.11 — Start-up stabilisation report

Branch: `arena/f4ef1de4-art-sh` · latest commit: `f15553b` · release: `v1.11-build-142`
Device evidence: `docs/ci-evidence/run-132`, `run-134`, `run-137`, `run-140`, `run-142`
(Android emulator API 34, x86_64, google_apis — **not a physical phone**; see §7).

---

## 1. Definitive cause of the build 121 crash (device evidence, not a guess)

`docs/ci-evidence/run-132/07-logcat-relevant.txt`:

```
FATAL EXCEPTION: main
Process: com.xart.sh.manager, PID: 2476
java.lang.AssertionError: Invalid database handle: 2
  at me.vkryl.leveldb.NativeBridge.store(NativeBridge.java:111)
  at me.vkryl.leveldb.NativeBridge.put(NativeBridge.java:729)
  at me.vkryl.leveldb.NativeBridge.dbPutLong(NativeBridge.java:752)
  at me.vkryl.leveldb.LevelDB.putLong(LevelDB.java:1144)
  at org.thunderdog.challegram.unsorted.Settings.trackInstalledApkVersion(Settings.java:7452)
  at org.thunderdog.challegram.unsorted.Settings.<init>(Settings.java:930)
  at org.thunderdog.challegram.unsorted.Settings.instance(Settings.java:201)
  at org.thunderdog.challegram.unsorted.AppState.initApplicationImpl(AppState.kt:54)
  at org.thunderdog.challegram.BaseApplication.onCreate(BaseApplication.kt:98)
```

**Cause.** xArt Sh ships a pure-Java stand-in for `leveldbjni.so`
(`vkryl/leveldb/.../NativeBridge.java`). `LevelDB.Editor` passes the **batch handle**
with `isBatch = true` (`LevelDB.java:1144`: `dbPutLong(batchPtr, true, key, value)`), but
`NativeBridge.put()` resolved `store(ptr)` **before** checking `isBatch`. `batchPtr`
lives in the `batches` map, not in `stores`, so the very first batched write
(`Settings` → `trackInstalledApkVersion`) threw `AssertionError("Invalid database handle: 2")`
inside `Application.onCreate`.

The three earlier fixes (JNI absence, boot order so `ShadBootstrap` installs before
`AppContext.init`, non-fatal hardening) were real defects and were required, but none of
them was this one — the app still died in `Application.onCreate` afterwards.

## 2. Defects found and fixed in this pass

| # | Section | Defect | Status | Fix | Evidence |
|---|---|---|---|---|---|
| 1 | `vkryl/leveldb/NativeBridge.put()` | batched writes resolved the DB handle before checking `isBatch` ⇒ `AssertionError: Invalid database handle` on the first `Settings` write | **FIXED** | check `isBatch` first; only look up `batch(ptr)` for batches | crash stack above → gone in run-134 |
| 2 | `NativeBridge.dbBatchClear()` | cleared the live store *immediately* (before `dbBatchPerform`, even if the edit was never performed) | **FIXED** | deferred `clear` flag applied in `dbBatchPerform()` (matches `LevelDB::WriteBatch::Clear`) | code review + run-134/137 (Settings upgrades now persist) |
| 3 | `NativeBridge.dbBatchClear/Remove` | invalid batch handle was silently ignored | **FIXED** | raise `AssertionError` like every other handle check | code |
| 4 | `NativeBridge.dbBatchPerform()` | did not reset the `clear` flag / full batch state | **FIXED** | reset `clear` + maps | code |
| 5 | `Settings.instance()` | `hasInstance=true` was set before the constructor, so a constructor failure became a bare `AssertionError()` with no cause and a permanently wedged singleton | **FIXED** | keep the real throwable (`startupFailure`), reset `hasInstance`, allow retry | code |
| 6 | CI evidence pipeline | `${{ steps.pick.outputs.apk }}` arrived empty and `android-emulator-runner` never produced an AVD, so no logcat could ever be captured | **FIXED** | `emulator-runner` boots the AVD; `tools/ci/device_test.sh` installs/launches/captures; evidence commit retries against concurrent push runs | `run-131` (AVD error) → `run-132+` |

## 3. Start-up path after the fix (traced on device)

`docs/ci-evidence/run-134/09-app-logs.txt` — `files/logs/xart-startup-trace.txt`:

```
BaseApplication.onCreate start
initApplicationImpl: CrashManager
initApplicationImpl: Settings
initApplicationImpl: Settings done
initApplicationImpl: DeviceTokenRetriever
initApplicationImpl: TdlibManager
initApplicationImpl: TdlibManager done
BaseApplication: AppContext.init done
```

`files/logs/xart-startup-crash.txt` **does not exist** on device (no crash was recorded),
and logcat has **no** `FATAL EXCEPTION` / `AndroidRuntime` / `xart-startup` lines.

## 4. On-device acceptance test (CI emulator, `docs/ci-evidence/run-137`, `run-140`, `run-142`)

| Phase | What was done | Result | Evidence |
|---|---|---|---|
| fresh install | `adb uninstall` + `adb install -r -t` | **PASS** (`Success`) | `run-137/phases/01-cold-start.txt` |
| cold start | `am start -W` → `LaunchState: COLD`, `Status: ok`, ~6.4 s | **PASS** | `01-cold-start.txt`, `01-cold-result.txt` |
| home screen | process alive (pid), `topResumedActivity = MainActivity`, screenshot + UI hierarchy captured | **PASS** | `01-home.png`, `01-home.xml` (text: “Telegram X”, “Start Messaging”) |
| force-stop + relaunch | `am force-stop` → pid empty → `am start` → new pid, MainActivity resumed, no fatal | **PASS** | `02-relaunch*.txt` |
| background → foreground | HOME, then `am start` brings the task to front (same pid) | **PASS** | `03-bg-fg*.txt` |
| rotation | landscape then portrait, same pid, no fatal | **PASS** | `04-rotation.txt`, `04-landscape.png` |
| home → login | tap “Start Messaging” → real `Your Phone` screen (“Country”, “Phone number”, “Log in with a passkey”) | **PASS** | `06-tap.txt`, `06-tap-result.txt`, `06-after-tap.png` |
| app-private logs | `run-as … ls files/logs; cat xart-startup-*.txt` | **PASS** | `05-app-logs.txt` |

The `v1.11-build-142` release APKs are the ones exercised by run-142 (same commit `f15553b`).

## 5. Release / APK specs

- Release: **`v1.11-build-142`** — “xArt Sh 1.11.142 (Telegram X UI, step 2)”, target `f15553b`
- Assets (debug-signed, `latestDebug` flavor, minSdk 33, multiDex):
  `xArt-Sh-0.29.3.1840-arm64-v8a-debug.apk` (70 279 415 B),
  `xArt-Sh-0.29.3.1840-armeabi-v7a-debug.apk` (69 868 395 B),
  `xArt-Sh-0.29.3.1840-x64-debug.apk` (70 607 091 B),
  `xArt-Sh-0.29.3.1840-x86-debug.apk` (70 622 367 B)
- applicationId `com.xart.sh.manager`, versionName `0.29.3`, versionCode `1840`.
  The emulator used was x86_64, so the APK installed/verified was `-x64-`
  (a 32-bit `-x86-` APK is rejected by that image: `INSTALL_FAILED_NO_MATCHING_ABIS`).

## 6. Modified files

- `vkryl/leveldb/src/main/java/me/vkryl/leveldb/NativeBridge.java` (batch handle, deferred clear, strict handles)
- `app/src/main/java/org/thunderdog/challegram/unsorted/Settings.java` (`instance()` keeps the real failure)
- `app/src/main/java/org/thunderdog/challegram/BaseApplication.kt`, `unsorted/AppState.kt`,
  `unsorted/StartupCrashLogger.kt`, `telegram/Tdlib.java`, `tdlib/.../Client.java`,
  `shad/ShadAdapter.kt`, `shad/ShadBootstrap.kt` (earlier commits: boot order + non-fatal handlers)
- `app/src/main/java/org/thunderdog/challegram/shad/ShadSlot.kt` (`publishAuthOnce`, real auth states)
- `.github/workflows/android.yml`, `tools/ci/emulator_smoke.sh`, `tools/ci/device_test.sh` (evidence pipeline)
- `docs/TGX_NATIVE_MIGRATION_PLAN.md` (§12 root cause), `docs/STABILIZATION_REPORT.md` (this file)
- `docs/ci-evidence/**` (device evidence, committed to this branch because no other branch may be pushed)

## 7. Honest limitations / remaining work

- **No physical device was available.** All device evidence is from a CI Android emulator
  (API 34, x86_64, no SIM/modem). ARM64/ARMv7 APKs were built but not installed here.
- **Real Shad login (phone → SMS code → session) was not completed**: it needs a real
  phone number and the SMS code. The UI reaches `AuthorizationStateWaitPhoneNumber`
  (the `Your Phone` screen) through `ShadSlot.ensureBound()` → `AccountManager.requestCode`.
  Whether `requestCode` actually reaches the Shad server is **NOT TESTED** on device.
- **Not yet audited/verified in this pass** (no PASS claimed): full Shad RPC-by-RPC table,
  the 24-feature matrix, three simultaneous accounts, send/receive/session-restore,
  theme change, offline/online, DB/session corruption recovery.
- Pure-Java media fallbacks stay limited by design: no animated GIF/sticker playback,
  no Lottie, no Opus audio, no video frames, no calls; media is delivered as documents.
- The home screen's intro illustration area renders black (image decoding via the
  pure-Java path); the text and controls are correct.
