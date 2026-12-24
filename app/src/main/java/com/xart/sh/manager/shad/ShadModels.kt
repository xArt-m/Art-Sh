package com.xart.sh.manager.shad

import kotlinx.serialization.Serializable

/**
 * Wire models for the Shad (IranLMS) API v6.
 *
 * The protocol is unofficial/undocumented (see API_DOCUMENTATION.md):
 * every operation is a POST with an envelope
 *   { "api_version": "6", "auth": "...", "data_enc": "...", "sign": "..." }
 * where data_enc is AES-256-CBC(JSON {method, input, client}) and sign is
 * an RSA-SHA256 signature. Field names below follow the public clients
 * (MAXRubika Shad docs, Esi098/Shad-api, shad-serializer-laravel).
 */
@Serializable
data class ShadEnvelope(
    val api_version: String = "6",
    val auth: String = "",
    val data_enc: String = "",
    val sign: String = ""
)

@Serializable
data class ShadRequestBody(
    val method: String,
    val input: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(emptyMap()),
    val client: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(emptyMap())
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
    val fileSize: Long = 0L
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
