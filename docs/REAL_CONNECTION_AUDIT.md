# xArt Sh 1.11 — real-connection audit (profiles, avatars, messaging)

Scope: why user profile pictures did not display and why sending failed with
`Only admins can write messages in this group`, plus the profile/avatar and
send/receive paths across `Shad API → Shad engine → ShadAdapter/ShadSlot →
TdApi → Telegram X`.

Commits: `6c51777`, `786543e`, `36b0a2d`, `b953739`, `d9ba83e`
(branch `arena/f4ef1de4-art-sh`).
CI: run 52947289847 — **success** (compile, assemble, unit tests).
Release: `v1.11-build-159` (see the run's dispatch).

---

## 1. Profile / avatar problem

### Root causes (with evidence)

1. **No `TdApi.User` / `TdApi.Supergroup` was ever published.**
   `ShadSlot.buildChat()` created `TdApi.Chat` objects only; nothing emitted
   `UpdateUser` or `UpdateSupergroup`. Telegram X resolves a chat's photo,
   name and membership through `TdlibCache`, so every avatar fell back to the
   placeholder and every group looked like an unknown supergroup.
   Evidence: `ShadSlot.kt` before `6c51777` had no `UpdateUser(` /
   `UpdateSupergroup(` call outside `onGetMe`/`emitMeUpdate`; TGX reads the
   photo in `AvatarReceiver.java:614-680` (`cache().user(id).profilePhoto`,
   `chat.photo`).
2. **The photo descriptor was never carried.** The engine parsed only
   `avatarUrl` (a string field Shad does not send for avatars); the real
   descriptor is `abs_object.avatar_thumbnail` / `user.avatar_thumbnail`
   (`file_id, dc_id, access_hash_rec, size, mime`). `ShadUserInfo` /
   `ShadChatInfo` had no field for it.
3. **No real download path for avatars.** `TdApi.File` handed to TGX had no
   route through the engine's `downloadFile` (storage `GetFile.ashx` with
   `access-hash-rec` / `file-id` headers), so `ImageFile.isRemote()` was true
   forever and no bytes ever arrived.
4. **A missing/unknown user object renders the group-only string.** In
   `Tdlib.getRestrictionStatus()` (`Tdlib.java:12022-12118`) a chat with no
   cached `TdApi.User` returns `RESTRICTION_STATUS_UNAVAILABLE`, which
   `buildRestrictionText()` maps to `R.string.ChatDisabledMessages` — the exact
   string `Only admins can write messages in this group`
   (`strings.xml:4055`). That is why a missing profile produced a
   group-specific send error on every chat.

### Fix

* Engine (`IranLmsShadClient.kt`) parses the real fields:
  `parseUser` (name, username, phone, `avatar_thumbnail`, `last_online`,
  `online_time`), `parseAvatarFile` (real file descriptor),
  `parseChat` (`abs_object`, `access[]`, `avatar_thumbnail`,
  `last_message_id`, `last_message{author_object_guid, author_title, is_mine}`,
  `last_seen_my_mid`, `is_mute`, `is_pinned`, `slow_mode_duration`,
  `count_members`, `description`), `parseMember`, plus `getChatInfo`
  (`getChatsByID`), `getAvatars`, `getUserInfo(user_guid)`.
* Adapter (`ShadSlot.kt`): emits `UpdateUser` (for user chats, own profile,
  admins, members, `GetUser`) and `UpdateSupergroup` (for groups/channels,
  `GetSupergroup`) with real data; `profilePhoto()` / `chatPhotoOf()` build
  real `ProfilePhoto` / `ChatPhoto` from a real `TdApi.File`;
  `avatarFile()` keys the file id by the descriptor (`dcId|fileId|accessHash`)
  so an unchanged photo keeps its id and a changed photo gets a new id;
  `onDownloadFile` → `downloadShaderFile` downloads the real bytes through the
  engine and writes them into a **per-account** cache directory.
* No photo descriptor → `photo = null` → Telegram X renders its own
  initials/emoji placeholder (never a fake image, never a null-byte
  minithumbnail).
* Which API the photo comes from: `ChatFromServer.abs_object.avatar_thumbnail`
  (chat/user objects, `getChats`, `getChatsByID`, `getGroupInfo`,
  `getChannelInfo`, member rows) and `getUserInfo` → `user.avatar_thumbnail`;
  past photos come from `getAvatars{object_guid}` → `avatars[].main|thumbnail`
  and are returned via `GetUserProfilePhotos`.
* Real download: yes — `downloadFile` sends the storage `GetFile.ashx` request
  with `access-hash-rec`, `auth`, `file-id` headers (same contract as the
  official client). Not exercised live from this sandbox (Shad hosts are not
  reachable here) — see limitations.

---

## 2. Send problem

### Origin of the admin string

`Only admins can write messages in this group` is neither a server answer nor a
permission text invented by Shad. It is
`Tdlib.buildRestrictionText()` → `R.string.ChatDisabledMessages`, returned when
`getRestrictionStatus(chat, SEND_BASIC_MESSAGES)` yields
`RESTRICTION_STATUS_UNAVAILABLE`. That happens when

* `chatStatus(chatId)` is null **and** the chat is not a private chat with a
  cached user (`chat.type` was `ChatTypeSupergroup` with no `TdApi.Supergroup`
  in the cache), or
* the chat was a private chat whose `TdApi.User` was missing.

So the error is a **Telegram X cache-completeness symptom**, produced by two
adapter defects:

1. every non-user chat was reported as a supergroup, nothing emitted
   `TdApi.Supergroup`, so `supergroup.status` was always null;
2. `Chat.type` was `ChatTypePrivate(chatId)` fed the *chat* id instead of a
   user id, and `chat.permissions` was `fullPermissions()` (all-true), which
   also hid every real group restriction.

### Permission mapping vs real server answer

* Shad's real per-account rights are `ChatFromServer.access[]`
  (`ChatAccessEnum`: `SendMessages, ViewMessages, ChangeInfo, AddMember,
  PinMessages, BanMember, SetAdmin, …`); group defaults come from
  `getGroupDefaultAccess` (`access_list[]`); admin rights from
  `getGroupAdminAccessList`.
* `parseChat` now distinguishes **field absent** from **field present but
  empty** (`accessKnown`), so "the server stated nothing" is never confused
  with "the server granted nothing".
* `ShadPolicy.resolvePermissions()` (unit-tested):
  private chat → direct-message semantics (send allowed);
  group/channel → explicit `access[]` when known, else the group's real
  default rights, else `null` (unknown — never assumed allowed).
* `ShadPolicy.supergroupStatus()` builds the real `ChatMemberStatus`:
  `Creator` / `Administrator` (with the server's admin rights) / `Member`
  (when the server granted `SendMessages` explicitly or by group default) /
  `Restricted` (with the real permission object). It never invents admin.
* Chat types are fully separated: private → `ChatTypePrivate(userId)` with a
  real positive user id; group → `ChatTypeSupergroup(sgId, false)`; channel →
  `ChatTypeSupergroup(sgId, true)`; `ShadIds` allocates group chat ids as
  `fromSupergroupId(seq)` so Telegram X's own `toSupergroupId` inverse is exact
  (no hashing, no fabricated id).

### Classes changed

`shad-engine`: `ShadModels.kt` (`ShadChatInfo` +`accessKnown`, `defaultAccess`,
`defaultAccessKnown`, `memberCount`, `joinType`, `description`, …),
`ShadService.kt` (getChatInfo, getGroupDefaultAccess, getGroupInfo,
getChannelInfo, getGroup/ChannelAdmin+AllMembers, getGroupAdminAccessList,
getAvatars, getUserInfo(userGuid)), `IranLmsShadClient.kt` (all parsers + RPCs,
real `actionOnMessageReaction`).
`app`: `ShadSlot.kt` (real peer objects, permissions/status, new
GetSupergroup / GetSupergroupFullInfo / GetChatMember / GetChatAdministrators /
GetUserFullInfo / GetUserProfilePhotos / SearchChatMembers / GetUser handlers,
real receive loop, real reactions), `ShadPolicy.kt` (new, unit-tested mapping),
`ShadIds.kt` (per-account id blocks), `ShadPolicyTest.kt` (new).

### Was sending really tested?

* **Unit-tested**: permission/status mapping, private-vs-group resolution,
  id ranges and per-account isolation.
* **Compiled + assembled** in CI, unit tests pass.
* **NOT device-tested against live Shad** — this sandbox cannot reach Shad
  servers or drive a real phone, so the two-account send/receive and
  member-send-in-group acceptance tests are **not** done. See limitations.

---

## 3. Per-feature capability status

| Feature | Status |
|---|---|
| Own profile (name, username, phone, photo) | implemented; compiles + unit-tested; live not tested |
| Other users' profile + photo | implemented; live not tested |
| Chat/group/channel photo | implemented; live not tested |
| User list in chats / members / admins | implemented (GetChatMember, GetChatAdministrators, SearchChatMembers); live not tested |
| Real avatar file download | implemented (GetFile.ashx path); live not tested |
| Payload-less photo placeholder | real (`photo = null` → TGX placeholder); unit-tested policy |
| Text send (real id, only after server confirmation) | implemented; live not tested |
| Receive new messages | **new**: server-driven `getChats` poll + `getMessages` → `UpdateNewMessage`; live not tested |
| History load | implemented (`getMessages`); live not tested |
| Private / group / channel permission separation | implemented + unit-tested |
| Multi-account id isolation | implemented + unit-tested (fixed a real collision) |
| Reactions | real RPC (`actionOnMessageReaction`, id table 1..72); implemented, untested live |
| Channels members/admin RPCs | `getChannelAllMembers` / `getChannelAdminMembers` (corrected from a non-existent `getChannelMembers`) |
| Media upload/send | implemented; untested live |
| Pinning, folders, secret chats, forums, polls | **unsupported by Shad** → honest 501/404 |
| `SetChatMemberStatus` | **unsupported** → honest 501 |

---

## 4. Evidence

* Files: `app/src/main/java/org/thunderdog/challegram/shad/ShadSlot.kt`,
  `.../shad/ShadPolicy.kt`, `.../shad/ShadIds.kt`,
  `shad-engine/src/main/java/com/xart/sh/manager/shad/IranLmsShadClient.kt`,
  `ShadModels.kt`, `ShadService.kt`,
  `app/src/test/kotlin/org/thunderdog/challegram/shad/ShadPolicyTest.kt`.
* Key functions: `ShadPolicy.resolvePermissions/ supergroupStatus /
  permissionsFrom / adminRightsFrom`, `ShadSlot.emitPeerObjects /
  buildChat / refreshChatInfo / avatarFile / onDownloadFile /
  downloadShaderFile / onSendMessage / startReceivePolling /
  deliverNewMessages / onAddMessageReaction`, `IranLmsShadClient.parseUser /
  parseAvatarFile / parseChat / parseMember / getUserInfo / getAvatars /
  getGroupDefaultAccess / getChannelAllMembers`.
* Commits: `6c51777`, `786543e`, `36b0a2d`, `b953739`, `d9ba83e`.
* CI: run `52947289847` — success; unit-test step (incl. the new
  `ShadPolicyTest`) passed; debug APK artifact produced.
* Release APK(s): see the workflow-dispatch release on `arena/f4ef1de4-art-sh`
  for commit `d9ba83e` (4 ABIs, debug-signed).
* Real request/response logs: **none in this sandbox** — Shad hosts are
  unreachable from here (TLS EOF), so no live trace could be captured.

---

## 5. Remaining limitations (nothing hidden)

1. **No live Shad session, no real device test.** The two-account
   send/receive test, the self-created group member-send test, photo-change
   pickup, airplane-mode behaviour and logout/login restore are all **not
   run**. All runtime claims above are compile + unit-test level only.
2. **Reaction id table** comes from the Rubika/Shad client ecosystem
   (`ReactionsEmoji` ids 1..72); the exact Shad server schema for
   `actionOnMessageReaction` beyond `{object_guid, message_id, action,
   reaction_id}` was not confirmed against a live response.
3. **`access[]` semantics in `getChats` vs `getChatsByID`**: only a live
   response can confirm which list carries the per-account rights; the code
   handles both and treats a missing field as unknown (never as allowed).
4. **Receive latency** is the poll interval (5 s) because the Shad change feed
   is a WebSocket the engine does not yet speak; polling `getChats` is the
   honest fallback available in the API catalogue.
5. **APK signing** remains the CI debug keystore, so installing over a build
   signed with another key still needs uninstall-first (unchanged, see
   `docs/AVATAR_CRASH_FIX.md` / release notes).
6. The earlier "icon never changed" item: the S+ adaptive icon was committed in
   `fcf2823`; whether the user's phone now shows it depends on installing a
   build from that commit or later (not verifiable from here).
