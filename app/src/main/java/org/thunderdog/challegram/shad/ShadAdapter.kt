@file:Suppress("unused", "UNUSED_PARAMETER", "DEPRECATION")

package org.thunderdog.challegram.shad

import androidx.annotation.AnyThread
import com.xart.sh.manager.core.AppResult
import com.xart.sh.manager.data.ShadAccount
import com.xart.sh.manager.shad.ShadEngineContainer
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * xArt Sh 1.11 — Shad Adapter.
 *
 * The single place where Telegram X's TDLib-shaped inbox (drawer, chat list,
 * message page, profiles, settings) is fed from the REAL Shad engine
 * ([ShadEngineContainer]) and where user actions reach the REAL Shad server
 * through [com.xart.sh.manager.messaging.MessagingRepository].
 *
 * Deployment:
 *  - [install] is called once from [org.thunderdog.challegram.BaseApplication.onCreate]
 *    (see [ShadBootstrap.install]).
 *  - It installs itself as [Client.Dispatcher]. Every [Client] created by
 *    Telegram X's `Tdlib` class gets a slot id, and every TdApi request
 *    arriving on that slot is answered here.
 *  - One [ShadSlot] exists per TGX client. Each slot owns its own auth state
 *    machine and its own Shad account binding (via
 *    `AccountManager.clientFor(account)`), so accounts stay completely
 *    independent — login, sync, send, logout.
 *
 * Slot ↔ Shad account binding
 * ----------------------------
 * Telegram X identifies accounts by integer `accountId` (0,1,2,…) and stores
 * that index in its own binary config. It recreates the `Client` object for an
 * account whenever it closes it, so a freshly registered client does NOT
 * reliably equal the account index. The one stable handshake Telegram X makes
 * for a client is `SetTdlibParameters`, whose `databaseDirectory` is
 * `…/tdlib` for account 0 and `…/tdlib<N>` for account N
 * (`TdlibManager.getTdlibDirectory(accountId, …)`). Telegram X instances are
 * created sequentially (account 0 first), so the N-th non-service client we
 * see owns `TdlibAccount.id == N` and is bound to the N-th Shad account in
 * creation order. Once bound, a slot stays bound for the process lifetime and
 * the binding is keyed by the TGX account index, so a recreated client for the
 * same account rebinds to the SAME Shad account.
 *
 * Honesty rules:
 *  - Nothing here fabricates a server confirmation. A message sent to the
 *    Shad server is SENT only after `sendMessage` returned its real id; a
 *    failed send surfaces `MessageSendingStateFailed` with the real error.
 *  - A chat is marked read only after `seenChats` succeeded.
 *  - Capabilities Shad has no API for (folders, secret chats, VoIP, bots,
 *    emoji reactions, stories, gifts, Telegram-only settings …) answer a
 *    controlled [org.drinkless.tdlib.TdApi.Error] with code 501 and a
 *    readable message — never a fake success.
 */
object ShadAdapter : Client.Dispatcher {

    // ------------------------------------------------------------------
    // Installation & slots
    // ------------------------------------------------------------------

    @Volatile private var engine: ShadEngineContainer? = null
    @Volatile private var appContextRef: android.content.Context? = null
    private val slotCounter = AtomicInteger(0)
    private val slots = ConcurrentHashMap<Int, ShadSlot>()

    /** TGX account index -> Shad account id. Survives client recreation. */
    private val accountIdToShadId = ConcurrentHashMap<Int, String>()
    /** TGX account index -> slot currently bound to it. */
    private val accountIdToSlot = ConcurrentHashMap<Int, Int>()

    /** Called once from BaseApplication.onCreate before TdlibManager starts. */
    @JvmStatic
    fun install(container: ShadEngineContainer?, appContext: android.content.Context? = null) {
        engine = container
        if (appContext != null) appContextRef = appContext.applicationContext
        Client.setDispatcher(this)
    }

    /** Application context (for cache dirs used by downloaded Shad files). */
    internal val appContext: android.content.Context? get() = appContextRef

    @JvmStatic
    fun engineOrNull(): ShadEngineContainer? = engine

    @AnyThread
    override fun registerAccount(): Int = slotCounter.getAndIncrement()

    override fun unregisterAccount(slotId: Int) {
        val slot = slots.remove(slotId) ?: return
        val tgxAccountId = slot.tgxAccountId
        if (tgxAccountId != null && accountIdToSlot[tgxAccountId] == slotId) {
            accountIdToSlot.remove(tgxAccountId)
        }
        slot.dispose()
    }

    private fun slotFor(slotId: Int): ShadSlot =
        slots.getOrPut(slotId) { ShadSlot(slotId, this) }

    /** Called by Tdlib (through the local Client) for every request. */
    override fun dispatch(accountId: Int, query: TdApi.Function<*>, completion: Client.Completion): TdApi.Object? {
        val container = engine
            ?: return TdApi.Error(503, "Shad engine is not ready yet")
        return slotFor(accountId).handle(container, query, completion)
    }

    // ------------------------------------------------------------------
    // Account binding (called from ShadSlot on the TDLib thread)
    // ------------------------------------------------------------------

    /**
     * Called by a slot when Telegram X asks for information about the account
     * behind it (`GetMe`, `LoadChats`, `GetChats`, `GetOption("my_id")` …).
     *
     * If the slot is not bound yet, this resolves the TGX account index from
     * the [SetTdlibParameters] directory it stored, then binds to the Shad
     * account with that index (creation order). Returns null when no Shad
     * account exists for the index (i.e. the account is not logged in yet).
     */
    internal fun shadAccountFor(container: ShadEngineContainer, tgxAccountId: Int): ShadAccount? {
        accountIdToShadId[tgxAccountId]?.let { knownId ->
            val known = runBlocking { runCatching { container.accountManager.accounts() }.getOrDefault(emptyList()) }
                .firstOrNull { it.id == knownId }
            if (known != null) return known
            accountIdToShadId.remove(tgxAccountId)
        }
        val list = runBlocking { runCatching { container.accountManager.accounts() }.getOrDefault(emptyList()) }
        val picked = list.getOrNull(tgxAccountId) ?: return null
        accountIdToShadId[tgxAccountId] = picked.id
        return picked
    }

    internal fun bindAccount(tgxAccountId: Int, shadAccountId: String) {
        accountIdToShadId[tgxAccountId] = shadAccountId
    }

    internal fun unbindAccount(tgxAccountId: Int, shadAccountId: String) {
        if (accountIdToShadId[tgxAccountId] == shadAccountId) {
            accountIdToShadId.remove(tgxAccountId)
        }
    }

    /**
     * Reverse of the slot↔account binding: the TGX account index owning a
     * given Shad account id, or null when that account is not bound yet.
     * Used by notifications to open the right TGX account on tap.
     */
    @JvmStatic
    fun tgxAccountFor(shadAccountId: String): Int? {
        for ((tgx, shadId) in accountIdToShadId) {
            if (shadId == shadAccountId) return tgx
        }
        return null
    }

    /**
     * The real TGX chat id for a Shad chat guid on the given account, using
     * the same id allocation as [ShadSlot.chatIdFor] (so it points at the
     * exact row the app shows). Returns 0 when the account is not bound.
     */
    /**
     * The real TGX chat id for a Shad chat guid, resolved from the LIVE slot
     * that published it (a fresh [ShadIds] would allocate a different id, so
     * the slot's own mapping is the only correct source). 0 when that slot is
     * not bound or the chat is not in its list yet.
     */
    @JvmStatic
    fun tdChatIdFor(shadAccountId: String, chatGuid: String): Long {
        if (chatGuid.isBlank()) return 0L
        val tgxAccountId = tgxAccountFor(shadAccountId) ?: return 0L
        val slotId = accountIdToSlot[tgxAccountId] ?: return 0L
        val slot = slots[slotId] ?: return 0L
        return slot.chatIdForGuid(chatGuid)
    }

    internal fun slotForAccount(tgxAccountId: Int): Int? = accountIdToSlot[tgxAccountId]

    internal fun markSlotForAccount(tgxAccountId: Int, slotId: Int) {
        accountIdToSlot[tgxAccountId] = slotId
    }

    // ------------------------------------------------------------------
    // Synchronous local-only answers (Client.execute, never network)
    // ------------------------------------------------------------------

    /** Called by Client.execute on the calling thread — must never block on network. */
    override fun dispatchSync(query: TdApi.Function<*>): TdApi.Object {
        return when (query) {
            is TdApi.GetFileMimeType -> TdApi.Text(mimeForPath(query.fileName))
            is TdApi.GetFileExtension -> TdApi.Text(extensionForMime(query.mimeType) ?: "")
            is TdApi.GetMarkdownText -> {
                // Shad text is plain text; return it unchanged (no formatting).
                TdApi.FormattedText(query.text.text, emptyArray())
            }
            is TdApi.GetTextEntities -> TdApi.TextEntities(emptyArray())
            is TdApi.GetCountryFlagEmoji -> TdApi.Text(countryFlagEmoji(query.countryCode))
            is TdApi.GetLogTags -> TdApi.LogTags().apply { tags = arrayOf("xart-shad") }
            is TdApi.GetLogVerbosityLevel -> TdApi.LogVerbosityLevel(0)
            is TdApi.GetLogTagVerbosityLevel -> TdApi.LogVerbosityLevel(0)
            is TdApi.SetLogVerbosityLevel, is TdApi.SetLogStream, is TdApi.SetLogTagVerbosityLevel,
            is TdApi.AddLogMessage -> TdApi.Ok()
            is TdApi.GetLanguagePackString -> TdApi.Error(404, "Language pack is local only")
            is TdApi.GetJsonValue -> TdApi.Error(404, "JSON is not handled by the Shad engine")
            is TdApi.GetJsonString -> TdApi.Text(query.jsonValue?.let { jsonToString(it) } ?: "{}")
            is TdApi.GetOption -> getOptionSync(query)
            is TdApi.GetPushReceiverId -> TdApi.Error(404, "Push receiver ids belong to Telegram; Shad has no push RPC")
            else -> TdApi.Error(501, "Not supported by Shad engine: ${query::class.java.simpleName}")
        }
    }

    /** `GetOption` through `Client.execute` (tgx.td.TdUtils and others). */
    private fun getOptionSync(query: TdApi.GetOption): TdApi.Object {
        return when (query.name) {
            "version" -> TdApi.OptionValueString("xart-shad-1.11")
            "commit_hash" -> TdApi.OptionValueString("shad-adapter")
            "commit_hash_full" -> TdApi.OptionValueString("xart-shad-1.11")
            "language_pack_id" -> TdApi.OptionValueString("fa")
            else -> TdApi.OptionValueEmpty()
        }
    }

    /** Region flag emoji from a 2-letter code — pure local, no network. */
    private fun countryFlagEmoji(countryCode: String?): String {
        val code = countryCode?.trim()?.uppercase().orEmpty()
        if (code.length != 2 || code[0] !in 'A'..'Z' || code[1] !in 'A'..'Z') return ""
        val base = 0x1F1E6 - 'A'.code
        return "${(base + code[0].code).toChar()}${(base + code[1].code).toChar()}"
    }

    /** Minimal JSON serializer for the JsonValue tree (GetJsonString). */
    private fun jsonToString(value: TdApi.JsonValue): String = when (value) {
        is TdApi.JsonValueNull -> "null"
        is TdApi.JsonValueBoolean -> value.value.toString()
        is TdApi.JsonValueNumber -> value.value.toString()
        is TdApi.JsonValueString -> "\"" + value.value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        is TdApi.JsonValueArray -> value.values.joinToString(",", "[", "]") { jsonToString(it) }
        is TdApi.JsonValueObject -> value.members.joinToString(",", "{", "}") { m ->
            "\"" + m.key.replace("\\", "\\\\").replace("\"", "\\\"") + "\":" + jsonToString(m.value)
        }
        else -> "null"
    }

    @JvmStatic
    internal fun mimeForPathStatic(path: String?): String = mimeForPath(path)

    private fun mimeForPath(path: String?): String {
        val ext = path?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "mp4" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "ogg", "opus" -> "audio/ogg"
            "pdf" -> "application/pdf"
            "txt" -> "text/plain"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
    }

    private fun extensionForMime(mime: String?): String? = when (mime?.lowercase()) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "video/mp4" -> "mp4"
        "audio/mpeg" -> "mp3"
        "audio/ogg" -> "ogg"
        "application/pdf" -> "pdf"
        "text/plain" -> "txt"
        "application/zip" -> "zip"
        else -> null
    }

    // ------------------------------------------------------------------
    // Shared helpers for slots
    // ------------------------------------------------------------------

    internal fun deliverUpdate(slot: Int, update: TdApi.Update) {
        Client.deliverUpdate(slot, update)
    }

    /** Parses the TGX account index out of a `SetTdlibParameters` directory. */
    internal fun tgxAccountIdFromDirectory(databaseDirectory: String?): Int? {
        val dir = databaseDirectory?.trimEnd('/') ?: return null
        val name = dir.substringAfterLast('/')
        if (!name.startsWith("tdlib")) return null
        val suffix = name.substring("tdlib".length)
        if (suffix.isEmpty()) return 0
        return suffix.toIntOrNull()
    }
}
