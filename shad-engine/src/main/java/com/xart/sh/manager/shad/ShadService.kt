package com.xart.sh.manager.shad

/**
 * The Shad service contract used by the rest of the app.
 *
 * Login (tmp-session handshake, then AES with passphrase(tmp|auth)):
 *  1. [sendCode] — encrypted with passphrase(tmpSession), not_authorized.
 *     Model: {phone_number (intl, no '+'), send_type:"SMS",
 *     public_key: obfuscated client RSA public key, pass_key? (2FA retry)}.
 *     Returns phone_code_hash. Throws [ShadException.TwoStepRequired]
 *     (status SendPassKey) when the account demands the 2FA passkey first.
 *  2. [signIn] — same tmp secret. Model: {phone_number, phone_code,
 *     phone_code_hash, public_key}. Response carries data.auth encrypted
 *     with our public key (RSA-OAEP); decrypted here into the session token.
 *
 * Authorized calls use passphrase(auth) + obfuscated auth + RSA signature.
 * One client instance = one independent account session.
 */
interface ShadService {

    suspend fun sendCode(
        phone: String,
        publicKeyB64: String,
        tmpSession: String,
        passKey: String? = null
    ): String

    suspend fun signIn(
        phone: String,
        code: String,
        phoneCodeHash: String,
        publicKeyB64: String,
        privateKeyB64: String,
        tmpSession: String
    ): ShadLoginResult

    suspend fun registerDevice(deviceModel: String? = null)

    /**
     * Own profile when [userGuid] is blank, otherwise the REAL profile of that
     * user (`getUserInfo` model `{user_guid}`).
     */
    suspend fun getUserInfo(userGuid: String = ""): ShadUserInfo

    /** Live connectivity check (discovery + one signed round-trip); returns elapsed ms. */
    suspend fun pingServer(): Long

    suspend fun getChats(onPage: suspend (List<ShadChatInfo>) -> Unit = {}): List<ShadChatInfo>

    /**
     * One conversation with its REAL per-account `access[]` and `abs_object`
     * (`getChatsByID`). Returns null when the server has no such object.
     */
    suspend fun getChatInfo(chatGuid: String): ShadChatInfo?

    /**
     * The REAL per-member default permission list of a group
     * (`getGroupDefaultAccess` → `access_list`, e.g. `["SendMessages", …]`).
     * An empty list means the server returned none — it is never filled in.
     */
    suspend fun getGroupDefaultAccess(groupGuid: String): List<String>

    /** Real `getGroupInfo` payload (member count, slow mode, description, avatar). */
    suspend fun getGroupInfo(groupGuid: String): ShadGroupInfo?

    /** Real `getChannelInfo` payload (member count, description, avatar). */
    suspend fun getChannelInfo(channelGuid: String): ShadGroupInfo?

    /** Real admin list of a group (`getGroupAdminMembers` → `in_chat_members[]`). */
    suspend fun getGroupAdminMembers(groupGuid: String): List<ShadMemberInfo>

    /** Real member list of a group (`getGroupAllMembers` → `in_chat_members[]`). */
    suspend fun getGroupAllMembers(groupGuid: String): List<ShadMemberInfo>

    /** Real admin rights of one member (`getGroupAdminAccessList` → `access_list[]`). */
    suspend fun getGroupAdminAccessList(groupGuid: String, memberGuid: String): List<String>

    /** Real admin list of a channel (`getChannelAdminMembers` → `in_chat_members[]`). */
    suspend fun getChannelAdminMembers(channelGuid: String): List<ShadMemberInfo>

    /** Real member list of a channel (`getChannelMembers` → `in_chat_members[]`). */
    suspend fun getChannelAllMembers(channelGuid: String): List<ShadMemberInfo>

    /** Real `getAvatars` list for an object (user / group / channel). */
    suspend fun getAvatars(objectGuid: String): List<ShadAvatarInfo>

    /** One page of the most recently active chats (light foreground poll). */
    suspend fun getChatsFirstPage(): List<ShadChatInfo>

    /**
     * Real message page.
     *
     * @param maxId when non-blank, Shad returns messages OLDER than this real
     *              server message id (the `getMessages(max_id)` cursor) — this
     *              is the only way to page backwards through history.
     */
    suspend fun getMessages(chatGuid: String, limit: Int = 50, maxId: String = ""): List<ShadMessageInfo>

    suspend fun getChatUpdates(state: Long = 0): Pair<List<ShadChatInfo>, Long>

    suspend fun sendMessage(chatGuid: String, text: String, replyToId: String? = null): String

    suspend fun deleteMessages(chatGuid: String, messageIds: List<String>, deleteForAll: Boolean = true)

    suspend fun editMessage(chatGuid: String, messageId: String, newText: String)

    suspend fun forwardMessage(fromChatGuid: String, messageId: String, toChatGuid: String)

    suspend fun sendReaction(chatGuid: String, messageId: String, emoji: String)

    suspend fun uploadFile(bytes: ByteArray, fileName: String, mimeType: String): ShadFileMeta

    suspend fun sendFile(chatGuid: String, file: ShadFileMeta, caption: String = ""): String

    suspend fun downloadFile(file: ShadFileMeta): ByteArray

    /** Mark chat seen on the server up to [lastMessageId] (RPC seenChats, darkob parity). */
    suspend fun seenChats(chatGuid: String, lastMessageId: String)

    /** Delete chat history up to [lastMessageId] (RPC deleteChatHistory, darkob parity). */
    suspend fun deleteChatHistory(chatGuid: String, lastMessageId: String)

    suspend fun logout()
}
