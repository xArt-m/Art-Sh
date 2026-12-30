# Third-party components & license compliance — xArt Sh 1.09

## Main license
xArt Sh 1.09 is distributed under **GNU GPL v3.0 or later** (see `LICENSE`, which contains the complete verbatim GPLv3 text plus the origin/attribution notice). The complete source corresponding to any published APK is available in this repository at the exact tagged commit.

## Origin of UI/visual assets
UI/UX patterns, interactive drawables, Roboto font files and bundled `.attheme` color presets are derived from **Telegram X** (`https://github.com/TGX-Android/Telegram-X`, GNU GPL v3.0 or later). Those contributions remain GPL-3.0-or-later. No Telegram operational code, TDLib, MTProto, or Telegram network endpoint is included.

## Third-party runtime libraries (all permissive / Apache-2.0 compatible with GPLv3)
| Library | Version | License | Role |
|---|---|---|---|
| AndroidX Core, Activity, Compose, Navigation, Lifecycle, Work, Security-Crypto, DataStore, Room, Splashscreen | see `app/build.gradle.kts` | Apache-2.0 | UI, persistence, background sync, secure storage |
| Kotlin Standard Library / Coroutines / Serialization JSON | 2.0.20 / 1.8.1 / 1.7.3 | Apache-2.0 | Concurrency, protocol JSON |
| OkHttp / Okio | 4.12.0 | Apache-2.0 | HTTPS transport to Shad |
| JUnit | 4.13.2 | EPL-1.0 | Unit tests only |

No proprietary SDKs, Firebase/Telegram push services, or native binary libraries are shipped.

## Shad protocol
The IranLMS v6 protocol implementation is unofficial and documented in `API_DOCUMENTATION.md`. It is original code in this repository and is not affiliated with Telegram.
