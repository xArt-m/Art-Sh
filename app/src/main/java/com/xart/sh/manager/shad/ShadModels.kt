package com.xart.sh.manager.shad

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Wire models for the Shad (IranLMS API v6).
 *
 * Every operation is a POST with an envelope:
 *   { "api_version":"6", "auth": obfuscated(token) | "tmp_session": tmp,
 *     "data_enc": AES-256-CBC(passphrase(secret), IV=0) of {method,input,client},
 *     "sign": base64(RSA-SHA256(data_enc)) }        // authorized calls only
 * Responses are {status, status_det, data} possibly with a top-level
 * data_enc that decrypts (same secret) to that same shape.
 *
 * Field shapes verified against the live service by the public clients
 * Esi098/Shad-api and aioshad (extracted from the web bundle 4.4.26).
 */

/** The `client` object embedded in every encrypted payload (web client). */
val ShadClientInfo: JsonObject = buildJsonObject {
    put("app_name", JsonPrimitive("Main"))
    put("app_version", JsonPrimitive("4.4.26"))
    put("platform", JsonPrimitive("Web"))
    put("package", JsonPrimitive("web.shad.ir"))
    put("lang_code", JsonPrimitive("fa"))
}

const val SHAD_APP_VERSION = "4.4.26"

@Serializable
data class ShadEnvelope(
    val api_version: String = "6",
    val auth: String? = null,
    val tmp_session: String? = null,
    val data_enc: String = "",
    val sign: String? = null
)

@Serializable
data class ShadRequestBody(
    val method: String,
    val input: JsonObject = JsonObject(emptyMap()),
    val client: JsonObject = ShadClientInfo
)

data class ShadUserInfo(
    val userGuid: String,
    val firstName: String = "",
    val lastName: String = "",
    val username: String = "",
    val phone: String = "",
    val avatarUrl: String = ""
) {
    val displayName: String get() = "$firstName $lastName".trim().ifEmpty { username.ifEmpty { phone } }
}

data class ShadChatInfo(
    val guid: String,
    val title: String,
    val isGroup: Boolean = false,
    val isChannel: Boolean = false,
    val lastMessage: String = "",
    val lastMessageAt: Long = 0L,
    val unreadCount: Int = 0,
    val avatarUrl: String = "",
    val contactPhone: String = "",
    val contactUsername: String = ""
)

data class ShadMessageInfo(
    val messageId: String,
    val senderGuid: String,
    val isMine: Boolean,
    val text: String,
    val timestamp: Long,
    val type: String = "text",
    val replyToId: String? = null,
    val fileId: String = "",
    val fileName: String = "",
    val mimeType: String = "",
    val fileSize: Long = 0L,
    val dcId: Int = 0,
    val accessHash: String = "",
    /** Server seen marker for own messages; 0 = not seen / unknown. */
    val seenCount: Int = 0
)

data class ShadFileMeta(
    val fileId: String,
    val fileName: String,
    val mimeType: String,
    val size: Long,
    val dcId: Int = 0,
    val accessHash: String = ""
)

data class ShadLoginResult(
    val auth: String,
    val user: ShadUserInfo
)
