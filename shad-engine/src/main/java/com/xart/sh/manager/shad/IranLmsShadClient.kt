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
            parseUser(userObj)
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

    override suspend fun getUserInfo(userGuid: String): ShadUserInfo {
        val input = if (userGuid.isBlank()) JsonObject(emptyMap())
        else buildJsonObject { put("user_guid", JsonPrimitive(userGuid)) }
        val res = call("getUserInfo", input, auth, notAuthorized = false)
        val user = res.objOrNull("user") ?: res
        return parseUser(user)
    }

    /**
     * Maps a real `user` object (getUserInfo / signIn / members / abs_object)
     * field-for-field. Nothing is filled in when the server omits it.
     */
    private fun parseUser(u: JsonObject): ShadUserInfo {
        val online = u.objOrNull("online_time")
        val avatar = u.objOrNull("avatar_thumbnail")?.let { parseAvatarFile(it) }
        return ShadUserInfo(
            userGuid = u.str("user_guid", "guid", "id", "object_guid"),
            firstName = u.str("first_name", "firstName"),
            lastName = u.str("last_name", "lastName"),
            username = u.str("username", "user_name"),
            phone = u.str("phone_number", "phone"),
            avatarUrl = u.str("avatar", "avatar_url", "photo", "photo_url", "profile_photo"),
            avatar = avatar,
            lastOnline = u.longOrNull("last_online") ?: 0L,
            onlineTimeType = online?.str("type") ?: "",
            onlineTimeExact = online?.longOrNull("exact_time") ?: 0L,
            onlineTimeApproximate = online?.str("approximate_period") ?: "",
            bio = u.str("bio"),
            isVerified = u.boolOrNull("is_verified") == true,
            isDeleted = u.boolOrNull("is_deleted") == true
        )
    }

    /** `avatar_thumbnail` / `thumbnail` / `main` → real file descriptor, or null. */
    private fun parseAvatarFile(o: JsonObject): ShadFileMeta? {
        val fileId = o.str("file_id", "id")
        val access = o.str("access_hash_rec", "access_hash")
        if (fileId.isBlank() || access.isBlank()) return null
        return ShadFileMeta(
            fileId = fileId,
            fileName = "",
            // Real `mime` field; a bare subtype ("jpg") is normalised to a MIME type.
            mimeType = o.str("mime", "mime_type").let { raw ->
                when {
                    raw.isBlank() -> "image/jpeg"
                    raw.contains('/') -> raw
                    else -> "image/" + raw
                }
            },
            size = o.longOrNull("size") ?: 0L,
            dcId = o.intOrNull("dc_id") ?: 0,
            accessHash = access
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

    /**
     * Maps a real `ChatFromServer` object (getChats / getChatsUpdates /
     * getChatsByID / getGroupInfo / getChannelInfo) field-for-field.
     *
     * Every field below comes from the server response. When the server omits
     * something (no `access[]`, no `avatar_thumbnail`, no `last_message`) the
     * value stays empty/null — it is never guessed.
     */
    private fun parseChat(c: JsonObject): ShadChatInfo {
        val abs = c.objOrNull("abs_object")
        val usr = c.objOrNull("user")
        val grp = c.objOrNull("group")
        val chn = c.objOrNull("channel")
        val meta = c.objOrNull("chat")
        val typedList = listOfNotNull(abs, usr, grp, chn)
        val typed = abs ?: typedList.firstOrNull() ?: JsonObject(emptyMap())
        val all = listOf(c, typed) + typedList + listOfNotNull(meta)

        val guid = strIn(listOfNotNull(c, typed, meta), "object_guid", "group_guid", "channel_guid", "user_guid", "guid", "id")
        val objectType = typed.str("type").ifBlank { strIn(listOfNotNull(usr, grp, chn), "type") }

        val firstName = strIn(listOfNotNull(typed, usr), "first_name")
        val lastName = strIn(listOfNotNull(typed, usr), "last_name")
        val titleFromServer = strIn(listOfNotNull(typed, grp, chn, meta), "title", "group_title", "channel_title", "name")
        var title = titleFromServer
        if (title.isBlank()) title = "$firstName $lastName".trim()
        // No fabricated title: when the server sent none, the GUID is only a
        // last-resort display key for the row (same as before), never a name.
        if (title.isBlank()) title = guid

        val isChannel = objectType.equals("Channel", true) || chn != null || guid.startsWith("c", true)
        val isGroup = objectType.equals("Group", true) || grp != null || (guid.startsWith("g", true) && !isChannel)
        val isBot = objectType.equals("Bot", true)
        val isService = objectType.equals("Service", true)
        val isUser = !isGroup && !isChannel && !isBot && !isService

        // REAL per-account access list: `chat.access[]` (ChatFromServer.access).
        // Distinguish "field absent" from "field present but empty": only the
        // former is unknown, the latter is the server really granting nothing.
        val accessEl = c["access"] ?: meta?.get("access") ?: typed["access"]
        val accessKnown = accessEl != null
        val access = (accessEl as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?: emptyList()

        var lastText = ""
        var lastTimeRaw = 0L
        var lastMessageId = ""
        var lastSenderGuid = ""
        var lastSenderTitle = ""
        var lastIsMine = false
        val lastEl = c["last_message"] ?: typed["last_message"] ?: meta?.get("last_message")
        if (lastEl is JsonPrimitive) {
            lastText = lastEl.content
        } else if (lastEl is JsonObject) {
            lastText = lastEl.str("text", "message", "body")
            lastMessageId = lastEl.str("message_id", "id")
            lastSenderGuid = lastEl.str("author_object_guid", "author_guid")
            lastSenderTitle = lastEl.str("author_title")
            lastIsMine = lastEl.boolOrNull("is_mine") == true
        }
        if (lastText.isBlank()) lastText = strIn(all, "last_message_text", "last_message_body")
        lastTimeRaw = longIn(listOf(c, meta ?: JsonObject(emptyMap())), "time", "last_message_time", "last_time", "update_time", "modified_time")
        if (lastTimeRaw == 0L) lastTimeRaw = longIn(all, "last_message_time", "last_time", "update_time", "modified_time", "last_activity_time")

        val avatar = typed.objOrNull("avatar_thumbnail")?.let { parseAvatarFile(it) }
            ?: meta?.objOrNull("avatar_thumbnail")?.let { parseAvatarFile(it) }

        val slowMode = c.intOrNull("slow_mode_duration")
            ?: meta?.intOrNull("slow_mode_duration")
            ?: grp?.intOrNull("slow_mode")
            ?: 0

        // Real online / last-seen of a User-type chat: read from the same
        // `user` / `abs_object` objects the server sent. Absent → 0/"" (never
        // guessed); the policy then maps an absent value to UserStatusEmpty.
        val userObj = usr ?: abs?.takeIf { abs.str("type").equals("User", true) }
        val onlineObj = userObj?.objOrNull("online_time")

        return ShadChatInfo(
            guid = guid,
            title = title,
            isGroup = isGroup,
            isChannel = isChannel,
            isUser = isUser,
            isBot = isBot,
            isService = isService,
            lastMessage = lastText,
            lastMessageAt = toMs(lastTimeRaw),
            unreadCount = intIn(all, "count_unseen", "unread_count", "unread"),
            avatarUrl = strIn(all, "avatar", "avatar_url", "photo", "photo_url", "profile_photo"),
            contactPhone = strIn(all, "phone_number", "phone"),
            contactUsername = strIn(all, "username", "user_name"),
            avatar = avatar,
            access = access,
            accessKnown = accessKnown,
            objectType = objectType,
            chatStatus = c.str("status").ifBlank { meta?.str("status") ?: "" },
            isMuted = c.boolOrNull("is_mute") == true || meta?.boolOrNull("is_mute") == true,
            isPinned = c.boolOrNull("is_pinned") == true || meta?.boolOrNull("is_pinned") == true,
            slowModeSeconds = slowMode,
            lastMessageId = lastMessageId.ifBlank { strIn(all, "last_message_id") },
            lastSeenMyMid = strIn(all, "last_seen_my_mid"),
            firstName = firstName,
            lastName = lastName,
            isVerified = typed.boolOrNull("is_verified") == true,
            isDeleted = typed.boolOrNull("is_deleted") == true,
            lastMessageSenderGuid = lastSenderGuid,
            lastMessageSenderTitle = lastSenderTitle,
            lastMessageIsMine = lastIsMine,
            createdAt = toMs(longIn(listOf(typed, c), "create_time", "time")),
            lastOnlineSec = userObj?.longOrNull("last_online") ?: 0L,
            onlineTimeType = onlineObj?.str("type") ?: "",
            onlineTimeExactSec = onlineObj?.longOrNull("exact_time") ?: 0L,
            onlineTimeApprox = onlineObj?.str("approximate_period") ?: ""
        )
    }

    override suspend fun getChatInfo(chatGuid: String): ShadChatInfo? {
        if (chatGuid.isBlank()) return null
        val input = buildJsonObject {
            put("object_guids", JsonArray(listOf(JsonPrimitive(chatGuid))))
        }
        val res = call("getChatsByID", input, auth, notAuthorized = false)
        val arr = res.arr("chats", "updated_chats", "data")
        val first = arr.firstOrNull()?.let { runCatching { it.jsonObject }.getOrNull() } ?: return null
        return parseChat(first)
    }

    override suspend fun getGroupDefaultAccess(groupGuid: String): List<String> {
        val input = buildJsonObject { put("group_guid", JsonPrimitive(groupGuid)) }
        val res = call("getGroupDefaultAccess", input, auth, notAuthorized = false)
        return res.arr("access_list").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    }

    override suspend fun getGroupInfo(groupGuid: String): ShadGroupInfo? {
        val input = buildJsonObject { put("group_guid", JsonPrimitive(groupGuid)) }
        val res = call("getGroupInfo", input, auth, notAuthorized = false)
        val group = res.objOrNull("group") ?: res
        val chatObj = res.objOrNull("chat")
        val guid = group.str("group_guid", "guid").ifBlank { groupGuid }
        val access = chatObj?.arr("access")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
        return ShadGroupInfo(
            guid = guid,
            title = group.str("group_title", "title"),
            description = group.str("description"),
            memberCount = group.longOrNull("count_members") ?: 0L,
            slowModeSeconds = group.intOrNull("slow_mode") ?: 0,
            isVerified = group.boolOrNull("is_verified") == true || chatObj?.objOrNull("abs_object")?.boolOrNull("is_verified") == true,
            isDeleted = group.boolOrNull("is_deleted") == true,
            avatar = group.objOrNull("avatar_thumbnail")?.let { parseAvatarFile(it) },
            access = access,
            chatStatus = chatObj?.str("status") ?: ""
        )
    }

    override suspend fun getChannelInfo(channelGuid: String): ShadGroupInfo? {
        val input = buildJsonObject { put("channel_guid", JsonPrimitive(channelGuid)) }
        val res = call("getChannelInfo", input, auth, notAuthorized = false)
        val ch = res.objOrNull("channel") ?: res
        val chatObj = res.objOrNull("chat")
        val guid = ch.str("channel_guid", "guid").ifBlank { channelGuid }
        val access = chatObj?.arr("access")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
        return ShadGroupInfo(
            guid = guid,
            title = ch.str("channel_title", "title"),
            description = ch.str("description"),
            memberCount = ch.longOrNull("count_members") ?: 0L,
            slowModeSeconds = 0,
            isVerified = ch.boolOrNull("is_verified") == true,
            isDeleted = ch.boolOrNull("is_deleted") == true,
            avatar = ch.objOrNull("avatar_thumbnail")?.let { parseAvatarFile(it) },
            access = access,
            chatStatus = chatObj?.str("status") ?: ""
        )
    }

    private fun parseMember(m: JsonObject): ShadMemberInfo {
        return ShadMemberInfo(
            memberGuid = m.str("member_guid", "object_guid", "user_guid"),
            firstName = m.str("first_name"),
            lastName = m.str("last_name"),
            username = m.str("username", "user_name"),
            joinType = m.str("join_type"),
            isVerified = m.boolOrNull("is_verified") == true,
            isDeleted = m.boolOrNull("is_deleted") == true,
            lastOnline = m.longOrNull("last_online") ?: 0L,
            avatar = m.objOrNull("avatar_thumbnail")?.let { parseAvatarFile(it) },
            memberType = m.str("member_type")
        )
    }

    private suspend fun membersVia(method: String, guidKey: String, guid: String, maxPages: Int = 4): List<ShadMemberInfo> {
        val out = ArrayList<ShadMemberInfo>()
        val seen = HashSet<String>()
        var startId = ""
        var page = 0
        while (page++ < maxPages) {
            val input = buildJsonObject {
                put(guidKey, JsonPrimitive(guid))
                if (startId.isNotBlank()) put("start_id", JsonPrimitive(startId))
            }
            val res = call(method, input, auth, notAuthorized = false)
            val arr = res.arr("in_chat_members", "members", "data")
            for (el in arr) {
                val obj = runCatching { el.jsonObject }.getOrNull() ?: continue
                val member = parseMember(obj)
                if (member.memberGuid.isBlank() || !seen.add(member.memberGuid)) continue
                out += member
            }
            val next = res.str("next_start_id")
            if (res.boolOrNull("has_continue") != true || next.isBlank() || next == startId) break
            startId = next
        }
        return out
    }

    override suspend fun getGroupAdminMembers(groupGuid: String): List<ShadMemberInfo> =
        membersVia("getGroupAdminMembers", "group_guid", groupGuid)

    override suspend fun getGroupAllMembers(groupGuid: String): List<ShadMemberInfo> =
        membersVia("getGroupAllMembers", "group_guid", groupGuid)

    override suspend fun getChannelAdminMembers(channelGuid: String): List<ShadMemberInfo> =
        membersVia("getChannelAdminMembers", "channel_guid", channelGuid)

    override suspend fun getChannelAllMembers(channelGuid: String): List<ShadMemberInfo> =
        membersVia("getChannelAllMembers", "channel_guid", channelGuid)

    override suspend fun getGroupAdminAccessList(groupGuid: String, memberGuid: String): List<String> {
        val input = buildJsonObject {
            put("group_guid", JsonPrimitive(groupGuid))
            put("member_guid", JsonPrimitive(memberGuid))
        }
        val res = call("getGroupAdminAccessList", input, auth, notAuthorized = false)
        return res.arr("access_list").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    }

    override suspend fun getAvatars(objectGuid: String): List<ShadAvatarInfo> {
        val input = buildJsonObject { put("object_guid", JsonPrimitive(objectGuid)) }
        val res = call("getAvatars", input, auth, notAuthorized = false)
        return res.arr("avatars").mapNotNull { el ->
            val o = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
            val id = o.str("avatar_id", "id")
            if (id.isBlank()) return@mapNotNull null
            ShadAvatarInfo(
                avatarId = id,
                main = o.objOrNull("main")?.let { parseAvatarFile(it) },
                thumbnail = o.objOrNull("thumbnail")?.let { parseAvatarFile(it) },
                createTime = o.longOrNull("create_time") ?: 0L
            )
        }
    }

    override suspend fun getMessages(chatGuid: String, limit: Int, maxId: String): List<ShadMessageInfo> {
        val input = buildJsonObject {
            put("object_guid", JsonPrimitive(chatGuid))
            put("sort", JsonPrimitive("FromMax"))
            put("limit", JsonPrimitive(limit))
            // Real backwards cursor: only messages older than `max_id`.
            if (maxId.isNotBlank()) put("max_id", JsonPrimitive(maxId))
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
        val authorType = strIn(srcs, "author_type")
        val authorTitle = strIn(srcs, "author_title")
        val rawType = strIn(srcs, "type", "message_type")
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
            senderTitle = authorTitle,
            authorType = authorType,
            rawType = rawType,
            isEdited = srcs.any { it.boolOrNull("is_edited") == true }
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

    /**
     * Real Shad reaction RPC: `actionOnMessageReaction` with
     * `{object_guid, message_id, action, reaction_id}` (confirmed against the
     * Shad API catalogue and Rubika clients that speak the same protocol).
     * Shad identifies reactions by an integer id, not by an emoji, so [emoji]
     * is mapped through [reactionIdFor]; an unknown emoji is an honest
     * [ShadException.Unsupported] instead of a made-up id.
     */
    override suspend fun sendReaction(chatGuid: String, messageId: String, emoji: String) {
        val id = reactionIdFor(emoji)
            ?: throw ShadException.Unsupported("Reaction \"$emoji\" is not available in Shad")
        val input = buildJsonObject {
            put("object_guid", JsonPrimitive(chatGuid))
            put("message_id", JsonPrimitive(messageId))
            put("action", JsonPrimitive("Add"))
            put("reaction_id", JsonPrimitive(id))
        }
        call("actionOnMessageReaction", input, auth, notAuthorized = false)
    }

    /** Shad reaction integer id for a standard emoji, or null when unknown. */
    private fun reactionIdFor(emoji: String): Int? {
        val clean = emoji.trim().trim('\uFE0F')
        return REACTION_IDS[clean]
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

        /**
         * Real Shad/Rubika reaction id ↔ emoji table (RubikaLib `ReactionsEmoji`
         * enum, ids 1..72). Shad reactions are identified by an integer id on
         * the wire; the emoji is only the display form.
         */
        val REACTION_IDS: Map<String, Int> = mapOf(
            "\u2764\uFE0F" to 1, "\uD83D\uDC4D" to 2, "\uD83D\uDC4E" to 3, "\uD83D\uDD25" to 4,
            "\uD83E\uDD70" to 5, "\uD83D\uDC4F" to 6, "\uD83C\uDDEE\uD83C\uDDF7" to 7,
            "\uD83D\uDE01" to 8, "\uD83E\uDD14" to 9, "\uD83E\uDD2F" to 10, "\uD83D\uDE31" to 11,
            "\uD83E\uDD2C" to 12, "\uD83D\uDE22" to 13, "\uD83C\uDF89" to 14, "\uD83E\uDD29" to 15,
            "\uD83E\uDD2E" to 16, "\uD83D\uDCA9" to 17, "\uD83D\uDE4F" to 18, "\uD83D\uDC4C" to 19,
            "\uD83D\uDD4A\uFE0F" to 20, "\uD83E\uDD21" to 21, "\uD83E\uDD71" to 22,
            "\uD83E\uDD74" to 23, "\uD83D\uDE0D" to 24, "\uD83D\uDC33" to 25,
            "\u2764\uFE0F\u200D\uD83D\uDD25" to 26, "\uD83C\uDF1A" to 27, "\uD83C\uDF2D" to 28,
            "\uD83D\uDCAF" to 29, "\uD83E\uDD23" to 30, "\u26A1" to 31, "\uD83C\uDF4C" to 32,
            "\uD83C\uDFC6" to 33, "\uD83D\uDC94" to 34, "\uD83E\uDD28" to 35, "\uD83D\uDE10" to 36,
            "\uD83C\uDF53" to 37, "\uD83D\uDC8B" to 38, "\uD83D\uDE08" to 39, "\uD83D\uDE34" to 40,
            "\uD83D\uDE2D" to 41, "\uD83E\uDD13" to 42, "\uD83D\uDC7B" to 43,
            "\uD83D\uDC68\u200D\uD83D\uDCBB" to 44, "\uD83D\uDC40" to 45, "\uD83C\uDF83" to 46,
            "\uD83D\uDE48" to 47, "\uD83D\uDE07" to 48, "\uD83D\uDE28" to 49, "\uD83E\uDD1D" to 50,
            "\u270D\uFE0F" to 51, "\uD83E\uDD17" to 52, "\uD83E\uDEE1" to 53, "\uD83C\uDF85" to 54,
            "\uD83C\uDF84" to 55, "\u2603\uFE0F" to 56, "\uD83D\uDC85" to 57, "\uD83E\uDD2A" to 58,
            "\uD83D\uDDFF" to 59, "\uD83C\uDD92" to 60, "\uD83D\uDC98" to 61, "\uD83D\uDE49" to 62,
            "\uD83E\uDD84" to 63, "\uD83D\uDE18" to 64, "\uD83D\uDC8A" to 65, "\uD83D\uDE4A" to 66,
            "\uD83D\uDE0E" to 67, "\uD83D\uDC7E" to 68,
            "\uD83E\uDD37\u200D\u2642\uFE0F" to 69, "\uD83E\uDD37" to 70,
            "\uD83E\uDD37\u200D\u2640\uFE0F" to 71, "\uD83D\uDE21" to 72
        )
    }
}
