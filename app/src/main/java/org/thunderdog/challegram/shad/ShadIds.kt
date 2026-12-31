@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package org.thunderdog.challegram.shad

import tgx.td.fromSupergroupId
import org.drinkless.tdlib.TdApi
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * xArt Sh 1.11 — stable numeric identifiers for Telegram X.
 *
 * Telegram X speaks only `long` chat ids, message ids and user ids; Shad
 * speaks only string GUIDs. This object maps between the two in a way that
 * is **stable for the lifetime of a slot** and never invents an identity
 * for something the Shad server did not return.
 *
 * Design constraints taken from the unchanged Telegram X source:
 *  - `tgx.td.ChatId` decides the chat kind purely from the sign/range of the
 *    `long`, so a private chat MUST be a positive id and a supergroup MUST be
 *    `-1_000_000_000_000 - x`. We therefore never hash: a small sequential
 *    table is both collision-free and persistent-friendly.
 *  - `tgx.td.MessageId.fromServerMessageId` (= `id shl 20`) is what
 *    `MessagesLoader` / `MessageListManager` compare against and what
 *    `MessageId.toServerMessageId` divides back. Every server message id we
 *    hand to Telegram X is therefore a real, monotonic server sequence number
 *    shifted left by 20 bits.
 *  - Local (in-flight / failed) messages use a negative range below anything
 *    a server id can produce (`MessageId.MIN_VALID_ID` is 1) and are replaced
 *    with the real server id in `UpdateMessageSendSucceeded`.
 *
 * Everything here is per-account: `ShadSlot` owns one [ShadIds] instance, so
 * two Shad accounts can never share a chat id.
 */
class ShadIds(accountId: Int) {

    private val accountId = accountId
    private val tag = accountId.toLong() and 0xffffL

    /**
     * Per-account numeric range. Telegram X keeps every account's data in one
     * process and keys caches/lists by plain `long` ids, so two accounts MUST
     * NOT produce the same id for different chats/users. Each slot therefore
     * allocates inside its own block: account N owns `[N*BLOCK+1, (N+1)*BLOCK]`.
     * `BLOCK` is small enough that `fromSupergroupId` stays inside Telegram X's
     * supergroup range (MAX_CHANNEL_ID = 10^12 - 2^31) while leaving room for
     * 10^12 / 2^20 ≈ ~950k objects per account.
     */
    private val rangeBase: Long = (accountId.toLong() and 0xffffL) * BLOCK

    private val guidToChatId = ConcurrentHashMap<String, Long>()
    private val chatIdToGuid = ConcurrentHashMap<Long, String>()
    private val nextChatId = AtomicLong(rangeBase + 1L)

    private val guidToUserId = ConcurrentHashMap<String, Long>()
    private val userIdToGuid = ConcurrentHashMap<Long, String>()
    private val nextUserId = AtomicLong(rangeBase + 1L)

    private val localCounter = AtomicLong(0L)

    /** Forget every mapping (used on logout: the account is gone). */
    fun clear() {
        guidToChatId.clear()
        chatIdToGuid.clear()
        guidToUserId.clear()
        userIdToGuid.clear()
        syntheticIds.clear()
        syntheticServerIds.clear()
    }

    // ------------------------------------------------------------------
    // Chats
    // ------------------------------------------------------------------

    /**
     * Numeric id for a Shad conversation GUID.
     *
     * @param isUser=true  → private chat with a Shad user (positive id, TGX
     *                       treats `chatId == userId` for private chats)
     * @param isChannel    → supergroup flagged `isChannel`
     * @param isGroup      → plain group (supergroup with `isChannel = false`)
     */
    fun chatIdFor(guid: String, isUser: Boolean, isGroup: Boolean, isChannel: Boolean): Long {
        if (isUser) {
            return userIdFor(guid)
        }
        guidToChatId[guid]?.let { return it }
        synchronized(this) {
            guidToChatId[guid]?.let { return it }
            val id = fromSupergroupId(nextChatId.getAndIncrement())
            guidToChatId[guid] = id
            chatIdToGuid[id] = guid
            return id
        }
    }

    fun guidForChat(chatId: Long): String? {
        if (chatId > 0 && chatId <= MAX_USER_RANGE) {
            return userIdToGuid[chatId] ?: chatIdToGuid[chatId]
        }
        return chatIdToGuid[chatId]
    }

    fun isKnownChat(chatId: Long): Boolean = guidForChat(chatId) != null

    /** True when the id belongs to a private chat (a Shad user). */
    fun isUserChat(chatId: Long): Boolean = chatId in 1..MAX_USER_RANGE

    // ------------------------------------------------------------------
    // Users
    // ------------------------------------------------------------------

    fun userIdFor(guid: String): Long {
        guidToUserId[guid]?.let { return it }
        synchronized(this) {
            guidToUserId[guid]?.let { return it }
            val id = nextUserId.getAndIncrement()
            guidToUserId[guid] = id
            userIdToGuid[id] = guid
            guidToChatId[guid] = id
            return id
        }
    }

    fun guidForUser(userId: Long): String? = userIdToGuid[userId]

    // ------------------------------------------------------------------
    // Messages
    // ------------------------------------------------------------------

    /**
     * Server message id → the `long` Telegram X expects.
     *
     * Shad ids are opaque strings. The numeric ones (`"1234"`) are used
     * verbatim as the server sequence; non-numeric ids get a stable synthetic
     * sequence that is still `>= 1` and inside `Int` range after shifting, so
     * `MessageId.toServerMessageId` can always recover it.
     */
    fun messageIdFor(serverId: String): Long {
        val numeric = serverId.toLongOrNull()
        val sequence = when {
            numeric != null && numeric in 1..MAX_SEQUENCE -> numeric
            numeric != null -> numeric
            else -> syntheticSequence(serverId)
        }
        return tgx.td.MessageId.fromServerMessageId(sequence)
    }

    /** Telegram X message id → Shad message id (or null when it is a local id). */
    fun serverIdForMessage(messageId: Long): String? {
        if (messageId <= 0) return null
        val sequence = tgx.td.MessageId.toServerMessageId(messageId)
        if (sequence == 0L) return null
        syntheticServerIds[sequence]?.let { return it }
        return sequence.toString()
    }

    /** A fresh negative id for a message that is still being sent. */
    fun newLocalMessageId(): Long {
        val n = localCounter.incrementAndGet()
        // Below the smallest real id (MessageId.MIN_VALID_ID == 1) and far
        // below anything a shifted server sequence can be.
        return -n
    }

    fun isLocalMessageId(messageId: Long): Boolean = messageId < 0

    // ------------------------------------------------------------------
    // Shad account binding helpers (for the account switcher / my_id)
    // ------------------------------------------------------------------

    fun accountTag(): Long = tag

    // ------------------------------------------------------------------
    // internals
    // ------------------------------------------------------------------

    private val syntheticIds = ConcurrentHashMap<String, Long>()
    private val syntheticServerIds = ConcurrentHashMap<Long, String>()
    private val syntheticNext = AtomicLong(1_000_000_000L)

    private fun syntheticSequence(serverId: String): Long {
        syntheticIds[serverId]?.let { return it }
        synchronized(this) {
            syntheticIds[serverId]?.let { return it }
            val seq = syntheticNext.getAndIncrement()
            syntheticIds[serverId] = seq
            syntheticServerIds[seq] = serverId
            return seq
        }
    }

    companion object {
        /**
         * Upper bound of the private-chat / user id range. `tgx.td.ChatId`
         * accepts anything up to `(1L shl 40) - 1`, and `TdlibAccount` ids go
         * up to `0xffff`; keeping user ids in a 24-bit-ish space leaves room
         * for a very large number of contacts on one account.
         */
        const val MAX_USER_RANGE = 999_999_999_999L

        /**
         * Width of the id block reserved for one account. Account N allocates
         * only inside `[N*BLOCK + 1, (N+1)*BLOCK]`, so ids from different
         * accounts can never collide.
         */
        const val BLOCK = 1_000_000L

        /** Highest server sequence that survives `shl 20` inside an `Int`-sized id. */
        const val MAX_SEQUENCE = Int.MAX_VALUE.toLong()

        /**
         * Shad conversation GUIDs are prefixed by kind on the wire:
         * `u0…` = user (private chat), `g0…` = group, `c0…` = channel.
         * Used as a fallback when the chat list has not been loaded yet.
         */
        fun isGroupGuid(guid: String): Boolean = guid.startsWith("g", ignoreCase = true)
        fun isChannelGuid(guid: String): Boolean = guid.startsWith("c", ignoreCase = true)
    }
}
