package com.xart.sh.manager.shad

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Shad (IranLMS API v6) client.
 *
 * Envelope per public clients (MAXRubika Shad docs, Esi098/Shad-api,
 * shad-serializer-laravel — all unofficial, protocol may change):
 *
 *   POST { "api_version":"6", "auth":"<token>",
 *          "data_enc":"<AES-256-CBC base64 of {method,input,client}>",
 *          "sign":"<RSA-SHA256 base64 of data_enc>" }
 *
 * Login: sendCode -> signIn (RSA-OAEP auth exchange) -> registerDevice.
 * Live sync: getChatUpdates polling (WebSocket where the server offers it).
 *
 * ⚠️ Field-level response parsing follows the public clients and MUST be
 * re-verified against live server responses for the current Shad version
 * before production use. See API_DOCUMENTATION.md / KNOWN_ISSUES.md.
 * This client never fabricates data: on any server error it throws and
 * the UI shows the real error.
 */
class IranLmsShadClient(
    private val transport: ShadTransport = ShadTransport(),
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
    var auth: String = "",
    var privateKeyB64: String = ""
) : ShadService {

    // ---------- low level ----------

    private fun call(method: String, input: JsonObject = JsonObject(emptyMap())): JsonObject {
        val body = ShadRequestBody(method = method, input = input)
        val bodyJson = json.encodeToString(ShadRequestBody.serializer(), body)
        val dataEnc = if (auth.isBlank()) {
            // Unauthenticated calls (sendCode) carry plaintext in data_enc
            // in some server versions; encrypted otherwise. We send the
            // JSON directly and let the server answer — see docs.
            bodyJson
        } else {
            ShadCrypto.encryptData(bodyJson, auth)
        }
        val sign = if (auth.isBlank() || privateKeyB64.isBlank()) "" else ShadCrypto.sign(dataEnc, privateKeyB64)
        val raw = transport.postEnvelope(ShadEnvelope(auth = auth, data_enc = dataEnc, sign = sign))
        return decodeResponse(raw)
    }

    private fun decodeResponse(raw: String): JsonObject {
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: throw ShadException.Server("Unexpected server response: ${raw.take(200)}")
        // Error shape: { "error": { "code": ..., "message": ... } }
        obj["error"]?.let { err ->
            val e = err.jsonObject
            val code = e["code"]?.jsonPrimitive?.contentOrNull ?: ""
            val msg = e["message"]?.jsonPrimitive?.contentOrNull ?: "Shad server error ($code)"
            when {
                code.contains("TWO_STEP", true) || code.contains("2FA", true) ->
                    throw ShadException.TwoStepRequired()
                code.contains("RATE", true) || code.contains("FLOOD", true) ->
                    throw ShadException.RateLimited(msg)
                code.contains("AUTH", true) || code.contains("SESSION", true) ->
                    throw ShadException.Auth(msg, code)
                else -> throw ShadException.Server(msg, code)
            }
        }
        // Encrypted payload shape: { "data_enc": "..." }
        val enc = obj["data_enc"]?.jsonPrimitive?.contentOrNull
        if (enc != null && auth.isNotBlank()) {
            val plain = runCatching { ShadCrypto.decryptData(enc, auth) }.getOrNull()
            if (plain != null) {
                return runCatching { json.parseToJsonElement(plain).jsonObject }.getOrNull() ?: obj
            }
        }
        return obj
    }

    private fun JsonObject.str(vararg keys: String): String =
        keys.firstNotNullOfOrNull { this[it]?.jsonPrimitive?.contentOrNull } ?: ""

    private fun JsonObject.long(vararg keys: String): Long =
        keys.firstNotNullOfOrNull { this[it]?.jsonPrimitive?.longOrNull } ?: 0L

    private fun JsonObject.int(vararg keys: String): Int =
        keys.firstNotNullOfOrNull { this[it]?.jsonPrimitive?.intOrNull } ?: 0

    private fun JsonObject.arr(vararg keys: String): JsonArray =
        keys.firstNotNullOfOrNull { runCatching { this[it]!!.jsonArray }.getOrNull() } ?: JsonArray(emptyList())

    private fun obj(vararg pairs: Pair<String, String>): JsonObject =
        JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })

    // ---------- auth ----------

    override suspend fun sendCode(phone: String, passKey: String?): String {
        val input = obj("phone_number" to phone).toMutableMap()
        if (!passKey.isNullOrBlank()) input["pass_key"] = JsonPrimitive(passKey)
        val res = call("sendCode", JsonObject(input))
        return res.str("phone_code_hash", "phoneCodeHash", "hash")
    }

    override suspend fun signIn(
        phone: String,
        code: String,
        phoneCodeHash: String,
        publicKeyB64: String,
        privateKeyB64: String,
        twoStepPassword: String?
    ): ShadLoginResult {
        val input = obj(
            "phone_number" to phone,
            "phone_code" to code,
            "phone_code_hash" to phoneCodeHash,
            "public_key" to publicKeyB64
        ).toMutableMap()
        if (!twoStepPassword.isNullOrBlank()) input["pass_key"] = JsonPrimitive(twoStepPassword)
        val res = call("signIn", JsonObject(input))
        val encAuth = res.str("auth", "token", "session")
        if (encAuth.isBlank()) throw ShadException.Auth("signIn returned no session token.")
        val token = runCatching { ShadCrypto.decryptAuthToken(encAuth, privateKeyB64) }
            .getOrElse { throw ShadException.Crypto("Could not decrypt session token: ${it.message}") }
        auth = token
        this.privateKeyB64 = privateKeyB64
        val user = getUserInfo()
        return ShadLoginResult(auth = token, user = user)
    }

    override suspend fun registerDevice(deviceModel: String?) {
        val input = obj("device_model" to (deviceModel ?: android.os.Build.MODEL ?: "Android"))
        call("registerDevice", input)
    }

    override suspend fun getUserInfo(): ShadUserInfo {
        val res = call("getUserInfo", JsonObject(emptyMap()))
        val user = res["user"]?.jsonObject ?: res
        return ShadUserInfo(
            userGuid = user.str("user_guid", "guid", "id"),
            firstName = user.str("first_name", "firstName"),
            lastName = user.str("last_name", "lastName"),
            username = user.str("username", "user_name"),
            phone = user.str("phone_number", "phone"),
            avatarUrl = user.str("avatar", "photo", "avatar_url")
        )
    }

    // ---------- chats & messages ----------

    override suspend fun getChats(): List<ShadChatInfo> {
        val res = call("getChats", JsonObject(emptyMap()))
        return res.arr("chats", "data", "items").map { el ->
            val c = el.jsonObject
            ShadChatInfo(
                guid = c.str("guid", "object_guid", "chat_guid", "id"),
                title = c.str("title", "name", "first_name"),
                isGroup = c.str("type", "chat_type").contains("group", true) ||
                    c["is_group"]?.jsonPrimitive?.contentOrNull == "true",
                isChannel = c.str("type", "chat_type").contains("channel", true),
                lastMessage = c.str("last_message", "lastMessage"),
                lastMessageAt = c.long("last_message_time", "lastMessageAt", "time"),
                unreadCount = c.int("unread_count", "unreadCount", "unread"),
                avatarUrl = c.str("avatar", "photo"),
                contactPhone = c.str("phone_number", "phone"),
                contactUsername = c.str("username")
            )
        }.filter { it.guid.isNotBlank() }
    }

    override suspend fun getMessages(chatGuid: String, limit: Int): List<ShadMessageInfo> {
        val res = call(
            "getMessages",
            obj("object_guid" to chatGuid, "guid" to chatGuid, "limit" to limit.toString())
        )
        return res.arr("messages", "data", "items").map { el ->
            val m = el.jsonObject
            ShadMessageInfo(
                messageId = m.str("message_id", "id", "guid"),
                senderGuid = m.str("sender_guid", "senderGuid", "from_guid"),
                isMine = m.str("sender_guid", "senderGuid") == getCachedMeGuid() ||
                    m["is_mine"]?.jsonPrimitive?.contentOrNull == "true",
                text = m.str("text", "message", "body"),
                timestamp = m.long("time", "timestamp", "date"),
                type = m.str("type", "message_type"),
                replyToId = m.str("reply_to_message_id", "replyToId").ifBlank { null },
                fileId = m.str("file_id", "fileId"),
                fileName = m.str("file_name", "fileName"),
                mimeType = m.str("mime_type", "mimeType"),
                fileSize = m.long("file_size", "fileSize", "size")
            )
        }.filter { it.messageId.isNotBlank() }
    }

    private var cachedMeGuid: String = ""
    private fun getCachedMeGuid(): String = cachedMeGuid
    fun setMeGuid(guid: String) { cachedMeGuid = guid }

    override suspend fun getChatUpdates(state: Long): Pair<List<ShadChatInfo>, Long> {
        val res = call("getChatUpdates", obj("state" to state.toString()))
        val chats = res.arr("chats", "updates", "data").map { el ->
            val c = el.jsonObject
            ShadChatInfo(
                guid = c.str("guid", "object_guid", "chat_guid", "id"),
                title = c.str("title", "name"),
                lastMessage = c.str("last_message", "lastMessage"),
                lastMessageAt = c.long("last_message_time", "lastMessageAt", "time"),
                unreadCount = c.int("unread_count", "unreadCount")
            )
        }.filter { it.guid.isNotBlank() }
        return chats to res.long("state", "new_state")
    }

    override suspend fun sendMessage(chatGuid: String, text: String, replyToId: String?): String {
        val input = obj("object_guid" to chatGuid, "guid" to chatGuid, "text" to text).toMutableMap()
        if (replyToId != null) input["reply_to_message_id"] = JsonPrimitive(replyToId)
        val res = call("sendMessage", JsonObject(input))
        return res.str("message_id", "id", "guid")
    }

    override suspend fun deleteMessages(chatGuid: String, messageIds: List<String>, deleteForAll: Boolean) {
        val ids = JsonArray(messageIds.map { JsonPrimitive(it) })
        val input = JsonObject(
            mapOf(
                "object_guid" to JsonPrimitive(chatGuid),
                "guid" to JsonPrimitive(chatGuid),
                "message_ids" to ids,
                "delete_for_all" to JsonPrimitive(deleteForAll)
            )
        )
        call("deleteMessages", input)
    }

    override suspend fun editMessage(chatGuid: String, messageId: String, newText: String) {
        call(
            "editMessage",
            obj("object_guid" to chatGuid, "guid" to chatGuid, "message_id" to messageId, "text" to newText)
        )
    }

    override suspend fun forwardMessage(fromChatGuid: String, messageId: String, toChatGuid: String) {
        call(
            "forwardMessage",
            obj(
                "from_guid" to fromChatGuid,
                "message_id" to messageId,
                "to_guid" to toChatGuid
            )
        )
    }

    // ---------- files ----------

    override suspend fun uploadFile(bytes: ByteArray, fileName: String, mimeType: String): ShadFileMeta {
        // The IranLMS file API is chunked/multipart; the exact upload
        // endpoint must be confirmed against the live bundle. We attempt
        // the documented method and surface any server error honestly.
        val res = call(
            "uploadFile",
            obj(
                "file_name" to fileName,
                "mime_type" to mimeType,
                "size" to bytes.size.toString(),
                "data" to android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            )
        )
        return ShadFileMeta(
            fileId = res.str("file_id", "fileId", "id"),
            fileName = res.str("file_name", "fileName"),
            mimeType = res.str("mime_type", "mimeType"),
            size = res.long("size", "file_size"),
            dcId = res.int("dc_id", "dcId"),
            accessHash = res.str("access_hash", "accessHash")
        )
    }

    override suspend fun sendFile(chatGuid: String, file: ShadFileMeta, caption: String): String {
        val res = call(
            "sendFile",
            obj(
                "object_guid" to chatGuid,
                "guid" to chatGuid,
                "file_id" to file.fileId,
                "file_name" to file.fileName,
                "caption" to caption
            )
        )
        return res.str("message_id", "id")
    }

    override suspend fun downloadFile(file: ShadFileMeta): ByteArray {
        val res = call(
            "downloadFile",
            obj("file_id" to file.fileId, "access_hash" to file.accessHash, "dc_id" to file.dcId.toString())
        )
        val b64 = res.str("data", "base64", "content")
        if (b64.isBlank()) throw ShadException.Unsupported("Server did not return file data for ${file.fileName}.")
        return android.util.Base64.decode(b64, android.util.Base64.NO_WRAP)
    }

    override suspend fun markRead(chatGuid: String) {
        call("markRead", obj("object_guid" to chatGuid, "guid" to chatGuid))
    }

    override suspend fun logout() {
        runCatching { call("logout", JsonObject(emptyMap())) }
        auth = ""
    }
}
