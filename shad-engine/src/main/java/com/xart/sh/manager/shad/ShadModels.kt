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
    val avatarUrl: String = "",
    /** Real `avatar_thumbnail` file descriptor from the server (null when the user has no photo). */
    val avatar: ShadFileMeta? = null,
    /** Real `last_online` epoch seconds from the server (0 when absent). */
    val lastOnline: Long = 0L,
    /** Real `online_time` type: "Exact" | "Approximate" | "" when absent. */
    val onlineTimeType: String = "",
    /** Real `online_time.exact_time` epoch seconds (0 when absent). */
    val onlineTimeExact: Long = 0L,
    /** Real `online_time.approximate_period` (Recently/WeekAgo/MonthAgo/LongAgo) or "". */
    val onlineTimeApproximate: String = "",
    val bio: String = "",
    val isVerified: Boolean = false,
    val isDeleted: Boolean = false
) {
    val displayName: String get() = "$firstName $lastName".trim().ifEmpty { username.ifEmpty { phone } }
}

data class ShadChatInfo(
    val guid: String,
    val title: String,
    val isGroup: Boolean = false,
    val isChannel: Boolean = false,
    val isUser: Boolean = false,
    val isBot: Boolean = false,
    val isService: Boolean = false,
    val lastMessage: String = "",
    val lastMessageAt: Long = 0L,
    val unreadCount: Int = 0,
    val avatarUrl: String = "",
    val contactPhone: String = "",
    val contactUsername: String = "",
    /** Real `abs_object.avatar_thumbnail` file descriptor (null when the object has no photo). */
    val avatar: ShadFileMeta? = null,
    /** Real `access[]` right names the server returned for THIS account in this chat. */
    val access: List<String> = emptyList(),
    /** True when the server object actually carried an `access` array (even if empty). */
    val accessKnown: Boolean = false,
    /** Real `chat.abs_object.type` as returned: User|Group|Channel|Bot|Service or "". */
    val objectType: String = "",
    /** Real `chat.status` (Active|ObjRemoved|NoAccess|Stopped|NotExist) or "". */
    val chatStatus: String = "",
    /** Real `chat.is_mute` from the server. */
    val isMuted: Boolean = false,
    /** Real `chat.is_pinned` from the server. */
    val isPinned: Boolean = false,
    /** Real `chat.slow_mode_duration` seconds (0 when unset). */
    val slowModeSeconds: Int = 0,
    /** Real `chat.last_message_id` (server message id, "" when absent). */
    val lastMessageId: String = "",
    /** Real `chat.last_seen_my_mid` — our own read boundary on the server. */
    val lastSeenMyMid: String = "",
    /** Real `user.first_name` / `last_name` for User-type chats. */
    val firstName: String = "",
    val lastName: String = "",
    /** Real `abs_object.is_verified` / `is_deleted`. */
    val isVerified: Boolean = false,
    val isDeleted: Boolean = false,
    /** Real `chat.last_message` author fields (empty when the server sent none). */
    val lastMessageSenderGuid: String = "",
    val lastMessageSenderTitle: String = "",
    val lastMessageIsMine: Boolean = false,
    /** Real `abs_object.timeStamp` (absent → 0). */
    val createdAt: Long = 0L,
    /** Real `count_members` from getGroupInfo / getChannelInfo (0 when absent). */
    val memberCount: Int = 0,
    /** Real `join_type` of the signed-in account in this group (Creator|Admin|Member|None) or "". */
    val joinType: String = "",
    /** Real `group.description` / `channel.description` ("" when absent). */
    val description: String = "",
    /** Real `getGroupDefaultAccess` `access_list[]` — the group's default member rights. */
    val defaultAccess: List<String> = emptyList(),
    /** True when `getGroupDefaultAccess` succeeded (an empty list is then a real answer). */
    val defaultAccessKnown: Boolean = false,
    /**
     * Real online / last-seen fields for a User-type chat, exactly as the
     * `getChats`/`getChatsByID` `user` object carried them. Nothing is
     * inferred: an absent value stays 0/"" and maps to `UserStatusEmpty`.
     */
    val lastOnlineSec: Long = 0L,
    val onlineTimeType: String = "",
    val onlineTimeExactSec: Long = 0L,
    val onlineTimeApprox: String = ""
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
    /** Real `author_title` the server sent for this message ("" when absent). */
    val senderTitle: String = "",
    /** Real `author_type` ("User" | "Bot") as returned. */
    val authorType: String = "",
    /** Real `type` field of the message as returned by the server. */
    val rawType: String = "",
    val isEdited: Boolean = false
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

/** One real entry of `getAvatars` (`data.avatars[]`). */
data class ShadAvatarInfo(
    val avatarId: String,
    /** Real `main` file descriptor (full resolution). */
    val main: ShadFileMeta? = null,
    /** Real `thumbnail` file descriptor (small). */
    val thumbnail: ShadFileMeta? = null,
    val createTime: Long = 0L
)

/** One real member of a group/channel as returned by the member RPCs. */
data class ShadMemberInfo(
    val memberGuid: String,
    val firstName: String = "",
    val lastName: String = "",
    val username: String = "",
    /** Real `join_type`: Creator | Admin | Member | None. */
    val joinType: String = "",
    val isVerified: Boolean = false,
    val isDeleted: Boolean = false,
    val lastOnline: Long = 0L,
    val avatar: ShadFileMeta? = null,
    val memberType: String = ""
)

/** Real `getGroupInfo` / `getChannelInfo` payload. */
data class ShadGroupInfo(
    val guid: String,
    val title: String = "",
    val description: String = "",
    val memberCount: Long = 0L,
    val slowModeSeconds: Int = 0,
    val isVerified: Boolean = false,
    val isDeleted: Boolean = false,
    val avatar: ShadFileMeta? = null,
    /** Real `chat.access[]` for this account, when the response carried the chat. */
    val access: List<String> = emptyList(),
    /** Real `chat` status from the server. */
    val chatStatus: String = ""
)
