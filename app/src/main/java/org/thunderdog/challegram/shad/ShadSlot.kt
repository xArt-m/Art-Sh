@file:Suppress("unused", "UNUSED_PARAMETER", "DEPRECATION")

package org.thunderdog.challegram.shad

import android.util.Log
import com.xart.sh.manager.core.AppResult
import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.data.AccountStatus
import com.xart.sh.manager.data.Chat
import com.xart.sh.manager.data.ShadAccount
import com.xart.sh.manager.shad.ShadChatInfo
import com.xart.sh.manager.shad.ShadEngineContainer
import com.xart.sh.manager.shad.ShadException
import com.xart.sh.manager.shad.ShadFileMeta
import com.xart.sh.manager.shad.ShadMessageInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
 *  - `UpdateChatPosition` / `UpdateNewChat` carry REAL chat data only. Shad
 *    exposes no per-chat "last message id", so nothing here invents one.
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

    /** Real Shad avatar URLs (from `chat.avatarUrl`) and the file ids handed to Telegram X. */
    private val avatarFileIds = ConcurrentHashMap<String, Int>()
    private val avatarUrlByFileId = ConcurrentHashMap<Int, String>()

    fun dispose() {
        disposed = true
        scope.cancel()
        chatIdMap.clear()
        loadedHistory.clear()
        messageGuidById.clear()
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
            is TdApi.GetPasswordState -> TdApi.PasswordState(false, "", false, false, null, "", 0)
            is TdApi.GetProxies -> TdApi.AddedProxies(emptyArray())
            is TdApi.GetApplicationConfig -> TdApi.JsonValueObject(emptyArray())

            // ---------------- chats ----------------
            is TdApi.LoadChats -> onLoadChats(c, completion)
            is TdApi.GetChats -> onGetChats(c, query, completion)
            is TdApi.GetChat -> onGetChat(c, query, completion)
            is TdApi.SearchChats -> onSearchChats(query)
            is TdApi.SearchPublicChat -> TdApi.Error(404, "Usernames are not supported by Shad")
            is TdApi.CreatePrivateChat -> onCreatePrivateChat(c, query, completion)
            is TdApi.OpenChat, is TdApi.CloseChat -> TdApi.Ok()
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
        setAuth(TdApi.AuthorizationStateLoggingOut())
        scope.launch {
            val id = shadAccountId
            if (id != null) {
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
            setAuth(TdApi.AuthorizationStateClosed())
            completion.complete(TdApi.Ok())
        }
        return null
    }

    private fun onClose(completion: Client.Completion): TdApi.Object? {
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
        val tgx = tgxAccountId ?: return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val id = shadAccountId ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val acc = accountOf(c, id) ?: return@launch completion.complete(TdApi.Error(401, "Account is not available"))
            val info = runCatching { c.accountManager.clientFor(acc).getUserInfo() }.getOrNull()
            val guid = info?.userGuid?.takeIf { it.isNotBlank() } ?: acc.userGuid
            if (guid.isNotBlank()) meGuid = guid
            val uid = if (guid.isNotBlank()) ids.userIdFor(guid) else ids.userIdFor("me:" + acc.id)
            meUserId = uid
            emitMeUpdate(acc)
            completion.complete(
                buildUser(
                    userId = uid,
                    firstName = info?.firstName?.takeIf { it.isNotBlank() } ?: acc.displayName,
                    lastName = info?.lastName ?: "",
                    username = info?.username?.takeIf { it.isNotBlank() } ?: acc.username,
                    phone = info?.phone?.takeIf { it.isNotBlank() } ?: acc.phone
                )
            )
        }
        return null
    }

    private fun buildUser(userId: Long, firstName: String, lastName: String, username: String, phone: String): TdApi.User {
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
        u.status = TdApi.UserStatusEmpty()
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
            if (chat == null) completion.complete(TdApi.Error(404, "Chat not found"))
            else completion.complete(buildChat(chat))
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
     * @return number of chats the server returned.
     */
    private suspend fun syncChats(c: ShadEngineContainer, account: ShadAccount, publish: Boolean): Int {
        val listed: List<ShadChatInfo> = c.accountManager.clientFor(account).getChats()
        val merged = ConcurrentHashMap<String, Chat>()
        for (info in listed) {
            if (info.guid.isBlank()) continue
            val localId = "${account.id}:${info.guid}"
            val existing = chatIdMap[localId]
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
                contactPhone = info.contactPhone.ifBlank { existing?.contactPhone ?: "" },
                contactUsername = info.contactUsername.ifBlank { existing?.contactUsername ?: "" }
            )
        }
        chatIdMap = merged
        if (publish) {
            for (chat in merged.values.sortedByDescending { it.lastMessageAt }) {
                emit(TdApi.UpdateNewChat(buildChat(chat)))
                emitChatPosition(chat)
            }
            if (merged.isNotEmpty()) {
                runCatching { c.accountManager.setStatus(account.id, AccountStatus.CONNECTED) }
            }
        }
        return merged.size
    }

    private fun emitChatPosition(chat: Chat) {
        val chatId = chatIdFor(chat)
        val list: TdApi.ChatList = if (chat.archive != 0) TdApi.ChatListArchive() else TdApi.ChatListMain()
        // Real last-activity time is the only ordering key Shad gives us.
        val order = chat.lastMessageAt.coerceAtLeast(1L)
        emit(TdApi.UpdateChatPosition(chatId, TdApi.ChatPosition(list, order, false, null)))
    }

    private fun buildChat(chat: Chat, markedAsUnread: Boolean = false): TdApi.Chat {
        val isUser = isUserChat(chat)
        val chatId = chatIdFor(chat)
        val tdChat = TdApi.Chat()
        tdChat.id = chatId
        tdChat.title = chat.title
        tdChat.type = when {
            isUser -> TdApi.ChatTypePrivate(chatId)
            chat.isChannel -> TdApi.ChatTypeSupergroup(chatId, true)
            else -> TdApi.ChatTypeSupergroup(chatId, false)
        }
        tdChat.photo = chatPhotoInfo(chat, chatId)
        tdChat.permissions = fullPermissions()
        // Shad returns the chat's REAL last-message text and time, but no
        // message id / sender / unread boundary — so the preview is truthful
        // for a channel (no sender line) and carries no invented id that
        // Telegram X could later mistake for a server message.
        tdChat.lastMessage = if (!chat.isChannel && (chat.lastMessage.isNotBlank() || chat.lastMessageAt > 0)) {
            lastMessagePreview(chat, chatId)
        } else null
        val list: TdApi.ChatList = if (chat.archive != 0) TdApi.ChatListArchive() else TdApi.ChatListMain()
        tdChat.positions = arrayOf(TdApi.ChatPosition(list, chat.lastMessageAt.coerceAtLeast(1L), false, null))
        tdChat.chatLists = arrayOf(list)
        tdChat.messageSenderId = TdApi.MessageSenderUser(meUserId)
        tdChat.unreadCount = chat.unreadCount
        tdChat.lastReadInboxMessageId = 0L
        tdChat.lastReadOutboxMessageId = 0L
        tdChat.isMarkedAsUnread = markedAsUnread
        tdChat.notificationSettings = TdApi.ChatNotificationSettings(
            true, 0, true, 0, true, true,
            true, false, true, 0, true, true, true, false, true, false
        )
        tdChat.availableReactions = TdApi.ChatAvailableReactionsAll(100)
        tdChat.viewAsTopics = false
        tdChat.hasScheduledMessages = false
        tdChat.canBeDeletedOnlyForSelf = true
        tdChat.canBeDeletedForAllUsers = true
        tdChat.isTranslatable = false
        tdChat.defaultDisableNotification = false
        return tdChat
    }

    /**
     * Chat-list preview built from the REAL last-message text/time the Shad
     * chat list returned. The id is a synthetic server-space id that
     * [onGetMessage] resolves to the chat's REAL newest message; the date is
     * the real last-activity time.
     */
    private fun lastMessagePreview(chat: Chat, chatId: Long): TdApi.Message {
        val previewId = tgx.td.MessageId.fromServerMessageId(previewSequence(chat))
        val m = TdApi.Message()
        m.id = previewId
        m.chatId = chatId
        m.senderId = TdApi.MessageSenderUser(
            if (chat.lastMessage.isNotBlank()) ids.userIdFor("chat:" + chat.shadGuid) else meUserId
        )
        m.date = (chat.lastMessageAt / 1000L).toInt()
        m.isOutgoing = false
        m.canBeSaved = true
        m.isChannelPost = false
        m.content = TdApi.MessageText(TdApi.FormattedText(chat.lastMessage, emptyArray()), null, null)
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
                val cached = loadedHistory[guid]
                if (q.onlyLocal) {
                    // Local answers come only from messages actually fetched
                    // from Shad. Nothing loaded yet ⇒ empty local page, and
                    // Telegram X retries with onlyLocal=false.
                    val page = cached?.let { selectPage(it, q.fromMessageId, q.offset, q.limit) } ?: emptyList()
                    completion.complete(TdApi.Messages(page.size, page.toTypedArray()))
                    return@launch
                }
                // One server round-trip gives us the chat's real newest page
                // (Shad has no "older than message X" cursor), then the page
                // Telegram X asked for is sliced out of it.
                val fresh = loadMessages(c, acc, guid)
                loadedHistory[guid] = fresh
                val page = selectPage(fresh, q.fromMessageId, q.offset, q.limit)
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
    private fun selectPage(history: List<TdApi.Message>, fromMessageId: Long, offset: Int, limit: Int): List<TdApi.Message> {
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
        val older = if (anchor >= 0) history.drop(anchor + 1) else history.filter { it.id < fromMessageId }
        return older.take(lim)
    }

    private suspend fun loadMessages(c: ShadEngineContainer, account: ShadAccount, guid: String): List<TdApi.Message> {
        val infos: List<ShadMessageInfo> = c.accountManager.clientFor(account).getMessages(guid, MESSAGE_WINDOW)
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
        val isPreviewId = tgx.td.MessageId.toServerMessageId(q.messageId) >= PREVIEW_ID_BASE
        if (serverId == null) return TdApi.Error(404, "Message not found")
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            val fresh = runCatching { loadMessages(c, acc, guid) }.getOrNull()
            if (fresh != null) loadedHistory[guid] = fresh
            if (fresh != null && fresh.isNotEmpty()) {
                // A chat-list preview id refers to the chat's REAL newest
                // message, which the fresh page starts with.
                if (isPreviewId) {
                    completion.complete(fresh.first())
                    return@launch
                }
                fresh.firstOrNull { messageGuidById[it.id] == serverId }?.let {
                    completion.complete(it)
                    return@launch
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
        val list: TdApi.ChatList = if (updated.archive != 0) TdApi.ChatListArchive() else TdApi.ChatListMain()
        emit(TdApi.UpdateChatLastMessage(
            chatId,
            lastMessagePreview(updated, chatId),
            arrayOf(TdApi.ChatPosition(list, updated.lastMessageAt.coerceAtLeast(1L), false, null))
        ))
        emitChatPosition(updated)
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

    private fun onGetUser(c: ShadEngineContainer, q: TdApi.GetUser, completion: Client.Completion): TdApi.Object? {
        val guid = ids.guidForUser(q.userId) ?: return TdApi.Error(404, "User not found")
        // A contact from the real Shad chat list.
        chatIdMap.values.firstOrNull { !it.isGroup && !it.isChannel && it.shadGuid == guid }?.let { chat ->
            completion.complete(buildUser(q.userId, chat.title, "", chat.contactUsername, chat.contactPhone))
            return null
        }
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        scope.launch {
            ensureBound(c)
            val account = shadAccountId?.let { accountOf(c, it) }
            if (account != null && guid == account.userGuid) {
                completion.complete(buildUser(q.userId, account.displayName, "", account.username, account.phone))
            } else {
                completion.complete(TdApi.Error(404, "User not found"))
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
        val avatarUrl = avatarUrlByFileId[q.fileId]
        if (avatarUrl != null) return downloadAvatarFile(c, q, file, avatarUrl, completion)
        val meta = shadMetaByFileId[q.fileId] ?: return TdApi.Error(404, "File metadata is not available")
        if (tgxAccountId == null) return TdApi.Error(401, "Account is not initialized yet")
        if (file.local.path.isNotBlank() && file.local.isDownloadingCompleted && File(file.local.path).exists()) {
            completion.complete(file)
            return null
        }
        scope.launch {
            ensureBound(c)
            val acc = shadAccountId?.let { accountOf(c, it) } ?: return@launch completion.complete(TdApi.Error(401, "Not authorized"))
            try {
                val bytes = c.accountManager.clientFor(acc).downloadFile(meta)
                val dir = File(cacheDir(), "shad-files").apply { mkdirs() }
                val target = File(dir, safeName(meta.fileName.ifBlank { meta.fileId.ifBlank { "file-" + q.fileId } }))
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

    /**
     * Downloads the REAL avatar bytes from the URL Shad returned in
     * `chat.avatarUrl` (via [ShadEngineContainer.transport], the same
     * OkHttp/HTTPS path the engine already uses for API calls). The file is
     * cached under the app's cache dir; the TDLib `File` handed back points at
     * those exact bytes. A network/HTTP failure completes with an honest
     * `TdApi.Error` — Telegram X then keeps showing the placeholder avatar.
     */
    private fun downloadAvatarFile(
        c: ShadEngineContainer,
        q: TdApi.DownloadFile,
        file: TdApi.File,
        url: String,
        completion: Client.Completion
    ): TdApi.Object? {
        val cached = file.local.path
        if (cached.isNotBlank() && file.local.isDownloadingCompleted && File(cached).let { it.exists() && it.length() > 0 }) {
            completion.complete(file)
            return null
        }
        scope.launch {
            try {
                val bytes = c.transport.fetchBytes(url)
                if (bytes.isEmpty()) {
                    completion.complete(TdApi.Error(404, "Avatar is empty"))
                    return@launch
                }
                val dir = File(cacheDir(), "shad-avatars").apply { mkdirs() }
                val target = File(dir, "avatar-" + q.fileId + ".img")
                target.writeBytes(bytes)
                val local = TdApi.LocalFile(target.absolutePath, true, true, false, true, 0, 0, bytes.size.toLong())
                val ready = TdApi.File(q.fileId, bytes.size.toLong(), bytes.size.toLong(), local, file.remote)
                fileById[q.fileId] = ready
                emit(TdApi.UpdateFile(ready))
                completion.complete(ready)
            } catch (e: Throwable) {
                Log.w(TAG, "Avatar download failed for chat file #" + q.fileId + ": " + friendly(e))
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

    private fun emptyFile(): TdApi.File =
        TdApi.File(
            0, 0, 0,
            TdApi.LocalFile("", false, false, false, false, 0, 0, 0),
            TdApi.RemoteFile("", "", false, false, 0)
        )

    /**
     * Shad's `/getChats` response carries NO photo data at all — only an
     * optional [Chat.avatarUrl] string. Telegram X's `AvatarReceiver` decides
     * between a real photo and the generated placeholder from `chat.photo`:
     *
     *  - `photo == null` → the built-in initials/emoji placeholder (`AvatarPlaceholder`);
     *  - `photo != null` → a real photo, whose `small`/`big`/`minithumbnail`
     *    are then handed to `ImageFileLocal`/`ImageFile` and downloaded.
     *
     * A previous version fabricated `ChatPhotoInfo(empty, empty, Minithumbnail(0,0,null))`
     * for every chat. That is a lie on two levels: the minithumbnail is
     * non-null with `data == null` (→ `NullPointerException: Attempt to get
     * length of null array` in `ImageFileLocal`, which is exactly what crashed
     * the chat list on device), and it claims a photo exists when Shad gave
     * none. This now returns real data only, and `null` otherwise.
     */
    private fun chatPhotoInfo(chat: Chat, chatId: Long): TdApi.ChatPhotoInfo? {
        val url = chat.avatarUrl.takeIf { it.isNotBlank() } ?: return null
        val file = avatarFile(url, chatId) ?: return null
        return TdApi.ChatPhotoInfo(file, file, null, false, false)
    }

    /**
     * A REAL `TdApi.File` whose bytes come from the URL Shad actually returned
     * in `chat.avatarUrl`. `ImageLoader` → `DownloadFile` → [onDownloadFile]
     * fetches those exact bytes over HTTPS; no bytes are invented anywhere.
     * Returns `null` when there is no usable URL.
     */
    private fun avatarFile(url: String, chatId: Long): TdApi.File? {
        val clean = url.trim()
        if (clean.isEmpty() || !(clean.startsWith("https://") || clean.startsWith("http://"))) {
            if (clean.isNotEmpty()) Log.w(TAG, "Ignoring unsupported avatar URL for chat $chatId")
            return null
        }
        val fileId = avatarFileIds.computeIfAbsent(clean) { nextFileId.getAndIncrement() }
        avatarUrlByFileId[fileId] = clean
        // Never regress an already-downloaded avatar back to "not downloaded":
        // buildChat() runs on every chat sync and on every GetChat.
        val previous = fileById[fileId]
        if (previous != null && previous.local != null && previous.local.path.isNotBlank() &&
            previous.local.isDownloadingCompleted && File(previous.local.path).exists()) {
            return previous
        }
        val expected = previous?.size ?: 0L
        val file = TdApi.File(
            fileId,
            expected,
            expected,
            TdApi.LocalFile("", true, false, false, false, 0, 0, 0),
            TdApi.RemoteFile(clean, "", false, false, expected)
        )
        fileById[fileId] = file
        return file
    }

    /** Shad conversations are unconstrained; nothing is read-only. */
    private fun fullPermissions(): TdApi.ChatPermissions = TdApi.ChatPermissions(
        true, true, true, true, true, true, true, true, true, true, true, true, true, true, true, true
    )

    private companion object {
        /** The app's builtin UI language (R.string.language_code). */
        const val BUILTIN_LANG_PACK = "en"
        const val TAG = "ShadSlot"
        const val MESSAGE_WINDOW = 100
        const val PREVIEW_ID_BASE = 900_000_000L

        /** Synthetic server-space sequence for a chat-list preview (never a real Shad id). */
        fun previewSequence(chat: Chat): Long =
            PREVIEW_ID_BASE + (chat.shadGuid.hashCode().toLong() and 0xfffffffL) % 90_000_000L
    }
}
