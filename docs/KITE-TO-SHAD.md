# Kite → Shad migration notes (Stage 1 analysis + execution decision)

Base reference: https://github.com/brandonp2412/Kite ("Native Kotlin/Compose
Kite Matrix client based on SchildiChat Revenge", AGPL-3.0). No Kite code is
vendored in this repository; its published design tokens (color values,
radii) and screen patterns are adopted as the visual reference only.

## Stage 1 — Kite source inspection (findings)

Kite is a Kotlin Multiplatform / Compose Multiplatform fork of SchildiChat
Revenge (Element lineage), not a single-module Android app:

| Module | Content |
|---|---|
| `composeApp` | 428 Kotlin files. Real UI in `jvmMain` (347 files, shared with desktop); `androidMain` has 38 platform actualizers; `commonMain` only push glue. |
| `matrix` | 542 Kotlin files — Element's `io.element.android.libraries.matrix` API + impl (Session, RoomListService, Timeline, media, notifications, verification…). |
| `matrixRustBindings` + `shim` | UniFFI bindings to matrix-rust-sdk; `shim` is the Element bridge. |
| `matrix-rust-sdk` | Git submodule (brandonp2412 fork of the Rust SDK). Requires Rust toolchain + NDK cross-build. |
| `androidApp`, `config`, `preferences`, `res`, `rustls-tls` | Shell, config, prefs, resources, TLS. |

Key screens (jvmMain `chat/schildi/revenge/compose/destination/`):
`ConversationScreen` (room list), `conversation/ConversationScreen` (room),
top navigation, composer, `MessageSelectionBar`, `FloatingDateHeader`,
`SessionSelectorScreen` (account picker), settings, diagnostics, about.

Data flow (where Matrix lives):
- Login/session: Rust SDK `Client`/`Session` behind Element's `SessionStore`.
- Receive/sync: Rust SDK sync loop → `RoomListService` flows → room list UI.
- Send: timeline presenter → `Session.timelineItemFactory` / room send queue → Rust SDK.
- Storage: Rust SDK's own stores (SQLite + crypto store); E2EE verification,
  media cache, push (FCM distributor) all live in `matrix`/`shim`.

## Decision (why a literal layer-swap is not done as-is)

The UI is inseparable from Element's Matrix API surface (the 542-file
`matrix` module: sessions, timeline model, media, verification, sync
orchestration). Replacing it means re-implementing Element's core against
that API (or deleting most of Kite's features/UI), plus a Rust/NDK
cross-build. That path cannot deliver verified real send/receive safely.

Instead, this project adopts **Kite's design system 1:1** (exact tokens from
`chat/schildi/theme/ScDark.kt` / `ScColors.kt`) and its screen patterns
(top navigation bar, composer block, message selection bar, floating date
chip, flat room list) on top of the proven **Shad Messaging Engine** already
in this repo. The Rust/Matrix transport is not used at all.

## Mapping: Kite concept → Shad engine (this repo)

| Kite / Element concept | Shad engine equivalent |
|---|---|
| SessionStore + Rust session | `AccountManager` + `SecureStore` (per-account auth/private-key refs, EncryptedSharedPreferences), unlimited accounts, no artificial cap |
| Login (OIDC/password) | Phone login: `sendCode` → optional 2FA `SendPassKey`/`hint_pass_key` → SMS/internal code → `signIn` (RSA-OAEP) → `registerDevice` |
| RoomListService (sync flows) | `MessagingRepository.observeChats` (Room Flow): **all accounts in one unified inbox**, ordered by last message, account badge + account filter chips, unread counts, live updates on any DB change |
| Timeline / pagination | `syncHistory` (`getMessages`, limit-bounded) + Room cache + incremental page streaming in `getChats` |
| Send queue | `sendText`/`sendFile` always via the **owning account's** client; optimistic local row only becomes SENT after server ack; failures marked FAILED (never shown as sent) |
| Sync orchestration | Foreground: sync on app start, on resume, then poll every 45s while foregrounded (parallel per account, streaming pages). Background: WorkManager periodic 15m. Documented limitation: no verified multi-account WebSocket push feed for Shad — polling + on-resume sync is the reliable documented fallback; missed messages are recovered on next sync (insert-ignore dedupe by server id) |
| Composer | Floating composer block (Kite `composerBlockBg` = containerHigh) |
| Message selection | Long-press multi-select: batch archive 1/2, mute, mark-read, delete (same pattern as Kite's `MessageSelectionBar`) |
| Design tokens | bg `#121116`, container `#201E24`, containerHigh `#2A2730`, incoming bubble `#29262E`, outgoing bubble `#3A3152`, accent violet `#8A76F9`, divider white 12%, bubble radius 18dp |

## Acceptance checklist (Stage 11)

Verified by build + on-device login earlier (user device):
1–2. Two real accounts in one list — engine supports it; final confirmation
on user device with this build. 3. Owner badge + filter on every row.
4–8. Send/receive goes through the owning account's real session; no mixing
(chat id = `accountId:shadGuid` everywhere). 9–10. Sessions persist
(EncryptedSharedPreferences + Room). 11–12. Offline: sends fail visibly
(FAILED), sync resumes and backfills on reconnect/resume. 13–14. Parallel,
bounded sync (5 concurrent history fetches), streaming pagination, Room
cache, sticky DC endpoint (max 4 failover), adaptive timeouts.

Real-account end-to-end (steps 4–8) can only be executed on the user's
device in Iran (Shad geo-blocks CI/sandbox IPs — confirmed by probe runs).
The app includes **Settings → «اتصال و وضعیت سرورها»** connectivity test
that reports per-account ping (ms) from the device itself.

## Known limitations (explicit)

- No verified live WebSocket event feed for multiple Shad accounts;
  realtime = 45s foreground polling + resume sync + 15-min background worker.
- Kite's Rust/Matrix code is not compiled into this app (by design above);
  Kite features beyond chat (spaces, calls, E2EE verification UI) do not exist here.
- Reactions/file/voice exist in this app beyond the minimal v1 scope and are
  kept (they are real server calls), but text messaging is the guaranteed core path.
