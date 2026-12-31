# Shad Adapter — Telegram X UI ⇄ real Shad engine

xArt Sh 1.11 replaces every native Telegram dependency with a small, explicit
adapter. This document is the audit of that adapter: what Telegram X asks for,
what the adapter answers, and **how honestly** each answer is produced.

Status legend:

* **REAL** — the answer is produced by a real Shad RPC or derived from a value
  the Shad server really returned.
* **LOCAL** — a purely local protocol utility (no server equivalent exists in
  *any* messenger TDLib API); it does not claim to be server data.
* **EMPTY** — Shad has no equivalent; the adapter answers a well-formed empty
  result so Telegram X degrades to "nothing here" instead of crashing.
* **501** — Shad has no equivalent and an empty result would be a lie (e.g. a
  write operation). A readable `TdApi.Error` is returned; no fake success.
* **404** — the same as 501, but Telegram X's own code treats 404 as
  "not found / end of list" and handles it gracefully.

## 1. Where the adapter lives

| File | Role |
|---|---|
| `tdlib/.../Client.java` | Local `Client` replacement. Single `"TDLib thread"` worker, `send()` queue, `execute()` local-sync path, `deliverUpdate()`. **No network code.** |
| `app/.../shad/ShadBootstrap.kt` | Called once from `BaseApplication.onCreate()` after `AppContext.init()`. Builds `ShadEngineContainer`, installs `ShadAdapter`, schedules `ShadSyncWorker`. |
| `app/.../shad/ShadAdapter.kt` | `Client.Dispatcher` implementation. Owns the slot table, the TGX-account ↔ Shad-account binding, and `dispatchSync` (local-only `Client.execute` answers). |
| `app/.../shad/ShadSlot.kt` | One instance per `Client` (= per Telegram X account). Auth state machine, chat/message translation, real Shad calls on `Dispatchers.IO`. |
| `app/.../shad/ShadIds.kt` | Per-slot numeric id table: Shad GUIDs ↔ Telegram X `long` ids that obey `tgx.td.ChatId` / `tgx.td.MessageId` ranges. |
| `shad-engine/` | The real engine: `AccountManager`, `IranLmsShadClient`, `MessagingRepository`, Room DB, encrypted `SecureStore`. Unchanged from v1.10. |

## 2. Threading and lifetimes

* Every request arrives on the `"TDLib thread"` worker. A handler may answer
  synchronously (return a `TdApi.Object`) or later from any thread through the
  `Client.Completion` it is given.
* All network work runs on `ShadSlot`'s own `Dispatchers.IO` scope; the TDLib
  thread is never blocked on a network round-trip.
* `Client.execute(query)` (used by `tgx.td.TdUtils`, `Emoji`, etc.) calls
  `ShadAdapter.dispatchSync` directly on the caller thread. That path is
  **strictly local** — no disk, no network, no locks on the slot.
* One `Client` = one Telegram X account index = one slot. A slot keeps its
  `ShadIds` table and its auth state until the client is closed.

## 3. Account binding (TGX account ⇄ Shad account)

Telegram X identifies accounts by an integer index (0, 1, 2…) and recreates the
`Client` object whenever it closes one. The only stable handshake per client is
`SetTdlibParameters`, whose `databaseDirectory` is `…/tdlib` for account 0 and
`…/tdlib<N>` for account N (`TdlibManager.getTdlibDirectory`).

The adapter therefore:

1. Parses the index out of `databaseDirectory`
   (`ShadAdapter.tgxAccountIdFromDirectory`).
2. Binds that index to the N-th Shad account in creation order
   (`AccountDao.all()` is `ORDER BY createdAt ASC`), caching the id in
   `accountIdToShadId`.
3. Keeps the binding for the process lifetime, so a `Client` recreated after
   `Close` / `LogOut` lands on the **same** Shad account.
4. A freshly signed-in account is bound explicitly
   (`ShadAdapter.bindAccount`) and the slot index recorded
   (`markSlotForAccount`).
5. `LogOut` removes the Shad account (`AccountManager.removeAccount`), clears
   the binding, and emits `AuthorizationStateClosed`.

No Shad account is ever created or merged implicitly: if no Shad account exists
for an index, the slot publishes `AuthorizationStateWaitPhoneNumber`.

## 4. Authorization state machine

| Trigger | Shad RPC | Emitted state |
|---|---|---|
| stored Shad account exists | `getUserInfo` (best-effort) | `Ready` (+ `ConnectionStateConnecting` → `ConnectionStateReady`) |
| no stored account | — | `WaitPhoneNumber` (never `UNKNOWN`) |
| `SetAuthenticationPhoneNumber` | `AccountManager.requestCode` → `sendCode` | `WaitCode` with the real phone |
| 2FA demanded by Shad (`TWO_STEP_REQUIRED` hint) | `sendCode(pass_key)` on retry | `WaitPassword` with Shad's own hint |
| `CheckAuthenticationPassword` | `requestCode(phone, passKey)` | `WaitCode` |
| `CheckAuthenticationCode` | `AccountManager.verifyCode` → `signIn` + `registerDevice` | `Ready` |
| `LogOut` | `AccountManager.removeAccount` | `LoggingOut` → `Closed` |
| `Close` / `Destroy` | — | `Closed` |

`Status.UNKNOWN` is never emitted for a logged-out session — Telegram X would
treat that as "still initializing" forever and the login screen would never
show.

## 5. RPC audit

### 5.1 Requests with a real Shad answer (REAL)

| TdApi request | Shad source | Notes |
|---|---|---|
| `GetMe` | `getUserInfo` + `AccountManager.accounts()` | Returns a real `TdApi.User`; id is the slot's stable user id. |
| `GetUser` | Shad chat list / account | 404 when the user is unknown. |
| `LoadChats` | `getChats()` | Publishes `UpdateNewChat` + `UpdateChatPosition`; `404` means the chat list is empty (Telegram X's own "end reached" signal). |
| `GetChats` | `getChats()` | Chat ids filtered by `ChatListMain` / `ChatListArchive`. |
| `GetChat` | `getChats()` | 404 when the GUID is unknown. |
| `SearchChats` | Shad chat list (title / username / phone) | Local substring search over the **real** list. |
| `GetChatHistory` | `getMessages(guid, limit)` | See §6 for the exact paging contract. |
| `GetMessage` | loaded page or a fresh `getMessages` | Preview ids resolve to the chat's real newest message. |
| `SearchChatMessages` | loaded page / `getMessages` | Substring search over real text. Non-empty filters answer an empty `FoundChatMessages` (Shad has no filtered search; Telegram X's resource manager probes with `SearchMessagesFilterDocument`). |
| `GetChatMessageCount` | size of the real loaded window | **Last-N window, not a total** — see §8. |
| `SendMessage` | `sendMessage` / `uploadFile` + `sendFile` | Pending message returned immediately; `UpdateMessageSendSucceeded` only after the real server id, `UpdateMessageSendFailed` with Shad's error text otherwise. |
| `EditMessageText` | `editMessage` | `UpdateMessageContent` + `UpdateMessageEdited` only after the server confirmed. |
| `DeleteMessages` | `deleteMessages` | `UpdateDeleteMessages` only after the server confirmed. |
| `ViewMessages` | `seenChats` | `UpdateChatReadInbox` only after the server confirmed. |
| `DownloadFile` | `downloadFile` | Real bytes written to the app cache; `UpdateFile` reports the completed local file. |
| `GetFile` | — | Returns the last known real `TdApi.File`. |
| `CreatePrivateChat` | Shad chat list | 404 when the user has no conversation yet. |
| `ToggleChatIsMarkedAsUnread` | — (view state only) | Returns the chat with the requested flag; no server write is implied. |
| `OpenChat`, `CloseChat` | — | `Ok` (no server equivalent needed). |
| `GetPasswordState` | — | No two-step password is stored in the Telegram sense → `hasPassword=false`. |
| `GetProxies`, `GetApplicationConfig` | — | Empty results; the Shad transport does its own discovery. |

### 5.2 Local protocol utilities (LOCAL, via `dispatchSync`)

`GetFileMimeType`, `GetFileExtension`, `GetMarkdownText`, `GetTextEntities`,
`GetCountryFlagEmoji`, `GetJsonString`, `GetJsonValue`, `GetOption`,
`GetLogTags`, `GetLogVerbosityLevel`, `SetLogVerbosityLevel`, `SetLogStream`,
`SetLogTagVerbosityLevel`, `AddLogMessage`, `GetLanguagePackString`,
`GetPushReceiverId`.

These are pure functions over local data (extension tables, a flag-emoji
formula, a JSON serializer). They exist in TDLib for convenience only.

### 5.3 Explicitly unsupported (501 / 404 — never a fake success)

Chat folders (`GetChatFolder` → 404), pinning (`ToggleChatIsPinned` → 501),
public usernames (`SearchPublicChat` → 404), download cancellation
(`CancelDownloadFile` → 501), and **every** telegram-only feature that falls
through to the catch-all: secret chats, VoIP calls, bots, inline bots,
payments, stories, gifts, polls, reactions, topics, scheduled messages,
translation, passport, premium, sponsored messages, CDN, chat statistics,
stickers/animation catalogs, `SearchMessagesFilter*` beyond the empty filter,
join/leave management, permissions, invite links, message forwarding, groups &
channels administration, drafts, etc.

The catch-all answer is `TdApi.Error(501, "Not supported by Shad engine: <query>")`.
Telegram X shows the error string; it never receives an `Ok` for a feature the
adapter did not actually perform.

## 6. Chat history paging contract

Telegram X's `MessagesLoader` sends:

| Situation | Request |
|---|---|
| initial open | `GetChatHistory(chatId, 0, 0, 19, onlyLocal=true)` then `onlyLocal=false` |
| scroll up | `GetChatHistory(chatId, oldestId, 0, 50, onlyLocal)` |
| scroll down | `GetChatHistory(chatId, newestId, -30, 31, onlyLocal)` |
| jump to message | `GetChatHistory(chatId, targetId, -19, 33, onlyLocal=false)` |

The adapter keeps the **newest window** of each chat that it actually fetched
from Shad (`MESSAGE_WINDOW = 100` messages) and answers:

* `onlyLocal = true`: only from that fetched window; empty when nothing has
  been fetched yet (Telegram X then retries with `onlyLocal = false`).
* `onlyLocal = false`: one `getMessages(guid, 100)` round-trip, then the
  requested page is sliced out of it.
* `totalCount` is the number of entries in the returned page.

Shad's `getMessages` returns `(object_guid, sort=FromMax, limit)` with **no
"older than message X" cursor**, so history deeper than the returned window
cannot be fetched. The adapter returns an empty page for those requests, which
Telegram X interprets as "top end reached" (`totalCount == 0 && !loadingLocal`
in `MessagesLoader`). This is a real, documented limitation of the Shad API.

## 7. Honesty rules (the ones that matter)

1. **Never fake a server confirmation.** `UpdateMessageSendSucceeded`,
   `UpdateMessageSendFailed`, `UpdateMessageContent`, `UpdateMessageEdited`,
   `UpdateDeleteMessages`, `UpdateChatReadInbox`, `UpdateFile` are emitted
   only after the corresponding Shad RPC returned.
2. **No invented read/delivered ticks.** Shad returns no delivered/read marker
   for own messages; the adapter never draws one.
3. **No invented message ids.** Chat-list previews use a synthetic id inside a
   reserved range that `GetMessage` resolves to the chat's real newest message;
   a preview is never treated as a real server message id anywhere else.
4. **No invented identities in the default path.** `Chat.messageSenderId` is
   filled only when the own user id is known.
5. **No `Ok` for unimplemented features.** Always a readable `TdApi.Error`.
6. **Errors keep the server's text.** `ShadException.message` is passed through
   verbatim so the user sees what Shad actually said.

## 8. Known gaps (documented, not worked around)

* **No realtime channel.** Shad's protocol is request/response (IranLMS v6).
  New messages appear via the 15-minute `ShadSyncWorker` and on chat open;
  there is no push socket.
* **No delivered/read receipts** for own messages (see §7.2).
* **History depth** is limited to the newest window (see §6).
* **`GetChatMessageCount`** returns the size of the loaded window, not the
  real total message count — `ChatEvent`/`GetChatEventLog` is not implemented.
* **Media bubbles** are all rendered as documents (`MessageDocument`) with the
  real file name/MIME/size and real downloaded bytes; there is no
  photo/video thumbnail pipeline, so the UI shows a file bubble + download
  rather than an inline preview.
* **Chat avatars**: Shad's `/getChats` exposes only an optional `avatarUrl`
  string (no photo files, no minithumbnail). Since 1.11 the adapter exposes a
  real `TdApi.File` for http(s) `avatarUrl` and `DownloadFile` fetches those
  exact bytes through the engine transport; a chat without `avatarUrl` has
  `photo == null`, so Telegram X shows its own generated placeholder. See
  `docs/AVATAR_CRASH_FIX.md` (this replaced a fabricated
  `Minithumbnail(0,0,null)` that crashed the chat list).
* **`SearchChatMessages`** is substring search over the loaded window; Shad has
  no server-side search cursor.
* **Unsupported Telegram-only surfaces** return 501 (see §5.3) — the UI shows
  the error rather than pretending.

## 9. Verification status

| Level | Status |
|---|---|
| Compiles (`:tdlib:compileDebugJavaWithJavac`, `:app:compileLatestDebugJavaWithJavac`) | ✅ GitHub Actions (see `CHANGELOG.md`) |
| Manifest + resources validate (`:app:processLatestDebugResources`, `:app:processLatestDebugMainManifest`) | ✅ added to CI in v1.11 |
| Real device + 3 real Shad accounts | ⏳ **not run here** — no Android device, no Shad credentials, Shad hosts are unreachable from CI. Procedure: `docs/ACCEPTANCE_TEST.md`. |

Nothing in this document claims a device test that has not happened.
