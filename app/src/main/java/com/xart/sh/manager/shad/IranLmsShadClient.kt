package com.xart.sh.manager.shad

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import kotlin.math.min

/**
 * Shad (IranLMS API v6) client, wire-compatible with the official web
 * client as reproduced by the live-verified public clients
 * (Esi098/Shad-api, aioshad — bundle 4.4.26):
 *
 *  - Envelope: {api_version:"6", auth: obfuscate(token) | tmp_session: tmp,
 *    data_enc: AES-256-CBC(passphrase(secret), IV=0)({method,input,client}),
 *    sign: RSA-SHA256(data_enc) on authorized calls}.
 *  - Login: sendCode(tmp) -> signIn(tmp) -> OAEP-decrypt auth -> registerDevice.
 *    Accounts with 2FA answer sendCode with status SendPassKey; the caller
 *    retries sendCode with pass_key in the model.
 *  - Responses: {status, status_det, data} possibly wrapped in data_enc
 *    (decrypted with the same secret).
 *  - Files: requestSendFile -> chunked POST with access headers ->
 *    sendMessage with file_inline; download via storage GetFile.ashx ranges.
 *
 * Server errors are thrown with the server's own status/detail text; the
 * UI shows the real error. Nothing is fabricated.
 */
class IranLmsShadClient(
    private val transport: ShadTransport = ShadTransport(),
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
    var auth: String = "",
    var privateKeyB64: String = ""
) : ShadService {

    private var cachedMeGuid: String = ""
    private var deviceHashValue: String = ""
    fun setMeGuid(guid: String) { cachedMeGuid = guid }

    // ---------- envelope ----------

    private class Decoded(val data: JsonObject, val status: String, val statusDet: String)

    private suspend fun call(method: String, input: JsonObject, secret: String, notAuthorized: Boolean): JsonObject =
        withContext(Dispatchers.IO) { callBlocking(method, input, secret, notAuthorized) }

    private fun callBlocking(method: String, input: JsonObject, secret: String, notAuthorized: Boolean): JsonObject {
        // NOTE: build manually — kotlinx omits default-valued fields
        // (encodeDefaults=false), which silently dropped `client` from the
        // encrypted body and made every server call INVALID_INPUT.
        val bodyJson = buildJsonObject {
            put("method", JsonPrimitive(method))
            put("input", input)
            put("client", ShadClientInfo)
        }.toString()
        val dataEnc = ShadCrypto.encryptData(bodyJson, secret)
        val payload = buildJsonObject {
            put("api_version", JsonPrimitive("6"))
            put("data_enc", JsonPrimitive(dataEnc))
            if (notAuthorized) {
                put("tmp_session", JsonPrimitive(secret))
            } else {
                if (auth.isNotBlank()) put("auth", JsonPrimitive(ShadCrypto.obfuscate(auth)))
                if (privateKeyB64.isNotBlank()) put("sign", JsonPrimitive(ShadCrypto.sign(dataEnc, privateKeyB64)))
            }
        }
        val payloadJson = json.encodeToString(JsonObject.serializer(), payload)
        var lastError: Exception? = null
        for (url in transport.urlsInOrder()) {
            try {
                val raw = transport.postTo(url, payloadJson, "text/plain")
                transport.markGood(url)
                val decoded = decode(raw, secret)
                if (decoded.status == "OK" || decoded.status.isBlank()) {
                    // Method-level status lives INSIDE data (darkob reads
                    // result.status): sendCode answers SendPassKey /
                    // InvalidPassKey there while the envelope stays OK.
                    when (decoded.data.strOrNull("status")) {
                        "SendPassKey" -> throw ShadException.TwoStepRequired(
                            decoded.data.strOrNull("hint_pass_key") ?: ""
                        )
                        "InvalidPassKey" -> throw ShadException.TwoStepRequired(
                            decoded.data.strOrNull("hint_pass_key")?.ifBlank { null }
                                ?: "رمز واردشده نادرست است؛ دوباره تلاش کنید."
                        )
                    }
                    return decoded.data
                }
                throw mappedError(decoded, method)
            } catch (e: ShadException) {
                if (e.code == "NETWORK" || e.code == "HTTP_5XX") {
                    lastError = e
                    continue
                }
                throw e
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw ShadException.Network("همه سرورهای شاد ناموفق بودند: ${lastError?.message ?: ""}")
    }

    private fun sanitizeJson(s: String): String =
        s.replace(Regex("\"(time|size)\":,"), "\"$1\":0,")

    private fun decode(rawIn: String, secret: String): Decoded {
        val raw = sanitizeJson(rawIn)
        val outer = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: throw ShadException.Server("پاسخ نامفهوم سرور: ${raw.take(160)}")
        var status = outer.strOrNull("status") ?: ""
        var det = outer.strOrNull("status_det") ?: ""
        val merged = LinkedHashMap<String, JsonElement>()
        fun putFields(obj: JsonObject) {
            obj.forEach { (k, v) ->
                if (k !in setOf("status", "status_det", "data", "data_enc")) merged[k] = v
            }
        }
        putFields(outer)
        outer["data"]?.let { runCatching { it.jsonObject }.getOrNull()?.let { d -> merged.putAll(d) } }
        val enc = outer["data_enc"]?.let { (it as? JsonPrimitive)?.contentOrNull }
        if (!enc.isNullOrBlank()) {
            val plain = runCatching { ShadCrypto.decryptData(enc, secret) }
                .getOrElse { throw ShadException.Crypto("رمزگشایی پاسخ سرور ناموفق: ${it.message}") }
            val inner = runCatching { json.parseToJsonElement(sanitizeJson(plain)).jsonObject }.getOrNull()
                ?: throw ShadException.Server("پاسخ رمزگشایی‌شده نامفهوم است.")
            if (inner.strOrNull("status") != null) status = inner.strOrNull("status")!!
            if (inner.strOrNull("status_det") != null) det = inner.strOrNull("status_det")!!
            inner["data"]?.let { runCatching { it.jsonObject }.getOrNull()?.let { d -> merged.putAll(d) } }
            putFields(inner)
        }
        return Decoded(JsonObject(merged), status, det)
    }

    private fun mappedError(d: Decoded, method: String): ShadException {
        val hint = d.data.strOrNull("hint_pass_key") ?: ""
        val dataStatus = d.data.strOrNull("status") ?: ""
        if (dataStatus == "SendPassKey" || dataStatus == "InvalidPassKey") {
            return ShadException.TwoStepRequired(
                hint.ifBlank { if (dataStatus == "InvalidPassKey") "رمز واردشده نادرست است؛ دوباره تلاش کنید." else "" }
            )
        }
        val combined = "${d.status} ${d.statusDet} $dataStatus"
        val msg = d.statusDet.ifBlank { d.status }.ifBlank { "خطای سرور شاد" }
        return when {
            method == "sendCode" && d.status == "SendPassKey" -> ShadException.TwoStepRequired(hint)
            combined.contains("PASSKEY", true) || combined.contains("PASSCODE", true) ||
                combined.contains("TWO_STEP", true) || combined.contains("TWO_FACTOR", true) ->
                ShadException.TwoStepRequired(hint)
            combined.contains("FLOOD", true) || combined.contains("RATE", true) ||
                combined.contains("TOO_MANY", true) -> ShadException.RateLimited(msg)
            combined.contains("AUTH", true) || combined.contains("SESSION", true) ||
                combined.contains("TOKEN", true) || combined.contains("UNAUTHORIZED", true) ->
                ShadException.Auth(msg, d.status.ifBlank { "AUTH" })
            else -> ShadException.Server(msg, d.status.ifBlank { "SERVER" })
        }
    }

    // ---------- json helpers ----------

    private fun JsonObject.strOrNull(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { k -> (this[k] as? JsonPrimitive)?.contentOrNull }

    private fun JsonObject.str(vararg keys: String): String = strOrNull(*keys) ?: ""

    private fun JsonObject.longOrNull(vararg keys: String): Long? =
        keys.firstNotNullOfOrNull { k ->
            val p = this[k] as? JsonPrimitive ?: return@firstNotNullOfOrNull null
            p.longOrNull ?: p.contentOrNull?.toLongOrNull()
        }

    private fun JsonObject.intOrNull(vararg keys: String): Int? =
        keys.firstNotNullOfOrNull { k ->
            val p = this[k] as? JsonPrimitive ?: return@firstNotNullOfOrNull null
            p.intOrNull ?: p.contentOrNull?.toIntOrNull()
        }

    private fun JsonObject.boolOrNull(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.let { it == "true" }

    private fun JsonObject.objOrNull(vararg keys: String): JsonObject? =
        keys.firstNotNullOfOrNull { k -> runCatching { this[k]!!.jsonObject }.getOrNull() }

    private fun JsonObject.arr(vararg keys: String): JsonArray =
        keys.firstNotNullOfOrNull { k -> runCatching { this[k]!!.jsonArray }.getOrNull() }
            ?: JsonArray(emptyList())

    private fun strIn(objs: List<JsonObject>, vararg keys: String): String =
        objs.firstNotNullOfOrNull { it.strOrNull(*keys) } ?: ""

    private fun longIn(objs: List<JsonObject>, vararg keys: String): Long =
        objs.firstNotNullOfOrNull { it.longOrNull(*keys) } ?: 0L

    private fun intIn(objs: List<JsonObject>, vararg keys: String): Int =
        objs.firstNotNullOfOrNull { it.intOrNull(*keys) } ?: 0

    /** Server timestamps are seconds; DB/UI use millis. */
    private fun toMs(v: Long): Long = when {
        v <= 0L -> 0L
        v < 100_000_000_000L -> v * 1000L
        else -> v
    }

    private fun normalizePhoneIntl(phone: String): String {
        val digits = phone.filter { it.isDigit() }
        return when {
            digits.startsWith("0098") -> "98" + digits.substring(4)
            digits.startsWith("0") -> "98" + digits.substring(1)
            else -> digits
        }
    }

    // ---------- auth ----------

    override suspend fun sendCode(phone: String, publicKeyB64: String, tmpSession: String, passKey: String?): String {
        runCatching { withContext(Dispatchers.IO) { transport.discoverDataCenters() } }
        // darkob parity (proven live): sendCode carries NO public_key (the
        // keypair is generated later for signIn) and always includes
        // pass_key (null on the first attempt, the password on retry).
        val input = buildJsonObject {
            put("phone_number", JsonPrimitive(normalizePhoneIntl(phone)))
            put("pass_key", if (passKey.isNullOrBlank()) JsonNull else JsonPrimitive(passKey))
            put("send_type", JsonPrimitive("SMS"))
        }
        val res = call("sendCode", input, tmpSession, notAuthorized = true)
        val hash = res.str("phone_code_hash", "phoneCodeHash", "hash")
        if (hash.isBlank()) throw ShadException.Server("سرور کد رهگیری ارسال نکرد (پاسخ: ${res.keys.joinToString(",")})")
        return hash
    }

    override suspend fun signIn(
        phone: String,
        code: String,
        phoneCodeHash: String,
        publicKeyB64: String,
        privateKeyB64: String,
        tmpSession: String
    ): ShadLoginResult {
        val input = buildJsonObject {
            put("phone_number", JsonPrimitive(normalizePhoneIntl(phone)))
            put("phone_code", JsonPrimitive(code))
            put("phone_code_hash", JsonPrimitive(phoneCodeHash))
            put("public_key", JsonPrimitive(publicKeyB64))
        }
        val res = call("signIn", input, tmpSession, notAuthorized = true)
        val encAuth = res.str("auth", "token")
        if (encAuth.isBlank()) throw ShadException.Auth("سرور توکن نشست را برنگرداند.")
        val token = ShadCrypto.decryptAuthToken(encAuth, privateKeyB64)
        auth = token
        this.privateKeyB64 = privateKeyB64
        // darkob parity: signIn response already carries data.user — use it
        // first; fall back to a best-effort getUserInfo (which the server
        // may only accept after registerDevice; never abort the login).
        val userObj = res.objOrNull("user")
        val user = if (userObj != null) {
            ShadUserInfo(
                userGuid = userObj.str("user_guid", "guid", "id"),
                firstName = userObj.str("first_name", "firstName"),
                lastName = userObj.str("last_name", "lastName"),
                username = userObj.str("username", "user_name"),
                phone = userObj.str("phone_number", "phone"),
                avatarUrl = userObj.str("avatar", "avatar_url", "photo", "photo_url", "profile_photo")
            )
        } else {
            runCatching { getUserInfo() }.getOrNull() ?: ShadUserInfo(userGuid = "")
        }
        if (user.userGuid.isNotBlank()) cachedMeGuid = user.userGuid
        return ShadLoginResult(auth = token, user = user)
    }

    override suspend fun registerDevice(deviceModel: String?) {
        if (deviceHashValue.isBlank()) {
            val rnd = SecureRandom()
            deviceHashValue = "web-" + (1..16).map { "%02x".format(rnd.nextInt(256)) }.joinToString("")
        }
        val model = android.os.Build.MODEL ?: "Android"
        val input = buildJsonObject {
            put("token", JsonPrimitive(""))
            put("lang_code", JsonPrimitive("fa"))
            put("token_type", JsonPrimitive("Web"))
            put("app_version", JsonPrimitive("WB_$SHAD_APP_VERSION"))
            put("system_version", JsonPrimitive("Android"))
            put("device_model", JsonPrimitive(deviceModel ?: model))
            put("device_hash", JsonPrimitive(deviceHashValue))
        }
        call("registerDevice", input, auth, notAuthorized = false)
    }

    override suspend fun getUserInfo(): ShadUserInfo {
        val res = call("getUserInfo", JsonObject(emptyMap()), auth, notAuthorized = false)
        val user = res.objOrNull("user") ?: res
        return ShadUserInfo(
            userGuid = user.str("user_guid", "guid", "id"),
            firstName = user.str("first_name", "firstName"),
            lastName = user.str("last_name", "lastName"),
            username = user.str("username", "user_name"),
            phone = user.str("phone_number", "phone"),
            avatarUrl = user.str("avatar", "avatar_url", "photo", "photo_url", "profile_photo")
        )
    }

    override suspend fun pingServer(): Long {
        val t0 = System.nanoTime()
        runCatching { withContext(Dispatchers.IO) { transport.discoverDataCenters() } }
        getUserInfo()
        return (System.nanoTime() - t0) / 1_000_000
    }

    // ---------- chats & messages ----------

    override suspend fun getChatsFirstPage(): List<ShadChatInfo> {
        val res = call("getChats", JsonObject(emptyMap()), auth, notAuthorized = false)
        val arr = res.arr("chats", "data", "items")
        val seen = HashSet<String>()
        val out = ArrayList<ShadChatInfo>()
        for (el in arr) {
            val chat = runCatching { el.jsonObject }.getOrNull()?.let { parseChat(it) } ?: continue
            if (chat.guid.isNotBlank() && !seen.add(chat.guid)) continue
            out += chat
        }
        return out
    }

    override suspend fun getChats(onPage: suspend (List<ShadChatInfo>) -> Unit): List<ShadChatInfo> {
        val out = ArrayList<ShadChatInfo>()
        val seen = HashSet<String>()
        var startId = ""
        var guard = 0
        while (guard++ < 200) {
            val input = if (startId.isBlank()) JsonObject(emptyMap())
            else buildJsonObject { put("start_id", JsonPrimitive(startId)) }
            val res = call("getChats", input, auth, notAuthorized = false)
            val arr = res.arr("chats", "data", "items")
            val page = ArrayList<ShadChatInfo>()
            for (el in arr) {
                val chat = runCatching { el.jsonObject }.getOrNull()?.let { parseChat(it) } ?: continue
                if (chat.guid.isNotBlank() && !seen.add(chat.guid)) continue
                page += chat; out += chat
            }
            if (page.isNotEmpty()) onPage(page)
            if (out.size >= 2000) break
            val next = res.str("next_start_id")
            if (res.boolOrNull("has_continue") != true || next.isBlank() || next == startId) break
            startId = next
        }
        return out
    }

    private fun parseChat(c: JsonObject): ShadChatInfo {
        val abs = c.objOrNull("abs_object")
        val usr = c.objOrNull("user")
        val grp = c.objOrNull("group")
        val chn = c.objOrNull("channel")
        val meta = c.objOrNull("chat")
        val typedList = listOfNotNull(abs, usr, grp, chn)
        val typed = typedList.firstOrNull() ?: JsonObject(emptyMap())
        val all = listOf(c, typed) + typedList + listOfNotNull(meta)

        val guid = strIn(listOf(c, typed), "object_guid", "guid", "user_guid", "group_guid", "channel_guid", "id")
        var title = strIn(listOf(typed, c), "title", "group_title", "channel_title", "name")
        if (title.isBlank()) {
            val fn = strIn(typedList, "first_name")
            val ln = strIn(typedList, "last_name")
            title = "$fn $ln".trim()
        }
        if (title.isBlank()) title = guid

        val typeStr = typed.str("type")
        val isGroup = grp != null || typeStr.contains("group", true)
        val isChannel = chn != null || typeStr.contains("channel", true)

        val lastMsgEl = c["last_message"] ?: typed["last_message"] ?: meta?.get("last_message")
        var lastText = ""
        var lastTimeRaw = 0L
        if (lastMsgEl is JsonPrimitive) {
            lastText = lastMsgEl.content
        } else if (lastMsgEl is JsonObject) {
            lastText = lastMsgEl.str("text", "message", "body")
            lastTimeRaw = lastMsgEl.longOrNull("time", "timestamp", "date", "send_time") ?: 0L
        }
        if (lastText.isBlank()) lastText = strIn(all, "last_message_text", "last_message_body", "last_message")
        if (lastTimeRaw == 0L) {
            lastTimeRaw = longIn(all, "last_message_time", "last_time", "time", "update_time", "modified_time", "last_activity_time")
        }

        return ShadChatInfo(
            guid = guid,
            title = title,
            isGroup = isGroup,
            isChannel = isChannel,
            lastMessage = lastText,
            lastMessageAt = toMs(lastTimeRaw),
            unreadCount = intIn(all, "count_unseen", "unread_count", "unread"),
            avatarUrl = strIn(all, "avatar", "avatar_url", "photo", "photo_url", "profile_photo"),
            contactPhone = strIn(all, "phone_number", "phone"),
            contactUsername = strIn(all, "username", "user_name")
        )
    }

    override suspend fun getMessages(chatGuid: String, limit: Int): List<ShadMessageInfo> {
        val input = buildJsonObject {
            put("object_guid", JsonPrimitive(chatGuid))
            put("sort", JsonPrimitive("FromMax"))
            put("limit", JsonPrimitive(limit))
        }
        val res = call("getMessages", input, auth, notAuthorized = false)
        val arr = res.arr("messages", "updated_messages", "data", "items")
        val parsed = arr.mapNotNull { el ->
            runCatching { el.jsonObject }.getOrNull()?.let { parseMessage(it, chatGuid) }
        }.filter { it.messageId.isNotBlank() }
        // sort=FromMax returns newest first; app contract is ascending.
        return parsed.reversed()
    }

    private fun parseMessage(item: JsonObject, chatGuid: String): ShadMessageInfo {
        val inner = item.objOrNull("message")
        val srcs = listOfNotNull(inner, item)
        val fileObj = inner?.objOrNull("file_inline", "file") ?: item.objOrNull("file_inline", "file")
        val tsRaw = longIn(srcs, "time", "timestamp", "date", "send_time", "created_at")
        val reply = strIn(srcs, "reply_to_message_id", "reply_id")
        val sender = strIn(srcs, "author_object_guid", "author_guid", "sender_guid", "sender_id", "from_guid")
        return ShadMessageInfo(
            messageId = strIn(srcs, "message_id", "id"),
            senderGuid = sender,
            isMine = sender.isNotBlank() && cachedMeGuid.isNotBlank() && sender == cachedMeGuid,
            text = strIn(srcs, "text", "message", "body"),
            timestamp = toMs(tsRaw),
            type = strIn(srcs, "type", "message_type").ifBlank { "Text" },
            replyToId = reply.ifBlank { null },
            fileId = fileObj?.str("file_id", "id") ?: strIn(srcs, "file_id", "fileId"),
            fileName = fileObj?.str("file_name", "name") ?: strIn(srcs, "file_name"),
            mimeType = fileObj?.str("mime", "mime_type") ?: strIn(srcs, "mime_type", "mime"),
            fileSize = (fileObj?.longOrNull("size", "file_size") ?: 0L)
                .let { if (it == 0L) longIn(srcs, "file_size", "size") else it },
            dcId = fileObj?.intOrNull("dc_id") ?: 0,
            accessHash = fileObj?.str("access_hash_rec", "access_hash") ?: "",
            seenCount = longIn(srcs, "seen_count", "seen", "is_seen", "seenCount").toInt()
        )
    }

    override suspend fun getChatUpdates(state: Long): Pair<List<ShadChatInfo>, Long> {
        val input = buildJsonObject { put("state", JsonPrimitive(state)) }
        val res = call("getChatsUpdates", input, auth, notAuthorized = false)
        val chats = res.arr("chats", "updates", "data").mapNotNull { el ->
            runCatching { parseChat(el.jsonObject) }.getOrNull()
        }.filter { it.guid.isNotBlank() }
        return chats to (res.longOrNull("state", "new_state") ?: state)
    }

    override suspend fun sendMessage(chatGuid: String, text: String, replyToId: String?): String {
        val input = buildJsonObject {
            put("object_guid", JsonPrimitive(chatGuid))
            put("rnd", JsonPrimitive(SecureRandom().nextInt(Int.MAX_VALUE).toString()))
            put("text", JsonPrimitive(text))
            if (!replyToId.isNullOrBlank()) put("reply_to_message_id", JsonPrimitive(replyToId))
        }
        val res = call("sendMessage", input, auth, notAuthorized = false)
        val id = extractSentMessageId(res)
        if (id.isBlank()) throw ShadException.Server("سرور شناسه پیام ارسال‌شده را برنگرداند.")
        return id
    }

    private fun extractSentMessageId(res: JsonObject): String {
        val mu = res.objOrNull("message_update")
        val innerMsg = mu?.objOrNull("message") ?: res.objOrNull("message")
        return mu?.str("message_id")?.ifBlank { null }
            ?: innerMsg?.str("message_id")?.ifBlank { null }
            ?: res.str("message_id", "id")
    }

    override suspend fun deleteMessages(chatGuid: String, messageIds: List<String>, deleteForAll: Boolean) {
        // Shad accepts at most 50 ids per call (darkob chunks the same way);
        // each chunk is confirmed by the server before we move on.
        for (chunk in messageIds.chunked(50)) {
            val input = buildJsonObject {
                put("object_guid", JsonPrimitive(chatGuid))
                put("message_ids", JsonArray(chunk.map { JsonPrimitive(it) }))
                put("type", JsonPrimitive(if (deleteForAll) "Global" else "Local"))
            }
            call("deleteMessages", input, auth, notAuthorized = false)
        }
    }

    override suspend fun editMessage(chatGuid: String, messageId: String, newText: String) {
        val input = buildJsonObject {
            put("object_guid", JsonPrimitive(chatGuid))
            put("message_id", JsonPrimitive(messageId))
            put("text", JsonPrimitive(newText))
        }
        call("editMessage", input, auth, notAuthorized = false)
    }

    override suspend fun forwardMessage(fromChatGuid: String, messageId: String, toChatGuid: String) {
        // No verified forward RPC in the public clients; forward by copying
        // the source message through the verified getMessages/send path.
        val source = getMessages(fromChatGuid, 100).firstOrNull { it.messageId == messageId }
            ?: throw ShadException.Server("پیام مبدأ برای بازنشر یافت نشد.")
        if (source.fileId.isNotBlank() && source.accessHash.isNotBlank()) {
            sendFile(
                toChatGuid,
                ShadFileMeta(source.fileId, source.fileName, source.mimeType, source.fileSize, source.dcId, source.accessHash),
                source.text
            )
        } else {
            sendMessage(toChatGuid, source.text, null)
        }
    }

    // ---------- files ----------

    override suspend fun sendReaction(chatGuid: String, messageId: String, emoji: String) {
        val input = buildJsonObject {
            put("object_guid", JsonPrimitive(chatGuid))
            put("message_id", JsonPrimitive(messageId))
            put("reaction", JsonPrimitive(emoji))
            put("emoji", JsonPrimitive(emoji))
        }
        call("sendReaction", input, auth, notAuthorized = false)
    }

    override suspend fun uploadFile(bytes: ByteArray, fileName: String, mimeType: String): ShadFileMeta {
        if (bytes.size.toLong() > MAX_FILE_SIZE) {
            throw ShadException.Server("حجم فایل بیشتر از سقف شاد (۱۰۰ مگابایت) است.")
        }
        val reqInput = buildJsonObject {
            put("file_name", JsonPrimitive(fileName))
            put("size", JsonPrimitive(bytes.size))
            put("mime", JsonPrimitive(mimeType))
        }
        val res = call("requestSendFile", reqInput, auth, notAuthorized = false)
        val fileId = res.str("id", "file_id")
        val uploadUrl = normalizeUploadUrl(res.str("upload_url"))
        val accessSend = res.str("access_hash_send")
        val dcId = res.intOrNull("dc_id") ?: 0
        if (fileId.isBlank() || uploadUrl.isBlank() || accessSend.isBlank()) {
            throw ShadException.Server("پاسخ ناقص سرور برای آپلود فایل (فیلدهای: ${res.keys.joinToString(",")})")
        }
        val chunkSize = 128 * 1024
        val total = maxOf(1, (bytes.size + chunkSize - 1) / chunkSize)
        var accessRec: String? = null
        var offset = 0
        for (part in 1..total) {
            val len = min(chunkSize, bytes.size - offset)
            val chunk = bytes.copyOfRange(offset, offset + len)
            val headers = mapOf(
                "access-hash-send" to accessSend,
                "auth" to auth,
                "file-id" to fileId,
                "part-number" to part.toString(),
                "total-part" to total.toString(),
                "chunk-size" to len.toString(),
                "Content-Type" to "application/octet-stream"
            )
            val (respBytes, _) = withContext(Dispatchers.IO) { transport.postBytes(uploadUrl, chunk, headers) }
            val respObj = runCatching { json.parseToJsonElement(respBytes.decodeToString()).jsonObject }.getOrNull()
                ?: throw ShadException.Server("پاسخ نامفهوم سرور هنگام آپلود بخش $part")
            if (respObj.str("status_det") != "OK") {
                throw ShadException.Server("آپلود بخش $part ناموفق بود: ${respObj.str("status_det")}")
            }
            val dataObj = respObj.objOrNull("data")
            accessRec = dataObj?.str("access_hash_rec")?.ifBlank { null } ?: accessRec
            offset += len
        }
        val rec = accessRec ?: throw ShadException.Server("سرور access_hash_rec را برنگرداند.")
        return ShadFileMeta(fileId = fileId, fileName = fileName, mimeType = mimeType, size = bytes.size.toLong(), dcId = dcId, accessHash = rec)
    }

    private fun normalizeUploadUrl(raw: String): String {
        if (raw.isBlank()) return ""
        var url = raw.trim()
        if (!url.startsWith("http")) url = "https://$url"
        if (!url.contains(".ashx")) url = url.trimEnd('/') + "/UploadFile.ashx"
        return url
    }

    override suspend fun sendFile(chatGuid: String, file: ShadFileMeta, caption: String): String {
        val fileInline = buildJsonObject {
            put("file_name", JsonPrimitive(file.fileName))
            put("size", JsonPrimitive(file.size))
            put("type", JsonPrimitive("File"))
            put("mime", JsonPrimitive(file.mimeType))
            put("file_id", JsonPrimitive(file.fileId))
            put("dc_id", JsonPrimitive(file.dcId))
            put("access_hash_rec", JsonPrimitive(file.accessHash))
        }
        val input = buildJsonObject {
            put("object_guid", JsonPrimitive(chatGuid))
            put("rnd", JsonPrimitive(SecureRandom().nextInt(Int.MAX_VALUE).toString()))
            put("file_inline", fileInline)
            if (caption.isNotBlank()) put("text", JsonPrimitive(caption))
        }
        val res = call("sendMessage", input, auth, notAuthorized = false)
        val id = extractSentMessageId(res)
        if (id.isBlank()) throw ShadException.Server("سرور شناسه پیام فایل را برنگرداند.")
        return id
    }

    override suspend fun downloadFile(file: ShadFileMeta): ByteArray {
        // darkob parity: storage host is deterministic per DC id.
        val base = withContext(Dispatchers.IO) { transport.storages() }[file.dcId.toString()]
            ?: "https://shstorage${file.dcId}.iranlms.ir"
        val url = if (base.endsWith("GetFile.ashx")) base
        else base.trimEnd('/') + "/GetFile.ashx"
        val out = ByteArrayOutputStream()
        val chunkSize = 1024 * 1024
        var start = 0L
        var guard = 0
        while (guard++ < 10000) {
            var end = start + chunkSize - 1
            if (file.size > 0) end = min(end, file.size - 1)
            val headers = mapOf(
                "access-hash-rec" to file.accessHash,
                "auth" to auth,
                "file-id" to file.fileId,
                "start-index" to start.toString(),
                "last-index" to end.toString(),
                "Content-Type" to "text/plain"
            )
            val (bytes, respHeaders) = withContext(Dispatchers.IO) { transport.postBytes(url, ByteArray(0), headers) }
            if (bytes.isEmpty()) break
            out.write(bytes)
            start += bytes.size
            val total = respHeaders["total_length"]?.toLongOrNull() ?: file.size
            if (total > 0 && start >= total) break
            if (file.size > 0 && start >= file.size) break
        }
        return out.toByteArray()
    }

    override suspend fun seenChats(chatGuid: String, lastMessageId: String) {
        // Real Shad read receipt (darkob seen_chats.py): the server marks
        // everything up to lastMessageId as read for this account.
        val seenList = buildJsonObject { put(chatGuid, JsonPrimitive(lastMessageId)) }
        val input = buildJsonObject { put("seen_list", seenList) }
        call("seenChats", input, auth, notAuthorized = false)
    }

    override suspend fun deleteChatHistory(chatGuid: String, lastMessageId: String) {
        // Real server-side history deletion (darkob delete_chat_history.py).
        val input = buildJsonObject {
            put("object_guid", JsonPrimitive(chatGuid))
            put("last_message_id", JsonPrimitive(lastMessageId))
        }
        call("deleteChatHistory", input, auth, notAuthorized = false)
    }

    override suspend fun logout() {
        runCatching { call("unregisterDevice", JsonObject(emptyMap()), auth, notAuthorized = false) }
        auth = ""
    }

    companion object {
        const val MAX_FILE_SIZE = 104857600L
    }
}
