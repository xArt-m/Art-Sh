package com.xart.sh.manager.messaging

import com.xart.sh.manager.accounts.AccountManager
import com.xart.sh.manager.core.AppResult
import com.xart.sh.manager.data.AppDatabase
import com.xart.sh.manager.core.PreferencesStore
import com.xart.sh.manager.data.Archive
import com.xart.sh.manager.data.Chat
import com.xart.sh.manager.data.Message
import com.xart.sh.manager.data.MessageStatus
import com.xart.sh.manager.data.MessageType
import com.xart.sh.manager.data.ShadAccount
import com.xart.sh.manager.data.AccountStatus
import com.xart.sh.manager.shad.ShadException
import com.xart.sh.manager.shad.ShadChatInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.UUID
import com.xart.sh.manager.shad.ShadMessageInfo
import com.xart.sh.manager.shad.ShadSocket
import com.xart.sh.manager.shad.ShadTransport
import kotlinx.coroutines.flow.first

/**
 * Account-aware messaging layer.
 *
 * The UI never talks to a single account: every operation carries the
 * owning accountId, and sends always go through THAT account's session.
 * Replies can never be sent from the wrong account.
 */
class MessagingRepository(
    private val db: AppDatabase,
    private val accounts: AccountManager,
    private val notifier: ChatNotifier? = null,
    private val prefs: PreferencesStore? = null,
    /** Transport used only to read the discovered `default_sockets` host list. */
    private val transport: ShadTransport? = null
) {
    /**
     * Bridge implemented by the app layer (Android notifications are a UI concern).
     * The engine calls it only for genuinely new incoming messages.
     */
    interface ChatNotifier {
        /**
         * Posts one REAL incoming-message notification.
         *
         * [messageId] is the Shad server message id — it is the third part of
         * the dedup key (`account|chat|message`) and lets a tap open the exact
         * chat. [chatGuid] is the chat's server object guid. [unreadCount] is
         * the chat's real server unread count (0 when unknown).
         */
        fun showMessageNotification(
            accountId: String,
            chatGuid: String,
            messageId: String,
            senderName: String,
            chatTitle: String,
            accountLabel: String,
            preview: String,
            unreadCount: Int,
            showPreview: Boolean,
            vibration: Boolean,
            sound: Boolean
        )
    }

    // ---------- unified inbox ----------

    fun observeChats(archive: Int = Archive.MAIN): Flow<List<Chat>> =
        db.chatDao().observeByArchive(archive)

    fun observeSearch(query: String): Flow<List<Chat>> =
        db.chatDao().search(query.trim())

    fun observeMessages(chatId: String): Flow<List<Message>> =
        db.messageDao().observeByChat(chatId)

    suspend fun chatById(id: String): Chat? = db.chatDao().byId(id)

    fun observeChat(id: String): Flow<Chat?> = db.chatDao().observeById(id)

    suspend fun accountById(id: String): ShadAccount? = db.accountDao().byId(id)

    // ---------- archive ----------

    suspend fun moveToArchive(chatId: String, archive: Int) =
        db.chatDao().setArchive(chatId, archive)

    suspend fun restoreToMain(chatId: String) = moveToArchive(chatId, Archive.MAIN)

    /** Batch archive move (multi-select). Local organization only. */
    suspend fun moveChatsToArchive(chatIds: List<String>, archive: Int) {
        for (id in chatIds) db.chatDao().setArchive(id, archive)
    }

    suspend fun setMuted(chatIds: List<String>, muted: Boolean) {
        for (id in chatIds) {
            val chat = db.chatDao().byId(id) ?: continue
            db.chatDao().upsert(chat.copy(isMuted = muted))
        }
    }

    /** Returns how many deletions the SERVER rejected (honest failures). */
    suspend fun deleteConversations(chatIds: List<String>): Int {
        var failures = 0
        for (id in chatIds) {
            if (deleteConversation(id) is AppResult.Err) failures++
        }
        return failures
    }

    /** Batch mark-read: each chat is seen-marked on the server (parallel, bounded); local state changes only after server confirmation. */
    suspend fun markReadBatch(chatIds: List<String>) {
        coroutineScope {
            val sem = Semaphore(5)
            chatIds.map { id ->
                async { sem.withPermit { runCatching { markRead(id) } } }
            }.awaitAll()
        }
    }

    /**
     * Real server-side history deletion via Shad `deleteChatHistory`
     * (darkob parity), executed with the owning account. Local rows are
     * removed ONLY after the server confirms — on failure nothing changes
     * locally and the error is returned. Channels are rejected by the API
     * itself, so they fail honestly instead of a fake local-only delete.
     */
    suspend fun deleteConversation(chatId: String): AppResult<Unit> {
        val chat = db.chatDao().byId(chatId) ?: return AppResult.Err("گفتگو یافت نشد.")
        val acc = db.accountDao().byId(chat.accountId) ?: return AppResult.Err("حساب متصل نیست.")
        if (chat.shadGuid.startsWith("c0")) {
            return AppResult.Err("حذف تاریخچه در کانال توسط شاد پشتیبانی نمی‌شود.")
        }
        val client = accounts.clientFor(acc)
        val lastId = try {
            client.getMessages(chat.shadGuid, 1).firstOrNull()?.messageId
                ?: db.messageDao().recent(chatId, 1).firstOrNull()?.shadMessageId
        } catch (e: ShadException) {
            db.messageDao().recent(chatId, 1).firstOrNull()?.shadMessageId
        }
        if (lastId.isNullOrBlank()) {
            // Server history is empty: local cleanup matches server truth.
            db.messageDao().deleteByChat(chatId)
            db.chatDao().deleteById(chatId)
            return AppResult.Ok(Unit)
        }
        return try {
            client.deleteChatHistory(chat.shadGuid, lastId)
            db.messageDao().deleteByChat(chatId)
            db.chatDao().deleteById(chatId)
            AppResult.Ok(Unit)
        } catch (e: ShadException) {
            AppResult.Err("حذف در شاد انجام نشد: ${e.message ?: "خطای سرور"}")
        }
    }

    /**
     * Mark a chat read in Shad for real: resolve the last message from
     * the server, call `seenChats` with the OWNING account, and only
     * after the server confirms clear the local unread state. Any
     * failure leaves local state untouched and returns the error —
     * "read" is never shown on a guess. (The old code called a
     * nonexistent `markRead` RPC and unconditionally marked local read;
     * the server ignored it and unread returned on the next sync.)
     */
    suspend fun markRead(chatId: String): AppResult<Unit> {
        val chat = db.chatDao().byId(chatId) ?: return AppResult.Err("گفتگو یافت نشد.")
        val acc = db.accountDao().byId(chat.accountId) ?: return AppResult.Err("حساب متصل نیست.")
        val client = accounts.clientFor(acc)
        var fetchOk = true
        val serverLast = try {
            client.getMessages(chat.shadGuid, 1).firstOrNull()?.messageId
        } catch (e: ShadException) {
            fetchOk = false
            null
        }
        val localLast = db.messageDao().recent(chatId, 1).firstOrNull()?.shadMessageId
        val lastId = serverLast?.takeIf { it.isNotBlank() }
            ?: localLast?.takeIf { it.isNotBlank() }
        if (lastId.isNullOrBlank()) {
            if (!fetchOk) {
                return AppResult.Err("دریافت آخرین پیام از سرور ناموفق بود؛ وضعیت خوانده‌شدن تغییر نکرد.")
            }
            // The server confirms this chat has no messages: nothing to mark.
            db.chatDao().markRead(chatId)
            return AppResult.Ok(Unit)
        }
        return try {
            client.seenChats(chat.shadGuid, lastId)
            db.chatDao().markRead(chatId)
            db.messageDao().markChatIncomingRead(chatId)
            AppResult.Ok(Unit)
        } catch (e: ShadException) {
            AppResult.Err("خوانده‌شدن در شاد ثبت نشد: ${e.message ?: "خطای سرور"}")
        }
    }

    // ---------- sync (per account, isolated) ----------

    private suspend fun upsertChat(account: ShadAccount, c: ShadChatInfo) {
        val id = "${account.id}:${c.guid}"
        val existing = db.chatDao().byId(id)
        db.chatDao().upsert(
            Chat(
                id = id,
                accountId = account.id,
                shadGuid = c.guid,
                title = c.title.ifBlank { existing?.title ?: c.guid },
                avatarUrl = c.avatarUrl.ifBlank { existing?.avatarUrl ?: "" },
                isGroup = c.isGroup,
                isChannel = c.isChannel,
                lastMessage = c.lastMessage.ifBlank { existing?.lastMessage ?: "" },
                lastMessageAt = if (c.lastMessageAt > 0) c.lastMessageAt else existing?.lastMessageAt ?: 0L,
                unreadCount = c.unreadCount,
                archive = existing?.archive ?: Archive.MAIN,
                lastMessageStatus = existing?.lastMessageStatus ?: MessageStatus.SENT,
                contactPhone = c.contactPhone.ifBlank { existing?.contactPhone ?: "" },
                contactUsername = c.contactUsername.ifBlank { existing?.contactUsername ?: "" }
            )
        )
    }

    /** Pull chats + recent history for ONE account. Failures stay local. */
    suspend fun syncAccount(account: ShadAccount): AppResult<Unit> {
        return try {
            val client = accounts.clientFor(account)
            // Stream pages: the inbox fills progressively instead of
            // waiting for the whole pagination to finish first.
            val chats = ArrayList<ShadChatInfo>()
            client.getChats { page ->
                chats += page
                for (c in page) upsertChat(account, c)
            }
            // History for the most recent chats — fetched in parallel
            // (bounded) so the first screenful is ready almost at once.
            coroutineScope {
                val sem = Semaphore(5)
                chats.sortedByDescending { it.lastMessageAt }.take(12)
                    .map { c ->
                        async {
                            sem.withPermit {
                                runCatching { syncHistory(account, c.guid, limit = 30) }
                            }
                        }
                    }.awaitAll()
            }
            db.accountDao().upsert(account.copy(lastSyncAt = System.currentTimeMillis()))
            // A successful sync proves this session is live: open the REAL
            // Shad WebSocket so a new message wakes us immediately instead of
            // waiting for the next poll. Failures here never fail the sync.
            runCatching { startRealtime(account) }
            AppResult.Ok(Unit)
        } catch (e: ShadException) {
            if (e is ShadException.Auth) {
                // Session expired/rejected: mark only THIS account.
                runCatching { accounts.setStatus(account.id, AccountStatus.DISCONNECTED) }
            }
            AppResult.Err(e.message ?: "همگام‌سازی ناموفق بود.")
        }
    }

    /** Sync every connected account in parallel (independent sessions). */
    suspend fun syncAllAccounts() {
        val list = accounts.accounts()
        supervisorScope {
            list.map { acc -> async { runCatching { syncAccount(acc) } } }.awaitAll()
        }
    }

    /** True when the inbox should refresh on screen entry (stale or never synced). */
    suspend fun needsSync(): Boolean {
        val list = accounts.accounts()
        if (list.isEmpty()) return false
        val cutoff = System.currentTimeMillis() - 3 * 60 * 1000L
        return list.any { it.lastSyncAt < cutoff }
    }

    /**
     * Smart light poll for the foreground loop: ONE first-page getChats
     * per account (recently active chats) + history only for chats that
     * actually changed. Deliberately built on the proven getChats
     * primitive — NOT getChatsUpdates, whose state is an epoch timestamp
     * and whose response is an event stream for WebSocket recovery
     * (darkob), not a chat list. Full [syncAccount] on resume/manual/
     * periodic/worker remains the safety net, so nothing is missed.
     */
    suspend fun pollUpdates(account: ShadAccount): AppResult<Unit> {
        return try {
            val client = accounts.clientFor(account)
            val page = client.getChatsFirstPage()
            val changed = ArrayList<String>()
            for (c in page) {
                val existing = db.chatDao().byId("${account.id}:${c.guid}")
                if (existing == null || existing.lastMessageAt != c.lastMessageAt ||
                    existing.unreadCount != c.unreadCount || existing.lastMessage != c.lastMessage
                ) {
                    changed += c.guid
                }
                upsertChat(account, c)
            }
            if (changed.isNotEmpty()) {
                coroutineScope {
                    val sem = Semaphore(3)
                    changed.take(5).map { guid ->
                        async { sem.withPermit { runCatching { syncHistory(account, guid, limit = 30) } } }
                    }.awaitAll()
                }
            }
            db.accountDao().upsert(account.copy(lastSyncAt = System.currentTimeMillis()))
            AppResult.Ok(Unit)
        } catch (e: ShadException) {
            if (e is ShadException.Auth) {
                runCatching { accounts.setStatus(account.id, AccountStatus.DISCONNECTED) }
            }
            AppResult.Err(e.message ?: "به‌روزرسانی ناموفق بود.")
        }
    }

    /** Light-poll every account in parallel; failures stay isolated. */
    suspend fun pollAllAccounts() {
        val list = accounts.accounts()
        supervisorScope {
            list.map { acc -> async { runCatching { pollUpdates(acc) } } }.awaitAll()
        }
    }

    // ------------------------------------------------------------------
    // Real-time wake-up channel (Shad WebSocket)
    // ------------------------------------------------------------------

    private val sockets = java.util.concurrent.ConcurrentHashMap<String, ShadSocket>()

    /** Repository-owned scope for real-time wake-ups (survives per-call scope). */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * In-app listeners woken for every REAL socket frame, keyed by account.
     * The Telegram X adapter registers here so the visible chat updates at
     * once; the listener still re-reads the server (never trusts the frame).
     */
    private val realtimeListeners = java.util.concurrent.ConcurrentHashMap<String, () -> Unit>()

    /** Registers the in-app wake-up for an account (the TGX slot). */
    fun setRealtimeListener(accountId: String, listener: () -> Unit) {
        realtimeListeners[accountId] = listener
    }

    fun clearRealtimeListener(accountId: String) {
        realtimeListeners.remove(accountId)
    }

    /**
     * Opens the REAL Shad WebSocket for one account. A socket frame is only a
     * WAKE-UP: it never creates state — on any frame the account is re-read
     * from the server with the same [pollUpdates] path (so nothing can appear
     * that Shad did not actually return, and a bogus/unknown frame is inert).
     */
    fun startRealtime(account: ShadAccount) {
        if (sockets.containsKey(account.id)) return
        val token = accounts.authFor(account)
        if (token.isBlank()) return
        val wasEmpty = sockets.isEmpty()
        val sock = ShadSocket(
            auth = token,
            urls = runCatching { transport?.socketUrls ?: emptyList() }.getOrDefault(emptyList()),
            onFrame = { _ ->
                scope.launch {
                    // Real server re-read (the frame itself is never trusted as
                    // state), then wake the visible UI so it refreshes at once.
                    runCatching { pollUpdates(account) }
                    runCatching { realtimeListeners[account.id]?.invoke() }
                }
            }
        )
        sockets[account.id] = sock
        sock.start()
        if (wasEmpty) runCatching { onRealtimeStarted?.invoke() }
    }

    /** Closes the account's socket (logout / removal). */
    fun stopRealtime(accountId: String) {
        sockets.remove(accountId)?.stop()
        if (sockets.isEmpty()) runCatching { onRealtimeStopped?.invoke() }
    }

    /** Closes every socket (engine shutdown). */
    fun stopAllRealtime() {
        val all = sockets.values.toList()
        sockets.clear()
        all.forEach { runCatching { it.stop() } }
        if (all.isNotEmpty()) runCatching { onRealtimeStopped?.invoke() }
    }

    /** True when the account currently has a live socket object. */
    fun hasRealtime(accountId: String): Boolean = sockets.containsKey(accountId)

    /**
     * Optional app-layer hooks: called when the FIRST socket opens and when the
     * LAST one closes. The app starts/stops its background service here so a
     * connected socket is not killed the moment the app is backgrounded.
     */
    var onRealtimeStarted: (() -> Unit)? = null
    var onRealtimeStopped: (() -> Unit)? = null

    suspend fun syncHistory(account: ShadAccount, chatGuid: String, limit: Int = 50) {
        val client = accounts.clientFor(account)
        val chatId = "${account.id}:$chatGuid"
        val messages = client.getMessages(chatGuid, limit)
        // Incoming rows first seen in this sync follow the server's own
        // per-chat unread count: when Shad reports 0 unread these were
        // already seen-marked (e.g. by our own confirmed seenChats) and
        // must not resurrect as unread after a refresh. Unknown chat
        // row -> assume unread (never falsely READ).
        val incomingStatus = if ((db.chatDao().byId(chatId)?.unreadCount ?: 1) == 0) {
            MessageStatus.READ
        } else {
            MessageStatus.SENT
        }
        val freshIncoming = ArrayList<ShadMessageInfo>()
        for (m in messages) {
            // A message without a server id can never be seen-marked,
            // deleted or deduped; skip it rather than invent an identity.
            if (m.messageId.isBlank()) continue
            val id = "${account.id}:${m.messageId}"
            val existing = db.messageDao().byId(id)
            // Server truth only — no invented states. Audited across
            // darkob, aioshad and Esi098/Shad-api: Shad's getMessages
            // payload carries NO per-message delivered/read marker for
            // own messages (the protocol's only read signal is the
            // channel view-count RPC). So a server-listed own message
            // is SENT, never DELIVERED/READ on a guess. Incoming rows
            // keep their locally confirmed state; first-seen incoming
            // rows follow the server unread count computed above.
            val status = when {
                m.isMine -> MessageStatus.SENT
                existing != null -> existing.status
                else -> incomingStatus
            }
            db.messageDao().insertIgnore(
                Message(
                    id = id,
                    chatId = chatId,
                    accountId = account.id,
                    shadMessageId = m.messageId,
                    senderGuid = m.senderGuid,
                    isMine = m.isMine,
                    type = mapType(m.type),
                    text = m.text,
                    timestamp = m.timestamp,
                    replyToId = m.replyToId,
                    fileId = m.fileId,
                    fileName = m.fileName,
                    mimeType = m.mimeType,
                    fileSize = m.fileSize,
                    status = status
                )
            )
            if (existing == null && !m.isMine) freshIncoming += m
        }
        val newest = messages.maxByOrNull { it.timestamp }
        if (newest != null && newest.timestamp > 0) {
            val chat = db.chatDao().byId(chatId)
            if (chat != null && newest.timestamp >= chat.lastMessageAt) {
                db.chatDao().upsert(
                    chat.copy(
                        lastMessage = newest.text.ifBlank { chat.lastMessage },
                        lastMessageAt = newest.timestamp,
                        // No verified own-message read signal exists, so
                        // the list preview never shows a read tick.
                        lastMessageStatus = MessageStatus.SENT
                    )
                )
            }
        }
        notifyFreshIncoming(account, chatId, freshIncoming)
    }

    /**
     * Notify for genuinely new incoming messages (first time this device
     * sees them): one notification per chat per sync with the latest
     * text, naming the owning account. Suppressed when notifications are
     * off in settings, the chat is muted, the chat is currently open, on
     * an account's first sync (backlog), or for stale history.
     */
    private suspend fun notifyFreshIncoming(
        account: ShadAccount,
        chatId: String,
        fresh: List<ShadMessageInfo>
    ) {
        val notify = notifier ?: return
        if (fresh.isEmpty()) return
        if (account.lastSyncAt <= 0L) return
        if (com.xart.sh.manager.core.OpenChatTracker.openChatId == chatId) return
        val chat = db.chatDao().byId(chatId) ?: return
        if (chat.isMuted) return
        val now = System.currentTimeMillis()
        val recent = fresh.filter {
            it.timestamp >= now - 15 * 60 * 1000L &&
                it.timestamp >= account.lastSyncAt - 2 * 60 * 1000L
        }
        if (recent.isEmpty()) return
        val store = prefs ?: return
        if (!store.notifications.first()) return
        if (!store.notificationsForAccount(account.id).first()) return
        val showPreview = store.notificationPreview.first()
        val vibration = store.notificationVibration.first()
        val sound = store.notificationSound.first()
        val latest = recent.maxByOrNull { it.timestamp } ?: return
        if (latest.messageId.isBlank()) return
        // The dedup key is the REAL message identity: the same
        // account+chat+message id is announced exactly once — across a second
        // sync, a worker re-run, a reconnect or an app restart (the ledger is
        // persisted). Nothing is ever announced twice, and nothing invented.
        if (!store.claimNotification(account.id, chat.shadGuid, latest.messageId)) return
        notify.showMessageNotification(
            accountId = account.id,
            chatGuid = chat.shadGuid,
            messageId = latest.messageId,
            senderName = chat.title.ifBlank { latest.senderGuid },
            chatTitle = chat.title,
            accountLabel = account.phone,
            preview = latest.text.ifBlank { "پیام جدید" },
            unreadCount = chat.unreadCount,
            showPreview = showPreview,
            vibration = vibration,
            sound = sound
        )
    }

    // ---------- Saved Messages (independent real Shad implementation) ----------

    /**
     * Shad treats messages sent to the account's own `user_guid` as
     * Saved Messages. This creates/returns a real conversation row owned by
     * [account] so it appears in the unified inbox with correct ownership,
     * and loads real history from Shad (never local-only fake messages).
     */
    suspend fun savedMessagesChat(account: ShadAccount): AppResult<Chat> {
        val guid = account.userGuid
        if (guid.isBlank()) {
            return AppResult.Err("شناسه شاد حساب در دسترس نیست؛ ابتدا حساب را مجدداً متصل کنید.")
        }
        val id = "${account.id}:$guid"
        val existing = db.chatDao().byId(id)
        if (existing != null) return AppResult.Ok(existing)
        val chat = Chat(
            id = id,
            accountId = account.id,
            shadGuid = guid,
            title = "پیام‌های ذخیره‌شده",
            lastMessageAt = account.lastSyncAt,
            contactPhone = account.phone
        )
        db.chatDao().upsert(chat)
        syncSavedMessages(account)
        return AppResult.Ok(db.chatDao().byId(id) ?: chat)
    }

    /** Fetches genuine Saved Messages history from Shad for [account]. */
    suspend fun syncSavedMessages(account: ShadAccount, limit: Int = 50) {
        if (account.userGuid.isBlank()) return
        syncHistory(account, account.userGuid, limit)
    }

    // ---------- operations (always via the owning account) ----------

    suspend fun sendText(chatId: String, text: String, replyTo: Message? = null): AppResult<Message> {
        val chat = db.chatDao().byId(chatId) ?: return AppResult.Err("گفتگو یافت نشد.")
        val account = db.accountDao().byId(chat.accountId) ?: return AppResult.Err("حساب متصل نیست.")
        val local = Message(
            id = "local:${UUID.randomUUID()}",
            chatId = chatId,
            accountId = account.id,
            isMine = true,
            text = text,
            timestamp = System.currentTimeMillis(),
            replyToId = replyTo?.shadMessageId,
            replyToText = replyTo?.text,
            replyToSender = if (replyTo?.isMine == true) "شما" else chat.title,
            status = MessageStatus.SENDING
        )
        db.messageDao().upsert(local)
        val client = accounts.clientFor(account)
        return try {
            val serverId = client.sendMessage(chat.shadGuid, text, replyTo?.shadMessageId)
            db.messageDao().deleteById(local.id)
            val sent = local.copy(id = "${account.id}:$serverId", shadMessageId = serverId, status = MessageStatus.SENT)
            db.messageDao().upsert(sent)
            db.chatDao().upsert(chat.copy(lastMessage = text, lastMessageAt = sent.timestamp, lastMessageStatus = MessageStatus.SENT))
            AppResult.Ok(sent)
        } catch (e: ShadException) {
            // Timeout ambiguity: the server may have accepted the message
            // while the response was lost. Verify against fresh history
            // before marking FAILED, so a manual re-send can never create
            // a silent duplicate. Only for network errors (definite
            // server rejections can't have arrived).
            if (e is ShadException.Network) {
                val arrived = runCatching {
                    client.getMessages(chat.shadGuid, 5).firstOrNull { m ->
                        m.isMine && m.text == text &&
                            kotlin.math.abs(m.timestamp - local.timestamp) < 120_000L
                    }
                }.getOrNull()
                if (arrived != null && arrived.messageId.isNotBlank()) {
                    db.messageDao().deleteById(local.id)
                    val sent = local.copy(
                        id = "${account.id}:${arrived.messageId}",
                        shadMessageId = arrived.messageId,
                        status = MessageStatus.SENT
                    )
                    db.messageDao().upsert(sent)
                    db.chatDao().upsert(
                        chat.copy(
                            lastMessage = text,
                            lastMessageAt = sent.timestamp,
                            lastMessageStatus = MessageStatus.SENT
                        )
                    )
                    return AppResult.Ok(sent)
                }
            }
            db.messageDao().setStatus(local.id, MessageStatus.FAILED)
            AppResult.Err(e.message ?: "ارسال ناموفق بود.")
        }
    }

    suspend fun deleteMessage(message: Message): AppResult<Unit> {
        val account = db.accountDao().byId(message.accountId) ?: return AppResult.Err("حساب متصل نیست.")
        val chat = db.chatDao().byId(message.chatId) ?: return AppResult.Err("گفتگو یافت نشد.")
        return try {
            accounts.clientFor(account).deleteMessages(chat.shadGuid, listOf(message.shadMessageId))
            db.messageDao().markDeleted(message.id)
            AppResult.Ok(Unit)
        } catch (e: ShadException) {
            AppResult.Err(e.message ?: "حذف ناموفق بود.")
        }
    }

    suspend fun editMessage(message: Message, newText: String): AppResult<Unit> {
        val account = db.accountDao().byId(message.accountId) ?: return AppResult.Err("حساب متصل نیست.")
        val chat = db.chatDao().byId(message.chatId) ?: return AppResult.Err("گفتگو یافت نشد.")
        return try {
            accounts.clientFor(account).editMessage(chat.shadGuid, message.shadMessageId, newText)
            db.messageDao().setText(message.id, newText)
            AppResult.Ok(Unit)
        } catch (e: ShadException) {
            AppResult.Err(e.message ?: "ویرایش پشتیبانی نمی‌شود.")
        }
    }

    suspend fun forwardMessage(message: Message, toChatId: String): AppResult<Unit> {
        val account = db.accountDao().byId(message.accountId) ?: return AppResult.Err("حساب متصل نیست.")
        val from = db.chatDao().byId(message.chatId) ?: return AppResult.Err("گفتگو یافت نشد.")
        val to = db.chatDao().byId(toChatId) ?: return AppResult.Err("مقصد یافت نشد.")
        if (to.accountId != account.id) {
            return AppResult.Err("بازنشر فقط بین گفتگوهای همان حساب ممکن است.")
        }
        return try {
            accounts.clientFor(account).forwardMessage(from.shadGuid, message.shadMessageId, to.shadGuid)
            AppResult.Ok(Unit)
        } catch (e: ShadException) {
            AppResult.Err(e.message ?: "بازنشر ناموفق بود.")
        }
    }

    suspend fun setMuted(chatId: String, muted: Boolean) {
        val chat = db.chatDao().byId(chatId) ?: return
        db.chatDao().upsert(chat.copy(isMuted = muted))
    }

    suspend fun sendFile(
        chatId: String,
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        caption: String = ""
    ): AppResult<Unit> {
        val chat = db.chatDao().byId(chatId) ?: return AppResult.Err("گفتگو یافت نشد.")
        val account = db.accountDao().byId(chat.accountId) ?: return AppResult.Err("حساب متصل نیست.")
        if (bytes.size > 100 * 1024 * 1024) return AppResult.Err("حجم فایل بیش از حد مجاز شاد (۱۰۰ مگابایت) است.")
        return try {
            val client = accounts.clientFor(account)
            val meta = client.uploadFile(bytes, fileName, mimeType)
            client.sendFile(chat.shadGuid, meta, caption)
            AppResult.Ok(Unit)
        } catch (e: ShadException) {
            AppResult.Err(e.message ?: "ارسال فایل ناموفق بود.")
        }
    }

    suspend fun downloadMessageFile(message: Message): ByteArray? {
        val account = db.accountDao().byId(message.accountId) ?: return null
        if (message.fileId.isBlank()) return null
        return try {
            accounts.clientFor(account).downloadFile(
                com.xart.sh.manager.shad.ShadFileMeta(
                    fileId = message.fileId,
                    fileName = message.fileName,
                    mimeType = message.mimeType,
                    size = message.fileSize
                )
            )
        } catch (e: ShadException) {
            null
        }
    }

    suspend fun reactToMessage(message: Message, emoji: String): AppResult<Unit> {
        val account = db.accountDao().byId(message.accountId)
            ?: return AppResult.Err("حساب متصل نیست.")
        val chat = db.chatDao().byId(message.chatId)
            ?: return AppResult.Err("گفتگو یافت نشد.")
        return try {
            accounts.clientFor(account).sendReaction(chat.shadGuid, message.shadMessageId, emoji)
            AppResult.Ok(Unit)
        } catch (e: ShadException) {
            AppResult.Err(e.message ?: "ثبت واکنش ناموفق بود.")
        }
    }

    private fun mapType(raw: String): MessageType = when (raw.lowercase()) {
        "image", "photo" -> MessageType.IMAGE
        "video" -> MessageType.VIDEO
        "voice" -> MessageType.VOICE
        "audio" -> MessageType.AUDIO
        "document", "file" -> MessageType.DOCUMENT
        "sticker" -> MessageType.STICKER
        "location" -> MessageType.LOCATION
        else -> MessageType.TEXT
    }
}
