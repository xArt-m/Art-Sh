package com.xart.sh.manager.shad

/**
 * The Shad service contract used by the rest of the app.
 *
 * Every method maps to a real Shad (IranLMS v6) operation. Methods that
 * the service does not expose throw [ShadException.Unsupported] — the UI
 * hides or disables them instead of showing fake actions.
 *
 * One client instance = one authenticated account session. Sessions are
 * fully independent: one account failing never affects the others.
 */
interface ShadService {

    /** Step 1 of login: request an SMS code. Returns the phone_code_hash. */
    suspend fun sendCode(phone: String, passKey: String? = null): String

    /**
     * Step 2 of login: verify the code. [publicKeyB64] is the client's RSA
     * public key; the returned auth token is decrypted with [privateKeyB64].
     * Throws [ShadException.TwoStepRequired] when the account needs 2FA.
     */
    suspend fun signIn(
        phone: String,
        code: String,
        phoneCodeHash: String,
        publicKeyB64: String,
        privateKeyB64: String,
        twoStepPassword: String? = null
    ): ShadLoginResult

    /** Register this device/session with the server after login. */
    suspend fun registerDevice(deviceModel: String? = null)

    /** Profile of the logged-in account ("me"). */
    suspend fun getUserInfo(): ShadUserInfo

    /** All chats visible to this account. */
    suspend fun getChats(): List<ShadChatInfo>

    /** Message history of one chat (newest last). */
    suspend fun getMessages(chatGuid: String, limit: Int = 50): List<ShadMessageInfo>

    /** Incremental updates since [state] (polling fallback for live sync). */
    suspend fun getChatUpdates(state: Long = 0): Pair<List<ShadChatInfo>, Long>

    /** Send a text message. Returns the server message id. */
    suspend fun sendMessage(chatGuid: String, text: String, replyToId: String? = null): String

    /** Delete messages (for everyone when the server allows it). */
    suspend fun deleteMessages(chatGuid: String, messageIds: List<String>, deleteForAll: Boolean = true)

    /** Edit a message — only if the server supports it for this account. */
    suspend fun editMessage(chatGuid: String, messageId: String, newText: String)

    /** Forward a message to another chat. */
    suspend fun forwardMessage(fromChatGuid: String, messageId: String, toChatGuid: String)

    /** Upload a file; returns its metadata for sendMessage/sendFile. */
    suspend fun uploadFile(bytes: ByteArray, fileName: String, mimeType: String): ShadFileMeta

    /** Send a previously uploaded file as a message. */
    suspend fun sendFile(chatGuid: String, file: ShadFileMeta, caption: String = ""): String

    /** Download a file by metadata. */
    suspend fun downloadFile(file: ShadFileMeta): ByteArray

    /** Mark a chat read on the server. */
    suspend fun markRead(chatGuid: String)

    /** Invalidate the session on the server (logout). */
    suspend fun logout()
}
