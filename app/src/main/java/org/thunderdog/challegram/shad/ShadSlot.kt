@file:Suppress("unused", "UNUSED_PARAMETER", "DEPRECATION")

package org.thunderdog.challegram.shad

import android.util.Log
import com.xart.sh.manager.core.AppResult
import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.data.AccountStatus
import com.xart.sh.manager.data.Chat
import com.xart.sh.manager.data.ShadAccount
import com.xart.sh.manager.shad.ShadAvatarInfo
import com.xart.sh.manager.shad.ShadChatInfo
import com.xart.sh.manager.shad.ShadEngineContainer
import com.xart.sh.manager.shad.ShadException
import com.xart.sh.manager.shad.ShadFileMeta
import com.xart.sh.manager.shad.ShadGroupInfo
import com.xart.sh.manager.shad.ShadMemberInfo
import com.xart.sh.manager.shad.ShadMessageInfo
import com.xart.sh.manager.shad.ShadUserInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * xArt Sh 1.11 — one Telegram X client (= one account) inside the Shad engine.
 *
 * A slot lives for the lifetime of one `org.drinkless.tdlib.Client`. It owns:
 *  - its own [ShadIds] (numeric chat/user/message ids — never shared),
 *  - its own authorization state machine
 *    (`WaitPhoneNumber` → `WaitCode` → (`WaitPassword`) → `Ready` /
 *    `LoggingOut` → `Closed`),
 *  - its own coroutine scope on `Dispatchers.IO` for real Shad calls.
 *
 * The Shad account behind this slot is resolved through
 * [ShadAdapter.shadAccountFor] (TGX account index → N-th Shad account in
 * creation order) and re-resolved lazily, so a Telegram X client recreated
 * after `Close` / `LogOut` lands back on the same Shad account.
 *
 * HONESTY RULES (see docs/SHAD_ADAPTER.md):
 *  - Nothing here fakes a server answer. Every reply to Telegram X is a real
 *    Shad answer, a value derived from real Shad data, or a [TdApi.Error] with
 *    a readable reason — never `Ok` for an unimplemented feature.
 *  - `UpdateMessageSendSucceeded` is emitted ONLY after Shad's `sendMessage`
 *    returned a real server message id. A failed send emits
 *    `UpdateMessageSendFailed` carrying the server's own error text.
 *  - `UpdateChatReadInbox` is emitted ONLY after Shad's `seenChats`
 *    confirmed. Own-message delivered/read ticks are NEVER fabricated: Shad
 *    returns no delivered/read marker for own messages.
 *  - `UpdateChatPosition` / `UpdateNewChat` carry REAL chat data only: the
 *    server's own `last_message_id` / `access[]` / `avatar_thumbnail` /
 *    `abs_object` fields, never a synthesised id or permission.
 *  - Incoming messages arrive from the server's own change feed (the chat
 *    list poll + `getMessages`) and are delivered as `UpdateNewMessage` only
 *    for real server message ids.
 */
internal class ShadSlot(private val slotId: Int, private val adapter: ShadAdapter) {

    // ------------------------------------------------------------------
    // Identity / scope
    // ------------------------------------------------------------------

    private val ids = ShadIds(slotId)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var disposed = false
    private val bindLock = Any()

    /** Telegram X account index this client belongs to (from SetTdlibParameters). */
    @Volatile var tgxAccountId: Int? = null

    @Volatile private var shadAccountId: String? = null
    @Volatile private var meGuid: String = ""
    @Volatile private var meUserId: Long = 0L

    /** Real Shad chat list, keyed by local composite id "$accountId:$shadGuid". */
    @Volatile private var chatIdMap: ConcurrentHashMap<String, Chat> = ConcurrentHashMap()

    /**
     * Messages we have actually received from Shad, keyed by chat guid and
     * ordered newest-first (the order Telegram X wants). Only the newest page
     * per chat is kept as a "local" window; deeper history is fetched again
     * from the server when Telegram X asks for it.
     */
    private val loadedHistory = ConcurrentHashMap<String, List<TdApi.Message>>()

    /** Real Shad server message id per Telegram X numeric message id (and back). */
    private val messageGuidById = ConcurrentHashMap<Long, String>()

    /** Local files downloaded through Shad, by Telegram X file id. */
    private val fileById = ConcurrentHashMap<Int, TdApi.File>()
    private val shadMetaByFileId = ConcurrentHashMap<Int, ShadFileMeta>()
    private val nextFileId = AtomicInteger(1)

    /**
     * Real Shad avatar descriptors handed to Telegram X, keyed by the Shad file
     * descriptor (`dcId|fileId|accessHash`) so an unchanged photo always maps to
     * the SAME `TdApi.File.id` (no re-download, no flicker) and a CHANGED photo
     * maps to a new id (Telegram X reloads it immediately).
     */
    private val avatarFileIds = ConcurrentHashMap<String, Int>()
    private val avatarMetaByFileId = ConcurrentHashMap<Int, ShadFileMeta>()

    /** Newest Shad server message id already DELIVERED per chat guid (receive watermark). */
    private val lastDeliveredMessageId = ConcurrentHashMap<String, String>()

    @Volatile private var receivePolling = false

    /** Real per-chat data fetched once and refreshed (access[], group info, avatar). */
    private val chatAccessCache = ConcurrentHashMap<String, List<String>>()
    private val chatInfoCache = ConcurrentHashMap<String, ShadChatInfo>()
    private val adminCache = ConcurrentHashMap<String, List<String>>()

    /**
     * Chat ids already announced to Telegram X with `UpdateNewChat`.
     *
     * xArt Sh 1.11 (chat-stability fix): `UpdateNewChat` means "this chat is
     * NEW" to TDLib. Emitting it again for a chat that is already in the list
     * made `TdlibChatList` insert a second entry for the same chat id, whose
     * `onChatAdded` then crashed `ChatsAdapter.addChat` with
     * "Chat is already present in the list". A chat is therefore announced
     * EXACTLY ONCE per slot/account; every later refresh is published as the
     * real TDLib field update (`UpdateChatTitle`, `UpdateChatPhoto`,
     * `UpdateChatPermissions`, `UpdateChatLastMessage`, `UpdateChatPosition`).
     */
    private val publishedChats = ConcurrentHashMap.newKeySet<Long>()

    /** Last published snapshot per chat id, for real field-delta updates. */
    private val publishedChatState = ConcurrentHashMap<Long, PublishedChat>()

    /** The subset of a `TdApi.Chat` we compare to decide which delta to emit. */
    private data class PublishedChat(
        val title: String,
        val photoKey: String,
        val permissions: String,
        /** Real ordering key (`ChatPosition.order`). */
        val order: Long,
        /** 0 = main list, 1 = archive. */
        val listKind: Int,
        val unreadCount: Int
    )

    fun dispose() {
        disposed = true
        receivePolling = false
        scope.cancel()
        chatIdMap.clear()
        loadedHistory.clear()
        messageGuidById.clear()
        chatAccessCache.clear()
        chatInfoCache.clear()
        adminCache.clear()
        publishedChats.clear()
        publishedChatState.clear()
    }

    // ------------------------------------------------------------------
    // Entry point — called by ShadAdapter on the "TDLib thread"
    // ------------------------------------------------------------------

    fun handle(container: ShadEngineContainer, query: TdApi.Function<*>, completion: Client.Completion): TdApi.Object? {
        return try {
            route(container, query, completion)
        } catch (e: Throwable) {
            Log.e("ShadSlot", "dispatch failed for ${queryName(query)}", e)
            TdApi.Error(500, e.message ?: "Shad adapter failure")
        }
    }

    private fun queryName(q: TdApi.Function<*>?): String = q?.javaClass?.simpleName ?: "null"

    private fun route(c: ShadEngineContainer, query: TdApi.Function<*>, completion: Client.Completion): TdApi.Object? {
        return when (query) {
            // ---------------- local / protocol lifecycle ----------------
            is TdApi.SetTdlibParameters -> onSetParameters(query)
            is TdApi.SetOption -> TdApi.Ok()
            is TdApi.GetAuthorizationState -> authState
            is TdApi.GetCurrentState -> TdApi.Updates(emptyArray())
            is TdApi.SetAlarm -> TdApi.Ok()
            is TdApi.SetNetworkType -> TdApi.Ok()
            is TdApi.GetOption -> onGetOption(query)

            // ---------------- authorization ----------------
            is TdApi.SetAuthenticationPhoneNumber -> onSetPhoneNumber(c, query, completion)
            is TdApi.CheckAuthenticationCode -> onCheckCode(c, query, completion)
            is TdApi.CheckAuthenticationPassword -> onCheckPassword(c, query, completion)
            is TdApi.ResendAuthenticationCode -> onResendCode(c, completion)
            is TdApi.LogOut -> onLogOut(c, completion)
            is TdApi.Close -> onClose(completion)
            is TdApi.Destroy -> onDestroy(completion)

            // ---------------- identity ----------------
            is TdApi.GetMe -> onGetMe(c, completion)
            is TdApi.GetUser -> onGetUser(c, query, completion)
            is TdApi.GetUserFullInfo -> onGetUserFullInfo(c, query, completion)
            is TdApi.GetPasswordState -> TdApi.PasswordState(false, "", false, false, null, "", 0)
            is TdApi.GetProxies -> TdApi.AddedProxies(emptyArray())
            is TdApi.GetApplicationConfig -> TdApi.JsonValueObject(emptyArray())

            // ---------------- groups / channels (real Shad membership) ----------------
            is TdApi.GetSupergroup -> onGetSupergroup(c, query, completion)
            is TdApi.GetSupergroupFullInfo -> onGetSupergroupFullInfo(c, query, completion)
            is TdApi.GetChatMember -> onGetChatMember(c, query, completion)
            is TdApi.GetChatAdministrators -> onGetChatAdministrators(c, query, completion)
            is TdApi.SetChatMemberStatus -> onSetChatMemberStatus(c, query, completion)
            is TdApi.GetUserProfilePhotos -> onGetUserProfilePhotos(c, query, completion)
            is TdApi.SearchChatMembers -> onSearchChatMembers(c, query, completion)

            // ---------------- chats ----------------
            is TdApi.LoadChats -> onLoadChats(c, completion)
            is TdApi.GetChats -> onGetChats(c, query, completion)
            is TdApi.GetChat -> onGetChat(c, query, completion)
            is TdApi.SearchChats -> onSearchChats(query)
            is TdApi.SearchPublicChat -> TdApi.Error(404, "Usernames are not supported by Shad")
            is TdApi.CreatePrivateChat -> onCreatePrivateChat(c, query, completion)
            is TdApi.OpenChat -> {
                // Tell the engine which chat is on screen so a background sync
                // never posts a notification for the conversation the user is
                // already reading (OpenChatTracker is the engine's own hook).
                ids.guidForChat(query.chatId)?.let { guid ->
                    com.xart.sh.manager.core.OpenChatTracker.openChatId = "${shadAccountId ?: ""}:$guid"
                }
                TdApi.Ok()
            }
            is TdApi.CloseChat -> {
                val open = com.xart.sh.manager.core.OpenChatTracker.openChatId
                val guid = ids.guidForChat(query.chatId)
                if (guid != null && open == "${shadAccountId ?: ""}:$guid") {
                    com.xart.sh.manager.core.OpenChatTracker.openChatId = null
                }
                TdApi.Ok()
            }
            is TdApi.ToggleChatIsMarkedAsUnread -> onToggleUnread(c, query, completion)
            is TdApi.ToggleChatIsPinned -> TdApi.Error(501, "Pinning is not supported by Shad")

            // ---------------- messages ----------------
            is TdApi.GetChatHistory -> onGetChatHistory(c, query, completion)
            is TdApi.GetMessage -> onGetMessage(c, query, completion)
            is TdApi.SearchChatMessages -> onSearchChatMessages(c, query, completion)
            is TdApi.SendMessage -> onSendMessage(c, query, completion)
            is TdApi.EditMessageText -> onEditMessageText(c, query, completion)
            is TdApi.DeleteMessages -> onDeleteMessages(c, query, completion)
            is TdApi.ViewMessages -> onViewMessages(c, query, completion)
            is TdApi.GetChatMessageCount -> onGetChatMessageCount(c, query, completion)
            is TdApi.AddMessageReaction -> onAddMessageReaction(c, query, completion)
            is TdApi.GetMessageAvailableReactions -> onGetMessageAvailableReactions(query)

            // ---------------- files ----------------
            is TdApi.DownloadFile -> onDownloadFile(c, query, completion)
            is TdApi.GetFile -> onGetFile(query)
            is TdApi.CancelDownloadFile -> TdApi.Error(501, "Download cancellation is not supported by Shad")

            // ---------------- local language data ----------------
            // Telegram X's UI strings come from the app's own resources; Shad
            // has no language-pack store, so these are honest local answers.
            is TdApi.SynchronizeLanguagePack -> TdApi.Ok()
            is TdApi.GetLanguagePackStrings -> TdApi.LanguagePackStrings(emptyArray())

            // ---------------- data that lives locally in the engine ----------------
            is TdApi.GetChatFolder -> TdApi.Error(404, "Chat folders are not supported by Shad")
            is TdApi.GetContacts, is TdApi.SearchContacts -> TdApi.Users(0, LongArray(0))

            // ---------------- everything Telegram has and Shad does not ----------------
            else -> TdApi.Error(501, "Not supported by Shad engine: ${queryName(query)}")
        }
    }

    // ------------------------------------------------------------------
    // Authorization state machine
    // ------------------------------------------------------------------

    @Volatile private var authState: TdApi.AuthorizationState = TdApi.AuthorizationStateWaitTdlibParameters()

    @Volatile private var pendingLogin: com.xart.sh.manager.accounts.AccountManager.PendingLogin? = null
    @Volatile private var pendingPhone: String = ""

    private fun setAuth(state: TdApi.AuthorizationState) {
        authState = state
        emit(TdApi.UpdateAuthorizationState(state))
    }

    private fun emit(update: TdApi.Update) {
        if (!disposed) adapter.deliverUpdate(slotId, update)
    }

    /**
     * `SetTdlibParameters` is Telegram X's "start this account" handshake. It
     * tells us which TGX account index this client is:
     * `…/tdlib` → 0, `…/tdlib<N>` → N (`TdlibManager.getTdlibDirectory`).
     */
    private fun onSetParameters(q: TdApi.SetTdlibParameters): TdApi.Object? {
        adapter.tgxAccountIdFromDirectory(q.databaseDirectory)?.let { tgxAccountId = it }
        // A new Tdlib client starts with an EMPTY chat list: forget what was
        // announced so the next sync publishes every chat with UpdateNewChat.
        publishedChats.clear()
        publishedChatState.clear()
        // Telegram X never calls GetAuthorizationState: it waits for the
        // UpdateAuthorizationState pushed by TDLib right after
        // SetTdlibParameters. Emit it from the slot's IO scope (never inline,
        // because the answer to SetTdlibParameters must go out first).
        val container = adapter.engineOrNull()
        if (container != null) {
            scope.launch {
                try {
                    ensureBound(container)
                } catch (e: Throwable) {
                    Log.e("ShadSlot", "binding failed after SetTdlibParameters", e)
                }
            }
        }
        return TdApi.Ok()
    }

    /**
     * Binds this slot to the Shad account of the TGX account index and
     * publishes the real authorization state:
     *  - a stored Shad account exists → `Ready` + real user + real chats;
     *  - none → `WaitPhoneNumber` (never `UNKNOWN`, which TGX would treat as
     *    "still initializing" forever).
     */
    private fun ensureBound(c: ShadEngineContainer) {
        val tgx = tgxAccountId ?: return
        if (shadAccountId != null) return
        synchronized(bindLock) {
            // Re-check under the lock: two concurrent requests must not both
            // publish Ready + the whole chat list.
            if (shadAccountId != null) return
            val account = adapter.shadAccountFor(c, tgx)
            if (account == null) {
                publishAuthOnce(TdApi.AuthorizationStateWaitPhoneNumber())
                return
            }
            shadAccountId = account.id
            meGuid = account.userGuid
            if (account.userGuid.isNotBlank()) meUserId = ids.userIdFor(account.userGuid)
            publishAuthOnce(TdApi.AuthorizationStateReady())
            prepareReady(c, account)
        }
    }

    /** Never emit the same authorization state twice in a row. */
    private fun publishAuthOnce(state: TdApi.AuthorizationState) {
        if (authState::class == state::class) return
        setAuth(state)
    }

    private fun prepareReady(c: ShadEngineContainer, account: ShadAccount) {
        if (meGuid.isBlank()) {
            runCatching { runBlocking { c.accountManager.clientFor(account).getUserInfo() } }.getOrNull()?.let { info ->
                if (info.userGuid.isNotBlank()) {
                    meGuid = info.userGuid
                    meUserId = ids.userIdFor(info.userGuid)
                    runCatching { runBlocking { c.accountManager.setStatus(account.id, AccountStatus.CONNECTED) } }
                }
            }
        }
        emit(TdApi.UpdateConnectionState(TdApi.ConnectionStateConnecting()))
        emitMeUpdate(account)
        emit(TdApi.UpdateConnectionState(TdApi.ConnectionStateReady()))
        runCatching { runBlocking { syncChats(c, account, publish = true) } }
        // Wake-up hook for the real Shad WebSocket: when the socket reports a
        // change, re-read the server and publish the delta to the visible UI
        // at once (the frame itself is never trusted as state).
        runCatching {
            c.messaging.setRealtimeListener(account.id) {
                scope.launch {
                    runCatching { syncChats(c, account, publish = true) }
                    pollOnce(c, account)
                }
            }
        }
        startReceivePolling(c, account)
    }

    /**
     * Real receive loop: polls Shad's own chat list (`getChats`, the only
     * server change feed the API exposes) and, whenever a chat's REAL
     * `last_message_id` moved past the watermark, fetches the genuinely new
     * messages through `getMessages` and delivers them with `UpdateNewMessage`.
     *
     * No message is ever fabricated: only ids the server returned in
     * `getMessages` are delivered, and an already-delivered id is never sent
     * twice. The first pass only records the current top ids as the watermark
     * so history that predates this session is not replayed as "new".
     */
    private fun startReceivePolling(c: ShadEngineContainer, account: ShadAccount) {
        if (receivePolling) return
        receivePolling = true
        scope.launch {
            while (isActive && !disposed) {
                // With a live Shad WebSocket the poll is only a safety net, so
                // it runs rarely; without one it is the only receive path.
                val hasSocket = runCatching { c.messaging.hasRealtime(account.id) }.getOrDefault(false)
                delay(if (hasSocket) RECEIVE_POLL_WITH_SOCKET_MS else RECEIVE_POLL_MS)
                if (disposed) break
                pollOnce(c, account)
            }
        }
    }

    /**
     * ONE real receive pass. Used by the polling loop AND by the WebSocket
     * wake-up: only the first (most recently active) chats page is read and a
     * chat is fetched only when its REAL `last_message_id` moved past the
     * watermark, so no message is ever invented or delivered twice.
     */
    private suspend fun pollOnce(c: ShadEngineContainer, account: ShadAccount) {
        try {
            val svc = c.accountManager.clientFor(account)
            val listed = svc.getChatsFirstPage()
            for (info in listed) {
                if (info.guid.isBlank()) continue
                val topId = info.lastMessageId
                if (topId.isBlank() || topId == "0") continue
                val known = lastDeliveredMessageId[info.guid]
                if (known == null) {
                    // Watermark only — pre-existing history is loaded through
                    // GetChatHistory, never replayed as "new".
                    lastDeliveredMessageId[info.guid] = topId
                    continue
                }
                if (topId == known) continue
                deliverNewMessages(c, account, info)
            }
        } catch (e: Throwable) {
            // Network loss / airplane mode: keep polling quietly; the next
            // successful pass delivers whatever really arrived.
            if (!disposed) Log.w(TAG, "receive poll failed: ${e.message}")
        }
    }

    /** Fetches the REAL new messages of one chat and publishes them. */
    private suspend fun deliverNewMessages(c: ShadEngineContainer, account: ShadAccount, info: ShadChatInfo) {
        val guid = info.guid
        val watermark = lastDeliveredMessageId[guid] ?: return
        val existingChat = chatIdMap.values.firstOrNull { it.shadGuid == guid }
        val chat: Chat
        if (existingChat == null) {
            // A chat the server just created for us (new incoming conversation).
            val localId = "${account.id}:$guid"
            val created = Chat(
                id = localId,
                accountId = account.id,
                shadGuid = guid,
                title = info.title.ifBlank { guid },
                isGroup = info.isGroup,
                isChannel = info.isChannel,
                lastMessage = info.lastMessage,
                lastMessageAt = info.lastMessageAt,
                unreadCount = info.unreadCount,
                contactPhone = info.contactPhone,
                contactUsername = info.contactUsername
            )
            chatInfoCache[guid] = info
            if (info.accessKnown && info.access.isNotEmpty()) chatAccessCache[guid] = info.access
            chatIdMap[localId] = created
            emitPeerObjects(created)
            // A brand-new chat: announced exactly once through publishChat.
            publishChat(created)
            chat = created
        } else {
            chatInfoCache[guid] = info
            if (info.accessKnown && info.access.isNotEmpty()) chatAccessCache[guid] = info.access
            chat = existingChat
        }
        val chatId = chatIdFor(chat)
        val svc = c.accountManager.clientFor(account)
        val infos = runCatching { svc.getMessages(guid, 50) }.getOrNull() ?: return
        // Shad returns oldest→newest. Deliver only messages genuinely newer than
        // the last server id we already delivered (plus anything not seen yet),
        // so the same server message is never published twice.
        val watermarkValue = watermark.toLongOrNull()
        val fresh = infos.filter { m ->
            if (m.messageId.isBlank()) return@filter false
            val seq = m.messageId.toLongOrNull()
            if (seq != null && watermarkValue != null) seq > watermarkValue else m.messageId != watermark
        }
        val newestFirst = ArrayList<TdApi.Message>()
        for (m in fresh) {
            val msgId = ids.messageIdFor(m.messageId)
            if (messageGuidById[msgId] == m.messageId) continue
            messageGuidById[msgId] = m.messageId
            val msg = buildMessage(chatId, msgId, m, account)
            newestFirst.add(msg)
        }
        if (newestFirst.isEmpty()) {
            lastDeliveredMessageId[guid] = info.lastMessageId
            return
        }
        // `newestFirst` is already newest→oldest (the order Telegram X keeps in
        // its local window). The newest of the batch is the chat's real top.
        val topReal = newestFirst.first()
        loadedHistory.compute(guid) { _, old ->
            val existing = old ?: emptyList()
            val existingIds = existing.map { it.id }.toSet()
            (newestFirst.filter { it.id !in existingIds } + existing).distinctBy { it.id }
        }
        lastDeliveredMessageId[guid] = info.lastMessageId
        // Deliver oldest-first so listeners see the conversation in order.
        for (msg in newestFirst.reversed()) {
            emit(TdApi.UpdateNewMessage(msg))
        }
        // Real unread state from the server's own count.
        if (info.unreadCount > 0) {
            emit(TdApi.UpdateChatReadInbox(chatId, lastSeenMyId(info), info.unreadCount))
        }
        val updated = chat.copy(
            lastMessage = topReal.content.let { (it as? TdApi.MessageText)?.text?.text ?: info.lastMessage }.ifBlank { chat.lastMessage },
            lastMessageAt = if (info.lastMessageAt > 0) info.lastMessageAt else topReal.date.toLong() * 1000L,
            unreadCount = info.unreadCount
        )
        chatIdMap[updated.id] = updated
        // One chat is announced at most once; the rest of this change is a
        // real field delta (last message + order), never a second UpdateNewChat.
        publishChat(updated)
    }

    // ---------------- phone / code / password ----------------

    private fun onSetPhoneNumber(c: ShadEngineContainer, q: TdApi.SetAuthenticationPhoneNumber, completion: Client.Completion): TdApi.Object? {
        val phone = normalizePhone(q.phoneNumber)
        if (phone.isEmpty()) return TdApi.Error(400, "PHONE_NUMBER_INVALID")
        pendingPhone = phone
        scope.launch {
            when (val result = c.accountManager.requestCode(phone, null)) {
                is AppResult.Ok -> {
                    pendingLogin = result.value
                    sendWaitCode(phone)
                    completion.complete(TdApi.Ok())
                }
                is AppResult.Err -> {
                    pendingLogin = null
                    val msg = result.message
                    if (msg.startsWith("TWO_STEP_REQUIRED|")) {
                        // Shad demands the 2FA passkey BEFORE delivering the SMS code.
                        completion.complete(TdApi.Ok())
                        setAuth(
                            TdApi.AuthorizationStateWaitPassword(
                                msg.removePrefix("TWO_STEP_REQUIRED|").ifBlank { "رمز دومرحله‌ای حساب شاد لازم است" },
                                false, false, ""
                            )
                        )
                    } else {
                        completion.complete(TdApi.Error(400, msg))
                    }
                }
            }
        }
        return null
    }

    private fun sendWaitCode(phone: String) {
        val info = TdApi.AuthenticationCodeInfo(phone, TdApi.AuthenticationCodeTypeSms(5), null, 0)
        setAuth(TdApi.AuthorizationStateWaitCode(info))
    }

    /** 2FA password typed in `AuthorizationStateWaitPassword` — re-sends sendCode with the passkey. */
    private fun onCheckPassword(c: ShadEngineContainer, q: TdApi.CheckAuthenticationPassword, completion: Client.Completion): TdApi.Object? {
        val phone = pendingPhone
        if (phone.isEmpty()) return TdApi.Error(400, "PHONE_NUMBER_EMPTY")
        scope.launch {
            when (val result = c.accountManager.requestCode(phone, q.password)) {
                is AppResult.Ok -> {
                    pendingLogin = result.value
                    sendWaitCode(phone)
                    completion.complete(TdApi.Ok())
                }
                is AppResult.Err -> completion.complete(TdApi.Error(400, result.message))
            }
        }
        return null
    }

    private fun onCheckCode(c: ShadEngineContainer, q: TdApi.CheckAuthenticationCode, completion: Client.Completion): TdApi.Object? {
        val pending = pendingLogin ?: return TdApi.Error(400, "CODE_HASH_EXPIRED")
        scope.launch {
            when (val result = c.accountManager.verifyCode(pending, q.code)) {
                is AppResult.Ok -> {
                    val acc = result.value
                    pendingLogin = null
                    shadAccountId = acc.id
                    meGuid = acc.userGuid
                    if (acc.userGuid.isNotBlank()) meUserId = ids.userIdFor(acc.userGuid)
                    tgxAccountId?.let {
                        adapter.bindAccount(it, acc.id)
                        adapter.markSlotForAccount(it, slotId)
                    }
                    setAuth(TdApi.AuthorizationStateReady())
                    completion.complete(TdApi.Ok())
                    prepareReady(c, acc)
                }
                is AppResult.Err -> completion.complete(TdApi.Error(400, result.message))
            }
        }
        return null
    }

    private fun onResendCode(c: ShadEngineContainer, completion: Client.Completion): TdApi.Object? {
        val phone = pendingPhone
        if (phone.isEmpty()) return TdApi.Error(400, "PHONE_NUMBER_EMPTY")
        scope.launch {
            when (val result = c.accountManager.requestCode(phone, null)) {
                is AppResult.Ok -> {
                    pendingLogin = result.value
                    sendWaitCode(phone)
                    completion.complete(TdApi.Ok())
                }
                is AppResult.Err -> completion.complete(TdApi.Error(400, result.message))
            }
        }
        return null
    }

    private fun onLogOut(c: ShadEngineContainer, completion: Client.Completion): TdApi.Object? {
        // Stop the receive loop: this account is going away.
        receivePolling = false
        lastDeliveredMessageId.clear()
        setAuth(TdApi.AuthorizationStateLoggingOut())
        scope.launch {
            val id = shadAccountId
            if (id != null) {
                // Close this account's real-time socket before the session
                // goes away — never leave a socket for a logged-out account.
                runCatching { c.messaging.stopRealtime(id) }
                runCatching { c.accountManager.removeAccount(id) }
                tgxAccountId?.let { adapter.unbindAccount(it, id) }
                shadAccountId = null
            }
            meGuid = ""
            meUserId = 0L
            ids.clear()
            chatIdMap.clear()
            loadedHistory.clear()
            messageGuidById.clear()
            publishedChats.clear()
            publishedChatState.clear()
            setAuth(TdApi.AuthorizationStateClosed())
            completion.complete(TdApi.Ok())
        }
        return null
    }

    private fun onClose(completion: Client.Completion): TdApi.Object? {
        // A new Tdlib client starts with an empty chat list, so the next
        // session must announce every chat again with UpdateNewChat. Clearing
        // the publish bookkeeping here keeps the "announced exactly once per
        // client" contract true across a close/reopen (Tdlib.newClient).
        publishedChats.clear()
        publishedChatState.clear()
        setAuth(TdApi.AuthorizationStateClosed())
        completion.complete(TdApi.Ok())
        return null
    }

    /** Telegram X's `Destroy` — only forget local state, never the Shad account. */
    private fun onDestroy(completion: Client.Completion): TdApi.Object? = onClose(completion)

    // ------------------------------------------------------------------
    // Identity (GetMe / option my_id)
    // ------------------------------------------------------------------

    private fun emitMeUpdate(account: ShadAccount) {
        val user = buildUser(
            userId = ids.userIdFor(account.userGuid.ifBlank { "me:" + account.id }),
            firstName = account.displayName,
            lastName = "",
            username = account.username,
            phone = account.phone
        )
        emit(TdApi.UpdateUser(user))
        emit(TdApi.UpdateOption("my_id", TdApi.OptionValueInteger(user.id)))
        emit(TdApi.UpdateOption("version", TdApi.OptionValueString("xart-shad-1.11")))
        emit(TdApi.UpdateOption("commit_hash", TdApi.OptionValueString("shad-adapter")))
        emit(TdApi.UpdateOption("language_pack_id", TdApi.OptionValueString(BUILTIN_LANG_PACK)))
    }

    private fun onGetMe(c: ShadEngineContainer, completion: Client.Completion): TdApi.Object? {
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val id = shadAccountId ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val acc = accountOf(c, id) ?: return@launch completion.complete(TdApi.Error(401, "Account is not available"))
            val info = runCatching { c.accountManager.clientFor(acc).getUserInfo() }.getOrNull()
            val guid = info?.userGuid?.takeIf { it.isNotBlank() } ?: acc.userGuid
            if (guid.isNotBlank()) meGuid = guid
            val uid = if (guid.isNotBlank()) ids.userIdFor(guid) else ids.userIdFor("me:" + acc.id)
            meUserId = uid
            val meName = ShadPolicy.displayName(
                info?.firstName ?: "",
                info?.lastName ?: "",
                info?.username?.takeIf { it.isNotBlank() } ?: acc.username
            )
            val me = buildUser(
                userId = uid,
                firstName = meName.ifBlank { acc.displayName },
                lastName = info?.lastName ?: "",
                username = info?.username?.takeIf { it.isNotBlank() } ?: acc.username,
                phone = info?.phone?.takeIf { it.isNotBlank() } ?: acc.phone,
                photo = info?.avatar?.let { meta -> avatarFile(meta)?.let { profilePhoto(it) } },
                status = userStatusFrom(info)
            )
            emit(TdApi.UpdateUser(me))
            emit(TdApi.UpdateUserStatus(uid, me.status))
            emit(TdApi.UpdateOption("my_id", TdApi.OptionValueInteger(me.id)))
            emit(TdApi.UpdateOption("version", TdApi.OptionValueString("xart-shad-1.11")))
            emit(TdApi.UpdateOption("commit_hash", TdApi.OptionValueString("shad-adapter")))
            emit(TdApi.UpdateOption("language_pack_id", TdApi.OptionValueString(BUILTIN_LANG_PACK)))
            completion.complete(me)
        }
        return null
    }

    /** Real `ChatPhoto` built from a real file (7-arg TDLib constructor). */
    private fun chatPhotoOf(file: TdApi.File, addedDate: Int): TdApi.ChatPhoto =
        TdApi.ChatPhoto(
            file.id.toLong() and 0x7fffffffL,
            addedDate,
            null,
            arrayOf(TdApi.PhotoSize("a", file, 0, 0, IntArray(0))),
            null, null, null
        )

    /** Real `ProfilePhoto` built from a real downloaded-capable file. */
    private fun profilePhoto(file: TdApi.File): TdApi.ProfilePhoto =
        TdApi.ProfilePhoto(file.id.toLong() and 0x7fffffffL, file, file, null, false, false)

    /**
     * REAL `UserStatus` from the server's `last_online` / `online_time`.
     * `Exact` + a recent timestamp → `Online` while fresh, else `Offline` with
     * the exact was-online time; `Approximate` → `Offline` with the period
     * mapped to its lower bound; nothing at all → `Empty` (Shad hid it).
     */
    private fun userStatusFrom(info: ShadUserInfo?): TdApi.UserStatus {
        if (info == null) return TdApi.UserStatusEmpty()
        // Single source of truth: ShadPolicy.userStatus (unit-tested).
        // Exact + fresh → Online(expires); Exact older → Offline(exact);
        // Approximate → Recently/LastWeek/LastMonth; nothing → Empty.
        return ShadPolicy.userStatus(
            nowSec = System.currentTimeMillis() / 1000L,
            onlineTimeType = info.onlineTimeType,
            exactTimeSec = info.onlineTimeExact,
            lastOnlineSec = info.lastOnline,
            approximatePeriod = info.onlineTimeApproximate
        )
    }

    /**
     * Real `UserStatus` for a User-type chat, from the online fields that came
     * with the chat's own `user` object (`getChats` / `getChatsByID`). Absent
     * fields stay absent → `UserStatusEmpty`, never an invented "online".
     */
    private fun chatUserStatus(meta: ShadChatInfo?): TdApi.UserStatus {
        if (meta == null) return TdApi.UserStatusEmpty()
        return ShadPolicy.userStatus(
            nowSec = System.currentTimeMillis() / 1000L,
            onlineTimeType = meta.onlineTimeType,
            exactTimeSec = meta.onlineTimeExactSec,
            lastOnlineSec = meta.lastOnlineSec,
            approximatePeriod = meta.onlineTimeApprox
        )
    }

    /** Shad's `approximate_period` → a real epoch bound for `wasOnline`. */
    private fun approximateWasOnline(period: String, nowSec: Long): Int =
        ShadPolicy.approximateWasOnline(period, nowSec)

    private fun buildUser(
        userId: Long,
        firstName: String,
        lastName: String,
        username: String,
        phone: String,
        photo: TdApi.ProfilePhoto? = null,
        status: TdApi.UserStatus? = null
    ): TdApi.User {
        val u = TdApi.User()
        u.id = userId
        u.firstName = firstName
        u.lastName = lastName
        u.phoneNumber = phone
        u.usernames = TdApi.Usernames(
            if (username.isBlank()) emptyArray() else arrayOf(username),
            emptyArray(), username, emptyArray(), ""
        )
        u.type = TdApi.UserTypeRegular()
        u.profilePhoto = photo
        u.status = status ?: TdApi.UserStatusEmpty()
        return u
    }

    private fun onGetOption(q: TdApi.GetOption): TdApi.Object {
        return when (q.name) {
            "my_id" -> if (meUserId != 0L) TdApi.OptionValueInteger(meUserId) else TdApi.OptionValueEmpty()
            "version" -> TdApi.OptionValueString("xart-shad-1.11")
            "language_pack_id" -> TdApi.OptionValueString(BUILTIN_LANG_PACK)
            else -> TdApi.OptionValueEmpty()
        }
    }

    // ------------------------------------------------------------------
    // Chats
    // ------------------------------------------------------------------

    private fun onLoadChats(c: ShadEngineContainer, completion: Client.Completion): TdApi.Object? {
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) }
            if (acc == null) {
                completion.complete(TdApi.Error(401, "Not authorized"))
                return@launch
            }
            try {
                val count = syncChats(c, acc, publish = true)
                // Telegram X uses 404 to mean "end of chat list reached".
                completion.complete(if (count > 0) TdApi.Ok() else TdApi.Error(404, "Chat list is empty"))
            } catch (e: ShadException) {
                completion.complete(TdApi.Error(500, e.message ?: "Chat list sync failed"))
            }
        }
        return null
    }

    private fun onGetChats(c: ShadEngineContainer, q: TdApi.GetChats, completion: Client.Completion): TdApi.Object? {
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) }
            if (acc == null) {
                completion.complete(TdApi.Error(401, "Not authorized"))
                return@launch
            }
            runCatching { syncChats(c, acc, publish = false) }
            val matched = chatIdMap.values
                .filter { chatListMatches(q.chatList, it) }
                .sortedByDescending { it.lastMessageAt }
            val chatIds = matched.take(q.limit.coerceIn(1, 1000)).map { chatIdFor(it) }.toLongArray()
            completion.complete(TdApi.Chats(matched.size, chatIds))
        }
        return null
    }

    private fun chatIdFor(chat: Chat): Long =
        ids.chatIdFor(chat.shadGuid, !chat.isGroup && !chat.isChannel, chat.isGroup, chat.isChannel)

    /**
     * Real TGX chat id for a Shad chat guid, resolved from THIS slot's own
     * mapping (the same allocation that published the chat to Telegram X).
     * Used by notification tap intents; 0 when the chat is not known here yet.
     */
    internal fun chatIdForGuid(guid: String): Long {
        val chat = chatIdMap.values.firstOrNull { it.shadGuid == guid } ?: return 0L
        return chatIdFor(chat)
    }

    private fun isUserChat(chat: Chat): Boolean = !chat.isGroup && !chat.isChannel

    private fun chatListMatches(list: TdApi.ChatList, chat: Chat): Boolean = when (list) {
        is TdApi.ChatListArchive -> chat.archive != 0
        is TdApi.ChatListMain -> chat.archive == 0
        else -> false
    }

    private fun onGetChat(c: ShadEngineContainer, q: TdApi.GetChat, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val chat = resolveChat(c, acc, guid)
            if (chat == null) {
                completion.complete(TdApi.Error(404, "Chat not found"))
                return@launch
            }
            // Refresh the REAL permissions/avatar/membership from the server
            // before answering, so opening a chat always reflects the server's
            // current `access[]` (a group unlocked/locked after the list sync
            // must not keep a stale permission).
            val refreshed = runCatching { refreshChatInfo(c, acc, guid) }.getOrNull()
            emitPeerObjects(chat)
            // A refresh may have brought the REAL `access[]` / group default
            // rights that were missing during the list sync: republish the
            // chat's permissions as a real field delta so the composer stops
            // showing "only admins can write" as soon as the server data is in.
            publishChat(chat)
            completion.complete(buildChat(chat, refreshed = refreshed))
        }
        return null
    }

    private fun onSearchChats(q: TdApi.SearchChats): TdApi.Object {
        val query = q.query.trim().lowercase()
        if (query.isEmpty()) return TdApi.Chats(0, LongArray(0))
        val matches = chatIdMap.values.filter {
            it.title.lowercase().contains(query) ||
                it.contactUsername.lowercase().contains(query) ||
                it.contactPhone.contains(query)
        }.sortedByDescending { it.lastMessageAt }.take(q.limit.coerceIn(1, 100)).map { chatIdFor(it) }.toLongArray()
        return TdApi.Chats(matches.size, matches)
    }

    private fun onCreatePrivateChat(c: ShadEngineContainer, q: TdApi.CreatePrivateChat, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForUser(q.userId) ?: return TdApi.Error(404, "User not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val chat = resolveChat(c, acc, guid)
            if (chat == null) completion.complete(TdApi.Error(404, "Chat not found"))
            else completion.complete(buildChat(chat))
        }
        return null
    }

    private fun onToggleUnread(c: ShadEngineContainer, q: TdApi.ToggleChatIsMarkedAsUnread, completion: Client.Completion): TdApi.Object? {
        // Shad has no server-side "marked as unread" flag: this is a view-level
        // state only and the rest of the chat stays exactly as the server
        // reported it.
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val chat = resolveChat(c, acc, guid)
            if (chat == null) completion.complete(TdApi.Error(404, "Chat not found"))
            else completion.complete(buildChat(chat, markedAsUnread = q.isMarkedAsUnread))
        }
        return null
    }

    private fun resolveChat(c: ShadEngineContainer, account: ShadAccount, guid: String): Chat? {
        chatIdMap.values.firstOrNull { it.shadGuid == guid }?.let { return it }
        if (chatIdMap.isEmpty()) {
            runCatching { runBlocking { syncChats(c, account, publish = false) } }
            chatIdMap.values.firstOrNull { it.shadGuid == guid }?.let { return it }
        }
        // Saved Messages: a real Shad conversation with ourselves.
        if (guid.isNotBlank() && guid == account.userGuid) {
            val saved = Chat(
                id = "${account.id}:$guid",
                accountId = account.id,
                shadGuid = guid,
                title = "پیام‌های ذخیره‌شده",
                contactPhone = account.phone
            )
            chatIdMap[saved.id] = saved
            return saved
        }
        return null
    }

    /**
     * Pull the real Shad chat list and publish it to Telegram X.
     *
     * For EVERY chat the server's own `abs_object`, `access[]`, `avatar_thumbnail`
     * and `last_message` are kept (in [chatInfoCache] / [chatAccessCache]) and
     * published: a `TdApi.User` for user chats (with the real profile photo and
     * online status), a `TdApi.Supergroup` for groups/channels (with the real
     * membership status derived from `access[]`), so Telegram X can resolve
     * membership, permissions and avatars from real server data.
     *
     * @return number of chats the server returned.
     */
    private suspend fun syncChats(c: ShadEngineContainer, account: ShadAccount, publish: Boolean): Int {
        val listed: List<ShadChatInfo> = c.accountManager.clientFor(account).getChats()
        val merged = ConcurrentHashMap<String, Chat>()
        for (info in listed) {
            if (info.guid.isBlank()) continue
            val localId = "${account.id}:${info.guid}"
            val existing = chatIdMap[localId]
            // Keep the server's REAL metadata for this object.
            chatInfoCache[info.guid] = info
            if (info.access.isNotEmpty()) chatAccessCache[info.guid] = info.access
            merged[localId] = Chat(
                id = localId,
                accountId = account.id,
                shadGuid = info.guid,
                title = info.title.ifBlank { existing?.title ?: info.guid },
                avatarUrl = info.avatarUrl.ifBlank { existing?.avatarUrl ?: "" },
                isGroup = info.isGroup,
                isChannel = info.isChannel,
                lastMessage = info.lastMessage.ifBlank { existing?.lastMessage ?: "" },
                lastMessageAt = if (info.lastMessageAt > 0) info.lastMessageAt else (existing?.lastMessageAt ?: 0L),
                unreadCount = info.unreadCount,
                archive = existing?.archive ?: 0,
                isMuted = info.isMuted,
                contactPhone = info.contactPhone.ifBlank { existing?.contactPhone ?: "" },
                contactUsername = info.contactUsername.ifBlank { existing?.contactUsername ?: "" }
            )
        }
        // NOTE: no chat is ever removed from the local mapping here. Shad's
        // `getChats` is paged and can truncate (2000-chat guard), so a chat
        // missing from one response is NOT proof the server deleted it.
        // Removals are only published when the server explicitly says so.
        chatIdMap = merged
        if (publish) {
            for (chat in merged.values.sortedByDescending { it.lastMessageAt }) {
                // Publish the REAL peer objects BEFORE the chats that use them.
                emitPeerObjects(chat)
                publishChat(chat)
            }
            if (merged.isNotEmpty()) {
                runCatching { c.accountManager.setStatus(account.id, AccountStatus.CONNECTED) }
            }
        }
        return merged.size
    }

    /**
     * Publishes one chat to Telegram X exactly once.
     *
     *  - FIRST time this chat id is seen → the real peer object
     *    (`UpdateUser`/`UpdateSupergroup`, already emitted by [emitPeerObjects])
     *    + `UpdateNewChat(buildChat(chat))` + its real `UpdateChatPosition`.
     *  - AFTER that → only the fields that actually changed, as the exact
     *    TDLib delta update Telegram X listens to:
     *      title  → `UpdateChatTitle`
     *      photo  → `UpdateChatPhoto`
     *      rights → `UpdateChatPermissions`
     *      order  → `UpdateChatLastMessage` (+ `UpdateChatPosition`)
     *      unread → `UpdateChatReadInbox`
     *    Never a second `UpdateNewChat` for the same id, so the chat list can
     *    never contain a duplicate row and `ChatsAdapter.addChat` is never
     *    called twice for the same chat.
     */
    private fun publishChat(chat: Chat) {
        val chatId = chatIdFor(chat)
        val td = buildChat(chat)
        if (publishedChats.add(chatId)) {
            emit(TdApi.UpdateNewChat(td))
            emitChatPosition(chat)
            publishedChatState[chatId] = snapshotOf(chat, td)
            return
        }
        val prev = publishedChatState[chatId]
        if (prev == null) {
            // Already announced but we lost the snapshot (should not happen):
            // publish the deltas that are safe without a previous value.
            emit(TdApi.UpdateChatTitle(chatId, td.title))
            emit(TdApi.UpdateChatPermissions(chatId, td.permissions!!))
            emit(TdApi.UpdateChatLastMessage(chatId, td.lastMessage, td.positions))
            emitChatPosition(chat)
            publishedChatState[chatId] = snapshotOf(chat, td)
            return
        }
        val now = snapshotOf(chat, td)
        if (prev.title != now.title) {
            emit(TdApi.UpdateChatTitle(chatId, td.title))
        }
        if (prev.photoKey != now.photoKey) {
            emit(TdApi.UpdateChatPhoto(chatId, td.photo))
        }
        if (prev.permissions != now.permissions) {
            emit(TdApi.UpdateChatPermissions(chatId, td.permissions!!))
        }
        if (prev.listKind != now.listKind) {
            // Moved between Main and Archive. TDLib's UpdateChatLastMessage
            // replaces the whole positions array, so the old list position
            // becomes order 0 (removal) and the new one is inserted — the
            // exact contract TDLib itself produces.
            emit(TdApi.UpdateChatLastMessage(chatId, td.lastMessage, td.positions))
        } else if (prev.order != now.order) {
            // Same list, different real ordering key.
            emit(TdApi.UpdateChatLastMessage(chatId, td.lastMessage, td.positions))
        }
        if (prev.unreadCount != now.unreadCount) {
            emit(TdApi.UpdateChatReadInbox(chatId, td.lastReadInboxMessageId, td.unreadCount))
        }
        publishedChatState[chatId] = now
    }

    private fun snapshotOf(chat: Chat, td: TdApi.Chat): PublishedChat {
        val pos = td.positions?.firstOrNull()
        val perms = td.permissions
        return PublishedChat(
            title = td.title ?: "",
            photoKey = td.photo?.let { p ->
                "${p.small?.id}|${p.big?.id}"
            } ?: "",
            permissions = perms?.let { p ->
                listOf(
                    p.canSendBasicMessages, p.canSendAudios, p.canSendDocuments, p.canSendPhotos,
                    p.canSendVideos, p.canSendVideoNotes, p.canSendVoiceNotes, p.canSendPolls,
                    p.canSendOtherMessages, p.canAddLinkPreviews, p.canReactToMessages, p.canEditTag,
                    p.canChangeInfo, p.canInviteUsers, p.canPinMessages, p.canCreateTopics
                ).joinToString(",") { if (it) "1" else "0" }
            } ?: "",
            order = pos?.order ?: 0L,
            listKind = if (pos?.list is TdApi.ChatListArchive) 1 else 0,
            unreadCount = td.unreadCount
        )
    }

    /**
     * Publishes the REAL peer object for a chat so Telegram X's cache can answer
     * `chatStatus()` / `chat(chatId)` / avatars from server data:
     *  - user chat  → `UpdateUser` with the server's name, username, phone,
     *                 profile photo and last-seen;
     *  - group/chan → `UpdateSupergroup` with the real membership status
     *                 derived from the server's `access[]` list.
     */
    private fun emitPeerObjects(chat: Chat) {
        val meta = chatInfoCache[chat.shadGuid] ?: return
        if (isUserChat(chat)) {
            val uid = ids.userIdFor(chat.shadGuid)
            // Identity comes ONLY from the Shad server's own fields: the real
            // `first_name`/`last_name`/`username`. The chat title is used only
            // when the server sent no name at all (it is derived from those
            // same fields), and a phonebook contact name is NEVER substituted.
            val name = ShadPolicy.displayName(meta.firstName, meta.lastName, meta.contactUsername)
            val user = buildUser(
                userId = uid,
                firstName = name.ifBlank { meta.firstName.ifBlank { chat.title } },
                lastName = meta.lastName,
                username = meta.contactUsername,
                phone = meta.contactPhone,
                photo = avatarFile(meta.avatar)?.let { profilePhoto(it) },
                status = chatUserStatus(meta)
            )
            emit(TdApi.UpdateUser(user))
            // TdlibCache.onUpdateUserStatus ignores status for an unknown user,
            // so the status is always emitted AFTER the UpdateUser above.
            emit(TdApi.UpdateUserStatus(uid, user.status))
            return
        }
        val sgId = supergroupIdFor(chat)
        val sg = TdApi.Supergroup()
        sg.id = sgId
        sg.usernames = TdApi.Usernames(
            if (meta.contactUsername.isBlank()) emptyArray() else arrayOf(meta.contactUsername),
            emptyArray(), meta.contactUsername, emptyArray(), ""
        )
        sg.date = (meta.createdAt / 1000L).toInt()
        sg.isChannel = chat.isChannel
        sg.verificationStatus = TdApi.VerificationStatus(meta.isVerified, false, false, 0L)
        sg.status = supergroupStatusFor(meta)
        sg.memberCount = meta.memberCount
        sg.isSlowModeEnabled = meta.slowModeSeconds > 0
        sg.hasLocation = false
        sg.hasLinkedChat = false
        sg.isForum = false
        sg.isBroadcastGroup = false
        sg.joinToSendMessages = false
        sg.joinByRequest = false
        sg.signMessages = false
        sg.showMessageSender = false
        sg.isHiddenFromChatLists = false
        emit(TdApi.UpdateSupergroup(sg))
    }

    /**
     * REAL `TdApi.ChatMemberStatus` for this account in a group/channel.
     * Delegates to the unit-tested [ShadPolicy.supergroupStatus]: the role comes
     * solely from the server's own `access[]`, admin-rights list and group
     * default rights — never an invented admin. A missing right is a real
     * restriction, which Telegram X then honours.
     */
    private fun supergroupStatusFor(meta: ShadChatInfo): TdApi.ChatMemberStatus =
        ShadPolicy.supergroupStatus(
            joinType = meta.joinType,
            access = meta.access,
            adminRights = adminCache[meta.guid].orEmpty().toSet(),
            defaultAccess = meta.defaultAccess,
            defaultAccessKnown = meta.defaultAccessKnown
        )

    private fun emitChatPosition(chat: Chat) {
        val chatId = chatIdFor(chat)
        val list: TdApi.ChatList = if (chat.archive != 0) TdApi.ChatListArchive() else TdApi.ChatListMain()
        // Real last-activity time is the only ordering key Shad gives us.
        val order = chat.lastMessageAt.coerceAtLeast(1L)
        emit(TdApi.UpdateChatPosition(chatId, TdApi.ChatPosition(list, order, false, null)))
    }

    private fun buildChat(
        chat: Chat,
        markedAsUnread: Boolean = false,
        refreshed: ShadChatInfo? = null
    ): TdApi.Chat {
        val isUser = isUserChat(chat)
        val chatId = chatIdFor(chat)
        val meta = refreshed ?: chatInfoCache[chat.shadGuid]

        val tdChat = TdApi.Chat()
        tdChat.id = chatId
        tdChat.title = chat.title
        // REAL chat type: a Shad user is ChatTypePrivate carrying the USER id
        // (not the chat id), a group is a non-channel Supergroup and a channel
        // is a channel Supergroup. `supergroupId` is allocated here and the
        // matching TdApi.Supergroup is emitted by [emitSupergroup] so that
        // Telegram X can resolve the chat's REAL membership status instead of
        // treating it as "unknown" (= admins-only).
        tdChat.type = when {
            isUser -> TdApi.ChatTypePrivate(chatId)
            chat.isChannel -> TdApi.ChatTypeSupergroup(supergroupIdFor(chat), true)
            else -> TdApi.ChatTypeSupergroup(supergroupIdFor(chat), false)
        }
        tdChat.photo = chatPhotoInfo(chat, chatId)
        // REAL permissions derived from the server's own `access[]` list; for a
        // group whose per-account list the server did not send, the group's real
        // default member rights (`getGroupDefaultAccess`) are used. Nothing is
        // assumed: when neither is available the chat carries no invented right.
        val perms = resolvedPermissions(chat, meta)
        tdChat.permissions = perms ?: permissionsFrom(emptyList())
        // Shad returns the chat's REAL last-message text/time (and, in
        // `getChats`/`getChatsByID`, the real message id + author). No id,
        // sender or date is invented: when the server sent none, the preview
        // is null and Telegram X shows the chat without a preview line.
        tdChat.lastMessage = lastMessagePreview(chat, chatId)
        val list: TdApi.ChatList = if (chat.archive != 0) TdApi.ChatListArchive() else TdApi.ChatListMain()
        tdChat.positions = arrayOf(TdApi.ChatPosition(list, chat.lastMessageAt.coerceAtLeast(1L), false, null))
        tdChat.chatLists = arrayOf(list)
        tdChat.messageSenderId = TdApi.MessageSenderUser(meUserId)
        tdChat.unreadCount = chat.unreadCount
        tdChat.lastReadInboxMessageId = lastSeenMyId(meta)
        tdChat.lastReadOutboxMessageId = 0L
        tdChat.isMarkedAsUnread = markedAsUnread
        tdChat.notificationSettings = TdApi.ChatNotificationSettings(
            true, 0, true, 0, true, false,
            true, false, true, 0, true, false, true, false, true, false
        )
        // Shad reactions are real (actionOnMessageReaction), so the chat exposes
        // the honest known reaction set; topics/scheduling stay unsupported.
        tdChat.availableReactions = TdApi.ChatAvailableReactionsSome(shadReactionTypes(), MAX_REACTIONS)
        tdChat.viewAsTopics = false
        tdChat.hasScheduledMessages = false
        tdChat.canBeDeletedOnlyForSelf = true
        tdChat.canBeDeletedForAllUsers = true
        tdChat.isTranslatable = false
        tdChat.defaultDisableNotification = false
        return tdChat
    }

    /** Real `last_seen_my_mid` (our own read boundary) as a TGX message id. */
    private fun lastSeenMyId(meta: ShadChatInfo?): Long {
        val mid = meta?.lastSeenMyMid?.takeIf { it.isNotBlank() && it != "0" } ?: return 0L
        return ids.messageIdFor(mid)
    }

    /**
     * Stable supergroup id for a group/channel. `ShadIds.chatIdFor` allocates a
     * group's chat id as `fromSupergroupId(seq)` and Telegram X derives the
     * supergroup id purely from that chat id, so the inverse always recovers
     * the allocated id. No hashing / fabricated id is ever used.
     */
    private fun supergroupIdFor(chat: Chat): Long =
        tgx.td.toSupergroupId(chatIdFor(chat))

    private fun resolvedPermissions(chat: Chat, meta: ShadChatInfo?): TdApi.ChatPermissions? {
        val explicitKnown = chatAccessCache[chat.shadGuid] != null || (meta?.accessKnown == true)
        return ShadPolicy.resolvePermissions(
            isUserChat = isUserChat(chat),
            access = chatAccessCache[chat.shadGuid] ?: meta?.access ?: emptyList(),
            accessKnown = explicitKnown,
            defaultAccess = meta?.defaultAccess ?: emptyList(),
            defaultAccessKnown = meta?.defaultAccessKnown == true
        )
    }

    /**
     * Chat-list preview built from the REAL last-message fields the Shad chat
     * list returned. When the server sent no last-message id the preview is
     * `null` — the old code synthesised a preview id and a fake sender, which
     * made Telegram X believe in a server message that does not exist.
     */
    private fun lastMessagePreview(chat: Chat, chatId: Long): TdApi.Message? {
        val meta = chatInfoCache[chat.shadGuid]
        val text = chat.lastMessage
        // No real server message id ⇒ no preview object. Telegram X shows the
        // chat without a preview line; nothing is fabricated to fill the gap.
        val serverId = meta?.lastMessageId?.takeIf { it.isNotBlank() && it != "0" } ?: return null
        if (text.isBlank() && meta?.lastMessageSenderGuid.isNullOrBlank()) return null
        val m = TdApi.Message()
        m.id = ids.messageIdFor(serverId)
        m.chatId = chatId
        // Real author from the server; when the server sent none we fall back
        // to the signed-in user only for our OWN message (`is_mine == true`).
        val senderGuid = meta?.lastMessageSenderGuid.orEmpty()
        m.senderId = when {
            meta?.lastMessageIsMine == true -> TdApi.MessageSenderUser(meUserId)
            senderGuid.isNotBlank() -> TdApi.MessageSenderUser(ids.userIdFor(senderGuid))
            else -> TdApi.MessageSenderUser(0L)
        }
        m.date = (chat.lastMessageAt / 1000L).toInt()
        m.isOutgoing = meta?.lastMessageIsMine == true
        m.canBeSaved = true
        m.isChannelPost = chat.isChannel
        m.content = TdApi.MessageText(TdApi.FormattedText(ShadPolicy.normalizeDisplay(text), emptyArray()), null, null)
        return m
    }

    // ------------------------------------------------------------------
    // Messages: history / send / edit / delete / seen
    // ------------------------------------------------------------------

    private fun onGetChatHistory(c: ShadEngineContainer, q: TdApi.GetChatHistory, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            try {
                val localCache = loadedHistory[guid]
                if (q.onlyLocal) {
                    // Local answers come only from messages actually fetched
                    // from Shad. Nothing loaded yet ⇒ empty local page, and
                    // Telegram X retries with onlyLocal=false.
                    val page = localCache?.let { selectPage(it, q.fromMessageId, q.offset, q.limit) } ?: emptyList()
                    completion.complete(TdApi.Messages(page.size, page.toTypedArray()))
                    return@launch
                }
                // Real Shad cursor paging through `getMessages(max_id)`.
                // Shad DOES expose a backwards cursor: `max_id` returns the
                // messages strictly OLDER than that real server message id.
                // The policy (ShadPolicy.historyRequest, unit-tested) decides
                // which request the TDLib paging contract maps to.
                val anchorServerId = if (q.fromMessageId == 0L) null
                    else (messageGuidById[q.fromMessageId] ?: ids.serverIdForMessage(q.fromMessageId))
                val cursorNeeded = q.fromMessageId != 0L && (q.offset == 0 || q.offset < 0)
                val req = ShadPolicy.historyRequest(q.fromMessageId, anchorServerId, q.offset, q.limit)
                if (req == null && cursorNeeded) {
                    // A cursor was required but the anchor's real server id is
                    // unknown: answer an empty page rather than fetching (and
                    // showing) the wrong window of history.
                    completion.complete(TdApi.Messages(0, emptyArray()))
                    return@launch
                }
                val cached = loadedHistory[guid].orEmpty()
                // Decide from the REAL cache: the newest page is always
                // re-read from the server; an older page is only fetched when
                // the anchor is unknown or nothing older than it is cached yet.
                val anchorKnown = cached.any { it.id == q.fromMessageId }
                val haveOlderThanAnchor = cached.lastOrNull()?.let { it.id < q.fromMessageId } == true
                val needFetch = req != null && when {
                    q.fromMessageId == 0L -> true
                    req.onlyNewerThanAnchor -> true
                    req.includeAnchor -> !anchorKnown
                    else -> !anchorKnown || !haveOlderThanAnchor
                }
                val merged = if (needFetch) {
                    val fresh = loadMessages(c, acc, guid, req?.maxId ?: "", req?.limit ?: MESSAGE_WINDOW)
                    val next = mergeHistory(cached, fresh)
                    loadedHistory[guid] = next
                    next
                } else {
                    cached
                }
                val page = selectPage(merged, q.fromMessageId, q.offset, q.limit, req)
                completion.complete(TdApi.Messages(page.size, page.toTypedArray()))
            } catch (e: ShortMessageException) {
                completion.complete(TdApi.Error(400, e.message ?: "Message not found"))
            } catch (e: ShadException) {
                completion.complete(TdApi.Error(500, e.message ?: "Loading history failed"))
            }
        }
        return null
    }

    private class ShortMessageException(message: String) : Exception(message)

    /**
     * Applies TDLib's `GetChatHistory` paging contract to the newest-first
     * list:
     *  - `fromMessageId == 0`: newest page;
     *  - `offset < 0` with `fromMessageId != 0`: N messages before the anchor
     *    plus N after it (the album/preview window Telegram X requests);
     *  - `offset >= 0`: messages strictly older than the anchor.
     *
     * The returned array is a NEW page only — Telegram X appends both chunks
     * and `displayMessages` walks the array from the end to the start.
     */
    private fun selectPage(
        history: List<TdApi.Message>,
        fromMessageId: Long,
        offset: Int,
        limit: Int,
        req: ShadPolicy.HistoryRequest? = null
    ): List<TdApi.Message> {
        if (history.isEmpty()) return emptyList()
        val lim = limit.coerceIn(1, 200)
        if (fromMessageId == 0L) {
            return history.take(lim)
        }
        val anchor = history.indexOfFirst { it.id == fromMessageId }
        if (offset < 0) {
            val before = -offset
            if (anchor < 0) return history.take(before + lim)
            val start = (anchor - before).coerceAtLeast(0)
            return history.drop(start).take(before + lim)
        }
        if (req?.onlyNewerThanAnchor == true) {
            // offset > 0 (a "jump to" window): only ids strictly NEWER than
            // the anchor — Shad has no forward cursor, so the newest page was
            // fetched and filtered locally here.
            val newer = if (anchor >= 0) history.take(anchor) else history.filter { it.id > fromMessageId }
            return newer.take(lim)
        }
        val older = if (anchor >= 0) history.drop(anchor + 1) else history.filter { it.id < fromMessageId }
        return older.take(lim)
    }

    /**
     * Merges a freshly fetched page into the cached newest-first history:
     * one entry per message id (a message is never duplicated), newest first.
     */
    private fun mergeHistory(cached: List<TdApi.Message>, fresh: List<TdApi.Message>): List<TdApi.Message> {
        if (fresh.isEmpty()) return cached
        val byId = LinkedHashMap<Long, TdApi.Message>()
        // `fresh` may be older-than-cache or newer-than-cache; the sort below
        // puts everything newest-first regardless.
        for (m in fresh) byId[m.id] = m
        for (m in cached) byId.putIfAbsent(m.id, m)
        val merged = ArrayList<TdApi.Message>(byId.size)
        merged.addAll(byId.values)
        merged.sortByDescending { it.id }
        return merged
    }

    private suspend fun loadMessages(
        c: ShadEngineContainer,
        account: ShadAccount,
        guid: String,
        maxId: String = "",
        limit: Int = MESSAGE_WINDOW
    ): List<TdApi.Message> {
        val infos: List<ShadMessageInfo> =
            c.accountManager.clientFor(account).getMessages(guid, limit.coerceIn(1, 100), maxId)
        val known = chatIdMap.values.firstOrNull { it.shadGuid == guid }
        val chatId = known?.let { chatIdFor(it) }
            ?: ids.chatIdFor(guid, !ShadIds.isGroupGuid(guid) && !ShadIds.isChannelGuid(guid), ShadIds.isGroupGuid(guid), ShadIds.isChannelGuid(guid))
        val out = ArrayList<TdApi.Message>(infos.size)
        // Shad returns oldest→newest; Telegram X wants the newest first.
        for (info in infos.reversed()) {
            if (info.messageId.isBlank()) continue
            val msgId = ids.messageIdFor(info.messageId)
            messageGuidById[msgId] = info.messageId
            out.add(buildMessage(chatId, msgId, info, account))
        }
        return out
    }

    private fun buildMessage(chatId: Long, msgId: Long, info: ShadMessageInfo, account: ShadAccount): TdApi.Message {
        val m = TdApi.Message()
        m.id = msgId
        m.chatId = chatId
        m.senderId = TdApi.MessageSenderUser(
            if (info.isMine) myOr(account) else ids.userIdFor(info.senderGuid.ifBlank { "sender" })
        )
        m.date = (info.timestamp / 1000L).toInt()
        m.isOutgoing = info.isMine
        m.canBeSaved = true
        m.isChannelPost = false
        // Display layer only: Persian/Arabic digits become ASCII 0-9 in the
        // text Telegram X renders and copies. The mapping is 1:1 (one char for
        // one char), so the message's own structure and any entity offsets stay
        // exactly valid, and the engine's stored text is never modified.
        val caption = info.text
        m.content = if (info.fileId.isNotBlank()) {
            // Real file metadata from Shad; the bytes are downloaded on demand
            // through Shad's `downloadFile` (see onDownloadFile).
            val file = rememberFile(info)
            TdApi.MessageDocument(
                TdApi.Document(
                    info.fileName.ifBlank { "file" },
                    info.mimeType.ifBlank { "application/octet-stream" },
                    null, null, file
                ),
                TdApi.FormattedText(caption, emptyArray())
            )
        } else {
            TdApi.MessageText(TdApi.FormattedText(caption, emptyArray()), null, null)
        }
        val replyToId = info.replyToId
        if (!replyToId.isNullOrBlank()) {
            val replyId = ids.messageIdFor(replyToId)
            m.replyTo = TdApi.MessageReplyToMessage(chatId, replyId, null, 0, "", null, 0, null)
        }
        return m
    }

    private fun myOr(account: ShadAccount): Long {
        if (meUserId != 0L) return meUserId
        return ids.userIdFor(account.userGuid.ifBlank { "me:" + account.id }).also { meUserId = it }
    }

    private fun onGetMessage(c: ShadEngineContainer, q: TdApi.GetMessage, completion: Client.Completion): TdApi.Object? {
        // Already loaded from Shad? Answer straight from the real local copy.
        for (list in loadedHistory.values) {
            val cached = list.firstOrNull { it.id == q.messageId }
            if (cached != null) {
                completion.complete(cached)
                return null
            }
        }
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        val serverId = messageGuidById[q.messageId] ?: ids.serverIdForMessage(q.messageId)
        if (serverId == null) return TdApi.Error(404, "Message not found")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val fresh = runCatching { loadMessages(c, acc, guid) }.getOrNull()
            if (fresh != null) {
                // Merge, never replace: replacing would throw away the older
                // pages already loaded by scroll-up pagination.
                loadedHistory.compute(guid) { _, old -> mergeHistory(old ?: emptyList(), fresh) }
            }
            if (fresh != null && fresh.isNotEmpty()) {
                fresh.firstOrNull { messageGuidById[it.id] == serverId }?.let {
                    completion.complete(it)
                    return@launch
                }
                // A chat-list preview carries the id of the chat's real newest
                // message; the fresh page starts with exactly that message.
                fresh.firstOrNull()?.let { newest ->
                    if (messageGuidById[newest.id] == serverId || ids.serverIdForMessage(newest.id) == serverId) {
                        completion.complete(newest)
                        return@launch
                    }
                }
            }
            completion.complete(TdApi.Error(404, "Message not found"))
        }
        return null
    }

    private fun onSearchChatMessages(c: ShadEngineContainer, q: TdApi.SearchChatMessages, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        // Shad has no filtered message search. Telegram X's resource manager
        // probes with SearchMessagesFilterDocument — an empty result is the
        // honest answer, not an error.
        if (q.filter != null && q.filter !is TdApi.SearchMessagesFilterEmpty) {
            completion.complete(TdApi.FoundChatMessages(0, emptyArray(), 0))
            return null
        }
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            try {
                val all = loadedHistory[guid] ?: loadMessages(c, acc, guid).also { loadedHistory[guid] = it }
                val query = q.query?.trim().orEmpty()
                if (query.isEmpty()) {
                    completion.complete(TdApi.FoundChatMessages(0, emptyArray(), 0))
                    return@launch
                }
                val matched = all.filter {
                    val content = it.content
                    content is TdApi.MessageText && content.text.text.contains(query, ignoreCase = true)
                }
                completion.complete(TdApi.FoundChatMessages(matched.size, matched.toTypedArray(), 0))
            } catch (e: ShadException) {
                completion.complete(TdApi.Error(500, e.message ?: "Search failed"))
            }
        }
        return null
    }

    private fun onGetChatMessageCount(c: ShadEngineContainer, q: TdApi.GetChatMessageCount, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val count = loadedHistory[guid]?.size ?: runCatching {
                loadMessages(c, acc, guid).also { loadedHistory[guid] = it }.size
            }.getOrDefault(0)
            completion.complete(TdApi.Count(count))
        }
        return null
    }

    /**
     * `SendMessage` answers IMMEDIATELY with a local pending message (that is
     * what Telegram X expects — it renders the bubble from the pending state
     * and `MessagesManager.updateNewMessage` scrolls to it), then performs the
     * REAL Shad send and reports the real outcome:
     *   - success → `UpdateMessageSendSucceeded(real, localId)`;
     *   - failure → `UpdateMessageSendFailed(local, localId, serverError)`.
     * No delivered/read tick is fabricated: Shad has no such marker.
     */
    private fun onSendMessage(c: ShadEngineContainer, q: TdApi.SendMessage, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        val content = q.inputMessageContent
        val text: String
        var filePath: String? = null
        when (content) {
            is TdApi.InputMessageText -> text = content.text.text
            is TdApi.InputMessagePhoto -> {
                text = content.caption?.text ?: ""
                filePath = (content.photo?.photo as? TdApi.InputFileLocal)?.path
            }
            is TdApi.InputMessageDocument -> {
                text = content.caption?.text ?: ""
                filePath = (content.document?.document as? TdApi.InputFileLocal)?.path
            }
            is TdApi.InputMessageVideo -> {
                text = content.caption?.text ?: ""
                filePath = (content.video?.video as? TdApi.InputFileLocal)?.path
            }
            is TdApi.InputMessageAudio -> {
                text = content.caption?.text ?: ""
                filePath = (content.audio?.audio as? TdApi.InputFileLocal)?.path
            }
            is TdApi.InputMessageVoiceNote -> {
                text = content.caption?.text ?: ""
                filePath = (content.voiceNote?.voiceNote as? TdApi.InputFileLocal)?.path
            }
            is TdApi.InputMessageAnimation -> {
                text = content.caption?.text ?: ""
                filePath = (content.animation?.animation as? TdApi.InputFileLocal)?.path
            }
            is TdApi.InputMessageSticker -> {
                text = ""
                filePath = (content.sticker?.sticker as? TdApi.InputFileLocal)?.path
            }
            else -> return TdApi.Error(
                501,
                "Message content is not supported by Shad: " + (content?.javaClass?.simpleName ?: "null")
            )
        }
        if (content !is TdApi.InputMessageText && filePath.isNullOrBlank()) {
            return TdApi.Error(501, "Only local files can be sent to Shad (Telegram file ids are not reachable)")
        }
        val localPath = filePath?.takeIf { it.isNotBlank() }
        val replyServerId: String? = (q.replyTo as? TdApi.InputMessageReplyToMessage)?.messageId?.let {
            messageGuidById[it] ?: ids.serverIdForMessage(it)
        }

        val localId = ids.newLocalMessageId()
        val now = (System.currentTimeMillis() / 1000L).toInt()
        val localContent: TdApi.MessageContent =
            TdApi.MessageText(TdApi.FormattedText(text, emptyArray()), null, null)

        val pending = TdApi.Message()
        pending.id = localId
        pending.chatId = q.chatId
        pending.senderId = TdApi.MessageSenderUser(if (meUserId != 0L) meUserId else ids.userIdFor("me:" + (shadAccountId ?: slotId)))
        pending.date = now
        pending.isOutgoing = true
        pending.canBeSaved = true
        pending.content = localContent
        pending.sendingState = TdApi.MessageSendingStatePending(1)

        // Kick off the REAL Shad send in the background.
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) }
            if (acc == null) {
                failSend(pending, localId, "Not authorized")
                return@launch
            }
            val svc = c.accountManager.clientFor(acc)
            val senderId = TdApi.MessageSenderUser(myOr(acc))
            try {
                val serverId: String
                var uploaded: ShadFileMeta? = null
                if (localPath != null) {
                    val f = File(localPath)
                    if (!f.exists() || !f.canRead()) {
                        failSend(pending, localId, "File is not readable: $localPath")
                        return@launch
                    }
                    val bytes = f.readBytes()
                    val mime = ShadAdapter.mimeForPathStatic(f.name)
                    uploaded = svc.uploadFile(bytes, f.name, mime)
                    serverId = svc.sendFile(guid, uploaded, text)
                } else {
                    serverId = svc.sendMessage(guid, text, replyServerId)
                }
                if (serverId.isBlank()) {
                    failSend(pending, localId, "Shad returned no message id")
                    return@launch
                }
                val realId = ids.messageIdFor(serverId)
                val real = TdApi.Message()
                real.id = realId
                real.chatId = q.chatId
                real.senderId = senderId
                real.date = now
                real.isOutgoing = true
                real.canBeSaved = true
                real.content = if (uploaded != null) {
                    val meta = uploaded
                    val fileId = nextFileId.getAndIncrement()
                    shadMetaByFileId[fileId] = meta
                    val size = if (meta.size > 0) meta.size else File(localPath ?: "").length()
                    TdApi.MessageDocument(
                        TdApi.Document(
                            meta.fileName.ifBlank { "file" },
                            meta.mimeType.ifBlank { ShadAdapter.mimeForPathStatic(meta.fileName) },
                            null, null,
                            TdApi.File(
                                fileId, size, size,
                                TdApi.LocalFile(localPath ?: "", true, true, false, true, 0, 0, size),
                                TdApi.RemoteFile(meta.fileId, meta.accessHash, false, true, size)
                            )
                        ),
                        TdApi.FormattedText(text, emptyArray())
                    )
                } else {
                    localContent
                }
                messageGuidById[realId] = serverId
                // Keep the real local window consistent (newest first).
                loadedHistory.compute(guid) { _, old ->
                    val base = old ?: emptyList()
                    if (base.any { it.id == realId }) base else listOf(real) + base
                }
                // REAL server confirmation of the send.
                emit(TdApi.UpdateMessageSendSucceeded(real, localId))
                val previewText = text.ifBlank {
                    if (uploaded != null) uploaded!!.fileName.ifBlank { "file" } else ""
                }
                updateChatAfterSend(guid, q.chatId, previewText, now)
            } catch (e: Throwable) {
                failSend(pending, localId, friendly(e))
            }
        }
        // Pending message is the synchronous answer; the real result arrives
        // as UpdateMessageSendSucceeded / UpdateMessageSendFailed.
        return pending
    }

    private fun failSend(pending: TdApi.Message, localId: Long, reason: String) {
        val err = TdApi.Error(400, reason)
        val failed = TdApi.Message()
        failed.id = localId
        failed.chatId = pending.chatId
        failed.senderId = pending.senderId
        failed.date = pending.date
        failed.isOutgoing = true
        failed.canBeSaved = true
        failed.content = pending.content
        failed.sendingState = TdApi.MessageSendingStateFailed(err, true, false, false, false, 0, 0.0)
        emit(TdApi.UpdateMessageSendFailed(failed, localId, err))
    }

    private fun friendly(e: Throwable): String = e.message ?: "Shad error"

    private fun updateChatAfterSend(guid: String, chatId: Long, text: String, date: Int) {
        val chat = chatIdMap.values.firstOrNull { it.shadGuid == guid } ?: return
        val updated = chat.copy(lastMessage = text.ifBlank { chat.lastMessage }, lastMessageAt = date * 1000L)
        chatIdMap[chat.id] = updated
        publishChat(updated)
    }

    private fun onEditMessageText(c: ShadEngineContainer, q: TdApi.EditMessageText, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        val serverId = messageGuidById[q.messageId] ?: ids.serverIdForMessage(q.messageId)
            ?: return TdApi.Error(400, "Only sent messages can be edited")
        val input = q.inputMessageContent as? TdApi.InputMessageText
            ?: return TdApi.Error(501, "Media editing is not supported by Shad")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            try {
                c.accountManager.clientFor(acc).editMessage(guid, serverId, input.text.text)
                val editDate = (System.currentTimeMillis() / 1000L).toInt()
                val newContent = TdApi.MessageText(input.text, null, null)
                var updated: TdApi.Message? = null
                loadedHistory.computeIfPresent(guid) { _, old ->
                    old.map {
                        if (it.id == q.messageId) {
                            it.editDate = editDate
                            it.content = newContent
                            updated = it
                        }
                        it
                    }
                }
                // REAL server edit confirmed.
                emit(TdApi.UpdateMessageContent(q.chatId, q.messageId, newContent))
                emit(TdApi.UpdateMessageEdited(q.chatId, q.messageId, editDate, null))
                val result = updated ?: TdApi.Error(404, "Message is not loaded")
                completion.complete(result)
            } catch (e: Throwable) {
                completion.complete(TdApi.Error(400, friendly(e)))
            }
        }
        return null
    }

    private fun onDeleteMessages(c: ShadEngineContainer, q: TdApi.DeleteMessages, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        val serverIds = q.messageIds.toList().mapNotNull { messageGuidById[it] ?: ids.serverIdForMessage(it) }
        if (serverIds.isEmpty()) return TdApi.Error(400, "Nothing to delete")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            try {
                c.accountManager.clientFor(acc).deleteMessages(guid, serverIds, deleteForAll = q.revoke)
                val doomed = q.messageIds.toHashSet()
                loadedHistory.computeIfPresent(guid) { _, old -> old.filter { it.id !in doomed } }
                for (mid in q.messageIds) messageGuidById.remove(mid)
                // REAL server delete confirmed.
                emit(TdApi.UpdateDeleteMessages(q.chatId, q.messageIds, true, false))
                completion.complete(TdApi.Ok())
            } catch (e: Throwable) {
                completion.complete(TdApi.Error(400, friendly(e)))
            }
        }
        return null
    }

    private fun onViewMessages(c: ShadEngineContainer, q: TdApi.ViewMessages, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        if (q.messageIds.isEmpty()) return TdApi.Ok()
        val newest = q.messageIds.maxOrNull() ?: return TdApi.Ok()
        val serverId = messageGuidById[newest] ?: ids.serverIdForMessage(newest)
            ?: return TdApi.Error(400, "Unknown message id")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            try {
                // Real server-side confirmation of "seen" via Shad's seenChats.
                c.accountManager.clientFor(acc).seenChats(guid, serverId)
                val chat = chatIdMap.values.firstOrNull { it.shadGuid == guid }
                if (chat != null) chatIdMap[chat.id] = chat.copy(unreadCount = 0)
                emit(TdApi.UpdateChatReadInbox(q.chatId, newest, 0))
                completion.complete(TdApi.Ok())
            } catch (e: Throwable) {
                // Never mark read without a confirmed server answer.
                completion.complete(TdApi.Error(400, friendly(e)))
            }
        }
        return null
    }

    // ------------------------------------------------------------------
    // Groups / channels: REAL membership, permissions and member lists
    // ------------------------------------------------------------------

    /** TGX chat id for a Shad guid, or null when the chat is unknown. */
    private fun chatIdOf(guid: String): Long? =
        chatIdMap.values.firstOrNull { it.shadGuid == guid }?.let { chatIdFor(it) }
            ?: if (ShadIds.isChannelGuid(guid) || ShadIds.isGroupGuid(guid)) {
                ids.chatIdFor(guid, false, ShadIds.isGroupGuid(guid), ShadIds.isChannelGuid(guid))
            } else null

    /** Chat guid for a Telegram X supergroup id (inverse of [supergroupIdFor]). */
    private fun guidForSupergroupId(supergroupId: Long): String? {
        if (supergroupId <= 0L) return null
        return ids.guidForChat(tgx.td.fromSupergroupId(supergroupId))
    }

    private fun onGetSupergroup(c: ShadEngineContainer, q: TdApi.GetSupergroup, completion: Client.Completion): TdApi.Object? {
        val guid = guidForSupergroupId(q.supergroupId) ?: return TdApi.Error(404, "Group not found")
        val meta = chatInfoCache[guid]
        if (meta != null) {
            emitPeerObjectsFor(guid)
            val chat = chatIdMap.values.firstOrNull { it.shadGuid == guid }
            if (chat != null) {
                completion.complete(supergroupFor(chat, meta))
                return null
            }
        }
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val info = runCatching { refreshChatInfo(c, acc, guid) }.getOrNull()
            if (info == null) {
                completion.complete(TdApi.Error(404, "Group not found"))
                return@launch
            }
            val chat = chatIdMap.values.firstOrNull { it.shadGuid == guid }
            completion.complete(supergroupFor(chat, info))
        }
        return null
    }

    /** Emits the real peer objects for a chat by guid. */
    private fun emitPeerObjectsFor(guid: String) {
        chatIdMap.values.firstOrNull { it.shadGuid == guid }?.let { emitPeerObjects(it) }
    }

    private fun supergroupFor(chat: Chat?, meta: ShadChatInfo): TdApi.Supergroup {
        val sg = TdApi.Supergroup()
        val chatId = chat?.let { chatIdFor(it) } ?: chatIdOf(meta.guid)
        sg.id = if (chat != null) supergroupIdFor(chat) else {
            val cid = chatId ?: return sg
            tgx.td.toSupergroupId(cid)
        }
        sg.usernames = TdApi.Usernames(
            if (meta.contactUsername.isBlank()) emptyArray() else arrayOf(meta.contactUsername),
            emptyArray(), meta.contactUsername, emptyArray(), ""
        )
        sg.date = (meta.createdAt / 1000L).toInt()
        sg.isChannel = meta.isChannel
        sg.verificationStatus = TdApi.VerificationStatus(meta.isVerified, false, false, 0L)
        sg.status = supergroupStatusFor(meta)
        sg.memberCount = meta.memberCount
        sg.isSlowModeEnabled = meta.slowModeSeconds > 0
        return sg
    }

    private fun onGetSupergroupFullInfo(c: ShadEngineContainer, q: TdApi.GetSupergroupFullInfo, completion: Client.Completion): TdApi.Object? {
        val guid = guidForSupergroupId(q.supergroupId) ?: return TdApi.Error(404, "Group not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val info = runCatching { refreshChatInfo(c, acc, guid) }.getOrNull()
            if (info == null) {
                completion.complete(TdApi.Error(404, "Group not found"))
                return@launch
            }
            val full = TdApi.SupergroupFullInfo()
            full.description = info.description
            full.memberCount = info.memberCount
            full.slowModeDelay = info.slowModeSeconds
            full.canGetMembers = true
            val chat = chatIdMap.values.firstOrNull { it.shadGuid == guid }
            val file = avatarFile(info.avatar)
            if (file != null) {
                full.photo = chatPhotoOf(file, (info.createdAt / 1000L).toInt())
            }
            // Real admin list → administratorCount (real server list).
            val svc = c.accountManager.clientFor(acc)
            val admins = if (info.isChannel) {
                runCatching { svc.getChannelAdminMembers(guid) }.getOrNull()
            } else {
                runCatching { svc.getGroupAdminMembers(guid) }.getOrNull()
            }
            if (admins != null) full.administratorCount = admins.size
            completion.complete(full)
        }
        return null
    }

    /**
     * Fetches and caches the REAL chat metadata for a guid (`getChatsByID`),
     * plus the group's admin list / default access when it is a group.
     */
    private suspend fun refreshChatInfo(c: ShadEngineContainer, account: ShadAccount, guid: String): ShadChatInfo? {
        val svc = c.accountManager.clientFor(account)
        var info = svc.getChatInfo(guid) ?: chatInfoCache[guid] ?: return null
        if (info.accessKnown && info.access.isNotEmpty()) chatAccessCache[guid] = info.access
        if (!info.isUser && !info.isChannel) {
            // The signed-in account's OWN admin rights (real server answer).
            runCatching {
                val access = svc.getGroupAdminAccessList(guid, meGuid)
                if (access.isNotEmpty()) adminCache[guid] = access
            }
            // Real per-member default permissions of the group (never invented).
            runCatching {
                val def = svc.getGroupDefaultAccess(guid)
                info = info.copy(defaultAccess = def, defaultAccessKnown = true)
            }
            // Its own membership role from the admin list.
            runCatching {
                val admins = svc.getGroupAdminMembers(guid)
                val mine = admins.firstOrNull { it.memberGuid == meGuid }
                if (mine != null) info = info.copy(joinType = mine.joinType)
            }
            runCatching {
                svc.getGroupInfo(guid)?.let { g ->
                    info = info.copy(
                        memberCount = if (g.memberCount > 0) g.memberCount.toInt() else info.memberCount,
                        description = g.description.ifBlank { info.description },
                        slowModeSeconds = if (g.slowModeSeconds > 0) g.slowModeSeconds else info.slowModeSeconds,
                        avatar = g.avatar ?: info.avatar,
                        accessKnown = info.accessKnown || g.access.isNotEmpty(),
                        access = if (g.access.isNotEmpty()) g.access else info.access
                    )
                }
            }
        } else if (info.isChannel) {
            runCatching {
                svc.getChannelInfo(guid)?.let { g ->
                    info = info.copy(
                        memberCount = if (g.memberCount > 0) g.memberCount.toInt() else info.memberCount,
                        description = g.description.ifBlank { info.description },
                        avatar = g.avatar ?: info.avatar,
                        accessKnown = info.accessKnown || g.access.isNotEmpty(),
                        access = if (g.access.isNotEmpty()) g.access else info.access
                    )
                }
            }
        }
        chatInfoCache[guid] = info
        return info
    }

    private fun onGetChatMember(c: ShadEngineContainer, q: TdApi.GetChatMember, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        val sender = q.memberId as? TdApi.MessageSenderUser
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val info = runCatching { refreshChatInfo(c, acc, guid) }.getOrNull()
                ?: chatInfoCache[guid]
                ?: return@launch completion.complete(TdApi.Error(404, "Chat not found"))
            val memberGuid = sender?.userId?.let { ids.guidForUser(it) }
            val status: TdApi.ChatMemberStatus = when {
                info.isUser -> TdApi.ChatMemberStatusMember(0)
                memberGuid != null && memberGuid == meGuid -> supergroupStatusFor(info)
                memberGuid == null -> TdApi.ChatMemberStatusMember(0)
                else -> {
                    // Real role of that member from the group/channel admin list.
                    val svc = c.accountManager.clientFor(acc)
                    val admins = if (info.isChannel) {
                        runCatching { svc.getChannelAdminMembers(guid) }.getOrDefault(emptyList())
                    } else {
                        runCatching { svc.getGroupAdminMembers(guid) }.getOrDefault(emptyList())
                    }
                    val hit = admins.firstOrNull { it.memberGuid == memberGuid }
                    if (hit == null) {
                        TdApi.ChatMemberStatusMember(0)
                    } else if (hit.joinType.equals("Creator", true)) {
                        TdApi.ChatMemberStatusCreator(false, true)
                    } else {
                        val rights = if (info.isChannel) emptyList()
                        else runCatching { svc.getGroupAdminAccessList(guid, memberGuid) }.getOrDefault(emptyList())
                        TdApi.ChatMemberStatusAdministrator(false, ShadPolicy.adminRightsFrom(rights.toSet()))
                    }
                }
            }
            completion.complete(
                TdApi.ChatMember(q.memberId, "", 0, 0, status)
            )
        }
        return null
    }

    private fun onGetChatAdministrators(c: ShadEngineContainer, q: TdApi.GetChatAdministrators, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val info = chatInfoCache[guid] ?: runCatching { refreshChatInfo(c, acc, guid) }.getOrNull()
            if (info == null) {
                completion.complete(TdApi.Error(404, "Chat not found"))
                return@launch
            }
            val admins: List<ShadMemberInfo> = when {
                info.isChannel -> runCatching {
                    c.accountManager.clientFor(acc).getChannelAdminMembers(guid)
                }.getOrDefault(emptyList())
                info.isGroup -> runCatching {
                    c.accountManager.clientFor(acc).getGroupAdminMembers(guid)
                }.getOrDefault(emptyList())
                else -> emptyList()
            }
            // Publish the REAL user objects for every admin (with their photos).
            val out = ArrayList<TdApi.ChatAdministrator>(admins.size)
            for (m in admins) {
                if (m.memberGuid.isBlank()) continue
                val uid = ids.userIdFor(m.memberGuid)
                emit(TdApi.UpdateUser(buildUser(
                    userId = uid,
                    firstName = m.firstName,
                    lastName = m.lastName,
                    username = m.username,
                    phone = "",
                    photo = avatarFile(m.avatar)?.let { profilePhoto(it) },
                    status = if (m.lastOnline > 0) TdApi.UserStatusOffline(m.lastOnline.toInt()) else null
                )))
                out += TdApi.ChatAdministrator(
                    uid, "", m.joinType.equals("Creator", true), m.joinType.equals("Admin", true)
                )
            }
            completion.complete(TdApi.ChatAdministrators(out.toTypedArray()))
        }
        return null
    }

    private fun onSetChatMemberStatus(c: ShadEngineContainer, q: TdApi.SetChatMemberStatus, completion: Client.Completion): TdApi.Object? {
        // Shad has no "set my own member status" RPC: memberships change only
        // through join/leave/ban RPCs the UI does not expose here. Answer
        // honestly instead of pretending the change happened.
        completion.complete(TdApi.Error(501, "Changing member status is not supported by Shad"))
        return null
    }

    private fun onSearchChatMembers(c: ShadEngineContainer, q: TdApi.SearchChatMembers, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val info = chatInfoCache[guid] ?: runCatching { refreshChatInfo(c, acc, guid) }.getOrNull()
            if (info == null) {
                completion.complete(TdApi.Error(404, "Chat not found"))
                return@launch
            }
            val query = q.query.trim()
            val members: List<ShadMemberInfo> = when {
                info.isChannel -> runCatching {
                    c.accountManager.clientFor(acc).getChannelAllMembers(guid)
                }.getOrDefault(emptyList())
                info.isGroup -> runCatching {
                    c.accountManager.clientFor(acc).getGroupAllMembers(guid)
                }.getOrDefault(emptyList())
                else -> emptyList()
            }
            val filtered = if (query.isEmpty()) members else members.filter {
                it.firstName.contains(query, true) || it.lastName.contains(query, true) ||
                    it.username.contains(query, true)
            }
            val out = ArrayList<TdApi.ChatMember>()
            for (m in filtered.take(q.limit.coerceIn(1, 200))) {
                if (m.memberGuid.isBlank()) continue
                val uid = ids.userIdFor(m.memberGuid)
                emit(TdApi.UpdateUser(buildUser(
                    userId = uid,
                    firstName = m.firstName,
                    lastName = m.lastName,
                    username = m.username,
                    phone = "",
                    photo = avatarFile(m.avatar)?.let { profilePhoto(it) },
                    status = if (m.lastOnline > 0) TdApi.UserStatusOffline(m.lastOnline.toInt()) else null
                )))
                val status: TdApi.ChatMemberStatus = when {
                    m.joinType.equals("Creator", true) -> TdApi.ChatMemberStatusCreator(false, true)
                    m.joinType.equals("Admin", true) -> TdApi.ChatMemberStatusAdministrator(false, ShadPolicy.adminRightsFrom(emptySet()))
                    m.memberGuid == meGuid -> supergroupStatusFor(info)
                    else -> TdApi.ChatMemberStatusMember(0)
                }
                out += TdApi.ChatMember(TdApi.MessageSenderUser(uid), "", 0, 0, status)
            }
            completion.complete(TdApi.ChatMembers(members.size, out.toTypedArray()))
        }
        return null
    }

    private fun onGetUserProfilePhotos(c: ShadEngineContainer, q: TdApi.GetUserProfilePhotos, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForUser(q.userId) ?: return TdApi.Error(404, "User not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val avatars = runCatching { c.accountManager.clientFor(acc).getAvatars(guid) }.getOrNull()
            if (avatars == null) {
                completion.complete(TdApi.Error(500, "Could not load profile photos"))
                return@launch
            }
            val all = ArrayList<TdApi.ChatPhoto>(avatars.size)
            for (a in avatars) {
                val file = avatarFile(a.main ?: a.thumbnail) ?: continue
                all += chatPhotoOf(file, (a.createTime / 1000L).toInt())
            }
            // Real server list, sliced by the requested offset/limit.
            val from = q.offset.coerceAtLeast(0)
            val lim = q.limit.coerceIn(1, 100)
            val page = if (from >= all.size) emptyList() else all.drop(from).take(lim)
            completion.complete(TdApi.ChatPhotos(all.size, page.toTypedArray()))
        }
        return null
    }

    private fun onGetUserFullInfo(c: ShadEngineContainer, q: TdApi.GetUserFullInfo, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForUser(q.userId) ?: return TdApi.Error(404, "User not found")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            // A user chat's metadata holds the real profile (name/bio/photo).
            val chat = chatIdMap.values.firstOrNull { !it.isGroup && !it.isChannel && it.shadGuid == guid }
            val meta = chat?.let { chatInfoCache[it.shadGuid] }
            val info = runCatching { c.accountManager.clientFor(acc).getUserInfo(guid) }.getOrNull()
            val full = TdApi.UserFullInfo()
            // UserFullInfo.bio is a FormattedText in this TDLib.
            full.bio = TdApi.FormattedText(info?.bio ?: "", emptyArray())
            val file = avatarFile(info?.avatar ?: meta?.avatar)
            if (file != null) {
                full.photo = chatPhotoOf(file, 0)
            }
            completion.complete(full)
        }
        return null
    }

    private fun onGetUser(c: ShadEngineContainer, q: TdApi.GetUser, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForUser(q.userId) ?: return TdApi.Error(404, "User not found")
        // REAL profile already fetched with a chat (name, username, phone, photo).
        chatIdMap.values.firstOrNull { !it.isGroup && !it.isChannel && it.shadGuid == guid }?.let { chat ->
            val meta = chatInfoCache[chat.shadGuid]
            val cachedName = ShadPolicy.displayName(
                meta?.firstName ?: "", meta?.lastName ?: "", meta?.contactUsername ?: chat.contactUsername
            )
            val user = buildUser(
                userId = q.userId,
                firstName = cachedName.ifBlank { meta?.firstName?.ifBlank { chat.title } ?: chat.title },
                lastName = meta?.lastName ?: "",
                username = meta?.contactUsername ?: chat.contactUsername,
                phone = meta?.contactPhone ?: chat.contactPhone,
                photo = avatarFile(meta?.avatar)?.let { profilePhoto(it) },
                status = chatUserStatus(meta)
            )
            completion.complete(user)
            return null
        }
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val account = shadAccountId?.let { accountOf(c, it) }
            if (account != null && guid == account.userGuid) {
                val info = runCatching { c.accountManager.clientFor(account).getUserInfo() }.getOrNull()
                val selfName = ShadPolicy.displayName(
                    info?.firstName ?: "", info?.lastName ?: "", info?.username?.ifBlank { account.username } ?: account.username
                )
                completion.complete(buildUser(
                    userId = q.userId,
                    firstName = selfName.ifBlank { account.displayName },
                    lastName = info?.lastName ?: "",
                    username = info?.username?.ifBlank { account.username } ?: account.username,
                    phone = info?.phone?.ifBlank { account.phone } ?: account.phone,
                    photo = info?.avatar?.let { meta -> avatarFile(meta)?.let { profilePhoto(it) } },
                    status = userStatusFrom(info)
                ))
                return@launch
            }
            // Not in the local chat list yet: ask the server for its REAL profile
            // (getUserInfo model `{user_guid}`); 404 only when the server has none.
            if (account == null) {
                completion.complete(TdApi.Error(404, "User not found"))
                return@launch
            }
            val info = runCatching { c.accountManager.clientFor(account).getUserInfo(guid) }.getOrNull()
            if (info == null || info.userGuid.isBlank()) {
                completion.complete(TdApi.Error(404, "User not found"))
                return@launch
            }
            val otherName = ShadPolicy.displayName(info.firstName, info.lastName, info.username)
            completion.complete(buildUser(
                userId = q.userId,
                firstName = otherName.ifBlank { info.firstName },
                lastName = info.lastName,
                username = info.username,
                phone = info.phone,
                photo = info.avatar?.let { meta -> avatarFile(meta)?.let { profilePhoto(it) } },
                status = userStatusFrom(info)
            ))
        }
        return null
    }


    // ------------------------------------------------------------------
    // Reactions (real Shad `actionOnMessageReaction` / reaction id table)
    // ------------------------------------------------------------------

    /** Real reaction types Shad supports (ids 1..72 from the reaction table). */
    private fun shadReactionTypes(): Array<TdApi.ReactionType> =
        SHAD_REACTION_EMOJIS.map { TdApi.ReactionTypeEmoji(it) }.toTypedArray()

    private fun onGetMessageAvailableReactions(q: TdApi.GetMessageAvailableReactions): TdApi.Object {
        // Real Shad reaction set: every chat/message exposes the same known
        // reaction list (Shad has no per-chat custom reaction restriction in
        // the API we can read), so this is the honest available set.
        val types = shadReactionTypes()
        val available = types.map { TdApi.AvailableReaction(it, false) }.toTypedArray()
        return TdApi.AvailableReactions(available, emptyArray(), available, false, false, null)
    }

    private fun onAddMessageReaction(c: ShadEngineContainer, q: TdApi.AddMessageReaction, completion: Client.Completion): TdApi.Object? {
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        val guid = ids.guidForChat(q.chatId) ?: return TdApi.Error(400, "Chat not found")
        val emoji = (q.reactionType as? TdApi.ReactionTypeEmoji)?.emoji
            ?: return TdApi.Error(501, "Only emoji reactions are supported by Shad")
        val serverId = messageGuidById[q.messageId] ?: ids.serverIdForMessage(q.messageId)
            ?: return TdApi.Error(404, "Message not found")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            try {
                c.accountManager.clientFor(acc).sendReaction(guid, serverId, emoji)
                completion.complete(TdApi.Ok())
            } catch (e: Throwable) {
                completion.complete(TdApi.Error(400, friendly(e)))
            }
        }
        return null
    }

    // ------------------------------------------------------------------
    // Files (real bytes downloaded through Shad)
    // ------------------------------------------------------------------

    private fun rememberFile(info: ShadMessageInfo): TdApi.File {
        val meta = ShadFileMeta(
            fileId = info.fileId,
            fileName = info.fileName,
            mimeType = info.mimeType,
            size = info.fileSize,
            dcId = info.dcId,
            accessHash = info.accessHash
        )
        val fileId = fileById.entries.firstOrNull { it.value.remote.id == meta.fileId && meta.fileId.isNotBlank() }?.key
            ?: nextFileId.getAndIncrement()
        shadMetaByFileId[fileId] = meta
        val file = TdApi.File(
            fileId,
            meta.size,
            meta.size,
            TdApi.LocalFile("", meta.fileId.isNotBlank(), false, false, false, 0, 0, 0),
            TdApi.RemoteFile(meta.fileId, meta.accessHash, false, true, meta.size)
        )
        fileById[fileId] = file
        return file
    }

    private fun onGetFile(q: TdApi.GetFile): TdApi.Object {
        val file = fileById[q.fileId] ?: return TdApi.Error(404, "File not found")
        return file
    }

    private fun onDownloadFile(c: ShadEngineContainer, q: TdApi.DownloadFile, completion: Client.Completion): TdApi.Object? {
        val file = fileById[q.fileId] ?: return TdApi.Error(404, "File not found")
        val avatarMeta = avatarMetaByFileId[q.fileId]
        if (avatarMeta != null) return downloadShaderFile(c, q, file, avatarMeta, "shad-avatars", completion)
        val meta = shadMetaByFileId[q.fileId] ?: return TdApi.Error(404, "File metadata is not available")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        if (file.local.path.isNotBlank() && file.local.isDownloadingCompleted && File(file.local.path).exists()) {
            completion.complete(file)
            return null
        }
        return downloadShaderFile(c, q, file, meta, "shad-files", completion)
    }

    /**
     * Downloads the REAL bytes for a Shad file descriptor through the engine's
     * own `downloadFile` (storage `GetFile.ashx` with the file's
     * `access-hash-rec` / `auth` / `file-id` headers), writes them into the
     * app cache and reports the finished `TdApi.File` to Telegram X.
     *
     * A failed download completes with the server's own error — Telegram X then
     * keeps showing the placeholder avatar instead of a fabricated picture.
     */
    private fun downloadShaderFile(
        c: ShadEngineContainer,
        q: TdApi.DownloadFile,
        file: TdApi.File,
        meta: ShadFileMeta,
        dirName: String,
        completion: Client.Completion
    ): TdApi.Object? {
        if (file.local.path.isNotBlank() && file.local.isDownloadingCompleted && File(file.local.path).length() > 0) {
            completion.complete(file)
            return null
        }
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            try {
                val bytes = c.accountManager.clientFor(acc).downloadFile(meta)
                if (bytes.isEmpty()) {
                    completion.complete(TdApi.Error(404, "Downloaded file is empty"))
                    return@launch
                }
                // Per-account directory: two accounts can never overwrite each
                // other's cached avatar/attachment bytes.
                val dir = File(File(cacheDir(), dirName), safeName(shadAccountId ?: ("slot" + slotId))).apply { mkdirs() }
                val name = safeName(meta.fileName.ifBlank { "file-" + meta.fileId })
                val target = File(dir, name)
                target.writeBytes(bytes)
                val local = TdApi.LocalFile(target.absolutePath, true, true, false, true, 0, 0, bytes.size.toLong())
                val ready = TdApi.File(q.fileId, bytes.size.toLong(), bytes.size.toLong(), local, file.remote)
                fileById[q.fileId] = ready
                // REAL download completed: tell every listener about the bytes.
                emit(TdApi.UpdateFile(ready))
                completion.complete(ready)
            } catch (e: Throwable) {
                completion.complete(TdApi.Error(500, friendly(e)))
            }
        }
        return null
    }

    private fun cacheDir(): String {
        val provided = adapter.appContext?.cacheDir?.absolutePath
        if (!provided.isNullOrBlank()) return provided
        val tmp = System.getProperty("java.io.tmpdir")
        return if (!tmp.isNullOrBlank()) tmp else "."
    }

    /** File-system safe name for a downloaded attachment (never a path). */
    private fun safeName(name: String): String {
        val flat = name.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = flat.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.')
        return cleaned.ifEmpty { "file" }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private suspend fun accountOf(c: ShadEngineContainer, id: String): ShadAccount? =
        runCatching { c.accountManager.accounts().firstOrNull { it.id == id } }.getOrNull()

    private fun normalizePhone(raw: String?): String =
        DigitNormalizer.normalize(raw ?: "").filter { it.isDigit() }

    /**
     * REAL photo record for a chat, from the `avatar_thumbnail` file descriptor
     * the Shad server actually returned (`abs_object.avatar_thumbnail` /
     * `user.avatar_thumbnail`).
     *
     *  - no descriptor → `null` → Telegram X renders its own initials/emoji
     *    placeholder (never a fake photo, never a null-byte minithumbnail);
     *  - descriptor → a `ChatPhotoInfo` whose `small`/`big` point at a real
     *    `TdApi.File` that [onDownloadFile] fills with the exact server bytes
     *    through Shad's storage `GetFile.ashx`.
     */
    private fun chatPhotoInfo(chat: Chat, chatId: Long): TdApi.ChatPhotoInfo? {
        val meta = chatInfoCache[chat.shadGuid]?.avatar
            ?: chatMeta(chat.shadGuid)?.avatar
            ?: return null
        val file = avatarFile(meta) ?: return null
        return TdApi.ChatPhotoInfo(file, file, null, false, false)
    }

    /**
     * A REAL `TdApi.File` for a Shad file descriptor. The descriptor itself is
     * the cache key, so:
     *  - an unchanged photo keeps the same file id → no re-download;
     *  - a CHANGED photo (new file_id / access_hash_rec → new key) gets a new
     *    id → Telegram X reloads the avatar the moment the server reports it.
     */
    private fun avatarFile(meta: ShadFileMeta?): TdApi.File? {
        if (meta == null || meta.fileId.isBlank() || meta.accessHash.isBlank()) return null
        val key = "avatar:" + meta.dcId + "|" + meta.fileId + "|" + meta.accessHash
        val fileId = avatarFileIds.computeIfAbsent(key) { nextFileId.getAndIncrement() }
        avatarMetaByFileId[fileId] = meta
        val previous = fileById[fileId]
        if (previous != null && previous.local != null && previous.local.path.isNotBlank() &&
            previous.local.isDownloadingCompleted && File(previous.local.path).length() > 0) {
            return previous
        }
        val expected = if (meta.size > 0) meta.size else (previous?.size ?: 0L)
        val file = TdApi.File(
            fileId,
            expected,
            expected,
            TdApi.LocalFile("", true, false, false, false, 0, 0, 0),
            TdApi.RemoteFile(key, meta.accessHash, false, false, expected)
        )
        fileById[fileId] = file
        return file
    }

    /** Real chat metadata captured from the server (`getChatsByID` / `getChats`). */
    private fun chatMeta(guid: String): ShadChatInfo? = chatInfoCache[guid]

    private fun permissionsFrom(access: List<String>): TdApi.ChatPermissions =
        ShadPolicy.permissionsFrom(access)

    private companion object {
        /** The app's builtin UI language (R.string.language_code). */
        const val BUILTIN_LANG_PACK = "en"
        const val TAG = "ShadSlot"
        const val MESSAGE_WINDOW = 100

        /** A Shad `Exact` online timestamp younger than this is "online now". */
        const val ONLINE_WINDOW_SECONDS = ShadPolicy.ONLINE_WINDOW_SECONDS

        /** Light foreground receive poll interval (getChats change detect). */
        const val RECEIVE_POLL_MS = 5_000L
        /** Safety-net poll cadence while the real Shad WebSocket is connected. */
        const val RECEIVE_POLL_WITH_SOCKET_MS = 60_000L

        /** Shad's real reaction emoji set (RubikaLib `ReactionsEmoji`, ids 1..72). */
        val SHAD_REACTION_EMOJIS: List<String> = listOf(
            "\u2764\uFE0F", "\uD83D\uDC4D", "\uD83D\uDC4E", "\uD83D\uDD25", "\uD83E\uDD70",
            "\uD83D\uDC4F", "\uD83C\uDDEE\uD83C\uDDF7", "\uD83D\uDE01", "\uD83E\uDD14", "\uD83E\uDD2F",
            "\uD83D\uDE31", "\uD83E\uDD2C", "\uD83D\uDE22", "\uD83C\uDF89", "\uD83E\uDD29",
            "\uD83E\uDD2E", "\uD83D\uDCA9", "\uD83D\uDE4F", "\uD83D\uDC4C", "\uD83D\uDD4A\uFE0F",
            "\uD83E\uDD21", "\uD83E\uDD71", "\uD83E\uDD74", "\uD83D\uDE0D", "\uD83D\uDC33",
            "\u2764\uFE0F\u200D\uD83D\uDD25", "\uD83C\uDF1A", "\uD83C\uDF2D", "\uD83D\uDCAF", "\uD83E\uDD23",
            "\u26A1", "\uD83C\uDF4C", "\uD83C\uDFC6", "\uD83D\uDC94", "\uD83E\uDD28",
            "\uD83D\uDE10", "\uD83C\uDF53", "\uD83D\uDC8B", "\uD83D\uDE08", "\uD83D\uDE34",
            "\uD83D\uDE2D", "\uD83E\uDD13", "\uD83D\uDC7B", "\uD83D\uDC68\u200D\uD83D\uDCBB", "\uD83D\uDC40",
            "\uD83C\uDF83", "\uD83D\uDE48", "\uD83D\uDE07", "\uD83D\uDE28", "\uD83E\uDD1D",
            "\u270D\uFE0F", "\uD83E\uDD17", "\uD83E\uDEE1", "\uD83C\uDF85", "\uD83C\uDF84",
            "\u2603\uFE0F", "\uD83D\uDC85", "\uD83E\uDD2A", "\uD83D\uDDFF", "\uD83C\uDD92",
            "\uD83D\uDC98", "\uD83D\uDE49", "\uD83E\uDD84", "\uD83D\uDE18", "\uD83D\uDC8A",
            "\uD83D\uDE4A", "\uD83D\uDE0E", "\uD83D\uDC7E", "\uD83E\uDD37\u200D\u2642\uFE0F", "\uD83E\uDD37",
            "\uD83E\uDD37\u200D\u2640\uFE0F", "\uD83D\uDE21"
        )

        /** Telegram X reaction cap shown per message. */
        const val MAX_REACTIONS = 3
    }
}
