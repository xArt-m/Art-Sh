# xArt Sh 1.11 — chat-list avatar crash (independent defect #A-1)

## 1. Exact crash (device logcat, build 121/123)

```
java.lang.NullPointerException: Attempt to get length of null array
  at org.thunderdog.challegram.loader.ImageFileLocal.<init>(ImageFileLocal.java:52)
  at org.thunderdog.challegram.loader.AvatarReceiver.loadMinithumbnail(AvatarReceiver.java)
  at org.thunderdog.challegram.loader.AvatarReceiver.requestPhoto(...)
  at org.thunderdog.challegram.loader.AvatarReceiver.requestResources(...)
  at org.thunderdog.challegram.component.dialogs.ChatView.setChat(...)
  at org.thunderdog.challegram.component.dialogs.ChatsAdapter.onBindViewHolder(...)
```

## 2. How `null` got into `ImageFileLocal`

`AvatarReceiver.requestPhoto(ChatPhotoInfo, ...)` (the chat-list avatar path) calls

```java
loadMinithumbnail(chatPhotoInfo.minithumbnail);
```

and `loadMinithumbnail` only checked `minithumbnail != null`:

```java
ImageFile file = minithumbnail != null ? new ImageFileLocal(minithumbnail) : null;
```

The value came from `ShadSlot.buildChat()` (`app/src/main/java/.../shad/ShadSlot.kt`), which
fabricated one for **every** chat:

```kotlin
tdChat.photo = TdApi.ChatPhotoInfo(emptyFile(), emptyFile(), TdApi.Minithumbnail(0, 0, null), false, false)
```

So `minithumbnail != null` was true while `minithumbnail.data == null`, and

```java
public ImageFileLocal (byte[] jpeg, boolean noBlur) {
  super(null, newFakeLocalFile(null, jpeg.length), jpeg);   // <-- line 52, jpeg == null
```

threw `NullPointerException: Attempt to get length of null array` on the main thread.

Shad's `/getChats` response carries **no photo data at all** — only an optional
`avatarUrl` string (see `ShadChatInfo.avatarUrl` in
`shad-engine/.../ShadModels.kt`, filled in `IranLmsShadClient.parseChat`). The adapter
should never have claimed a photo existed.

## 3. What was wrong, layer by layer

| Layer | Defect | Fix |
|---|---|---|
| `ShadSlot.buildChat()` | fabricated `ChatPhotoInfo(empty, empty, Minithumbnail(0,0,null))` for every chat | `chat.photo` is `null` (TGX initials/emoji placeholder) unless Shad actually returned an `avatarUrl`; when it did, a **real** `TdApi.File` backed by that URL is exposed |
| `ShadSlot.onDownloadFile` | could only serve message attachments | serves avatar URLs too: `ShadEngineContainer.transport.fetchBytes(url)` (OkHttp, same headers/timeouts as API calls) → cached file → `TdApi.UpdateFile`; network/HTTP failure → honest `TdApi.Error`, UI keeps the placeholder |
| `ShadEngineContainer` / `ShadTransport` | no byte-fetch API | exposed `transport` + `fetchBytes(url)` |
| `ImageFileLocal(byte[], boolean)` | `jpeg.length` on null; `U.sha1(null)` on null; empty array produced a fake cache key | null/empty → an *empty* `ImageFileLocal` (`isEmpty() == true`, no invented path), no throw |
| `ImageFileLocal(Minithumbnail)` | passed `minithumbnail.data` blindly | null-safe; added `ImageFileLocal.hasData(Minithumbnail)` |
| `AvatarReceiver.loadMinithumbnail` | loaded an empty minithumbnail | skips when `ImageFileLocal.isEmpty()` |
| `AvatarReceiver` (USER / CHAT) | a `ProfilePhoto`/`ChatPhotoInfo` with no real file was still treated as a photo | `AvatarPhotoPolicy.hasPhotoFile(...)` → falls back to the standard TGX placeholder |
| 18 `new ImageFileLocal(minithumbnail)` call sites | guarded only by `minithumbnail != null` | `ImageFileLocal.hasData(...)` |
| `ImageReader.readImage` | empty path handed to decoders | returns `null` (no bitmap) |

No fake image data is created anywhere; no generic `try/catch` hides the NPE.

## 4. Data contract now

* **Shad has no avatar bytes for a chat** → `TdApi.Chat.photo == null` → Telegram X shows its
  own generated placeholder (initials + accent colour). This is the normal Telegram case for
  chats without a photo.
* **Shad returned `avatarUrl` (http/https)** → `photo.small/big` point at a real
  `TdApi.File`; `DownloadFile` fetches those exact bytes; a failure leaves the placeholder.
* **Non-http(s) `avatarUrl`** → ignored (logged), placeholder.
* A `Minithumbnail` with `null` or empty `data` is never treated as a picture.

## 5. Tests

### 5.1 JVM unit tests (run in CI: `:app:testLatestDebugUnitTest`)

* `app/src/test/java/.../loader/ImageFileLocalTest.java` — 10 tests:
  null minithumbnail / null data / empty data / null byte[] / empty byte[] must not throw
  and must be empty; real bytes keep the cache path; `_noblur` suffix; `hasData` contract;
  well-defined id for empty files; path constructor.
* `app/src/test/java/.../loader/AvatarPhotoPolicyTest.java` — 9 tests: fabricated
  `Minithumbnail(0,0,null)` is not a photo; chat without photo → placeholder; remote-only
  photo is a photo; mini-bytes-only is a photo; local-file photo; mixed chat list states.

### 5.2 On-device self-test (CI emulator, API 34, x86_64)

`AvatarSelfTest` (`unsorted/AvatarSelfTest.kt`) runs the same constructors on a real Android
runtime through a **debug-only** broadcast (`sh.xart.avatarselftest`, receiver enabled only in
debug builds via `manifestPlaceholders["debugReceiverEnabled"]`), and writes
`files/logs/xart-avatar-selftest.txt` + logcat tag `xart-avatar`.

Evidence: `docs/ci-evidence/run-148/phases/07-avatar-selftest.txt` — all scenarios PASS
(the single FAIL in that run was an arithmetic mistake in the test's expected counter, fixed
in `e5bf3c8`; the product results in the same output were correct: fabricated photo rejected,
placeholder for photo-less chat, 2 real photos recognised).

## 6. Honest limitations

* **The real chat list was not exercised end-to-end** on device: opening the chat list
  requires a logged-in Shad account (real phone number + SMS code), and the Shad servers are
  unreachable from the CI network. What *is* verified on device is the exact constructor and
  policy code the adapter calls (`ImageFileLocal` + `AvatarPhotoPolicy`), and the app's
  start-up → home → login screen flow.
* The real-avatar download path (`fetchBytes`) requires a live `avatarUrl` from a logged-in
  account; it is covered by code review only.
* ARM64/ARMv7 APKs are built but were not installed on this emulator (x86_64 image).
