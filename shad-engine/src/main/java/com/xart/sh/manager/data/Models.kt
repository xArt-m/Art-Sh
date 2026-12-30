package com.xart.sh.manager.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Archive bucket for a conversation. 0 = main list, 1 = Archive 1, 2 = Archive 2. */
object Archive {
    const val MAIN = 0
    const val ONE = 1
    const val TWO = 2
}

enum class AccountStatus { CONNECTED, CONNECTING, DISCONNECTED, ERROR, LOGGING_IN }

enum class MessageType { TEXT, IMAGE, VIDEO, VOICE, AUDIO, DOCUMENT, FILE, STICKER, LOCATION, UNKNOWN }

enum class MessageStatus { SENDING, SENT, DELIVERED, READ, FAILED }

/**
 * One authenticated Shad account. There is NO hardcoded account limit:
 * the number of rows is bounded only by device resources and the service.
 *
 * [authRef] / [privateKeyRef] are keys into the encrypted SecureStore —
 * raw tokens and keys are never stored in the Room database.
 */
@Entity(tableName = "accounts")
data class ShadAccount(
    @PrimaryKey val id: String,                 // local uuid
    val phone: String,                          // normalized, English digits
    val displayName: String = "",
    val username: String = "",
    val userGuid: String = "",                  // Shad GUID
    val avatarUrl: String = "",
    val status: AccountStatus = AccountStatus.DISCONNECTED,
    val unreadCount: Int = 0,
    val isActive: Boolean = false,
    val authRef: String = "",                   // SecureStore key
    val privateKeyRef: String = "",             // SecureStore key
    val deviceGuid: String = "",
    val lastSyncAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * A unified-inbox conversation. The composite identity is
 * (accountId + shadGuid): conversations from different accounts are
 * NEVER merged, even if the contact name/phone matches.
 */
@Entity(
    tableName = "chats",
    indices = [Index("accountId"), Index("shadGuid"), Index("archive"), Index("lastMessageAt")]
)
data class Chat(
    @PrimaryKey val id: String,                 // "$accountId:$shadGuid"
    val accountId: String,
    val shadGuid: String,
    val title: String,
    val avatarUrl: String = "",
    val isGroup: Boolean = false,
    val isChannel: Boolean = false,
    val lastMessage: String = "",
    val lastMessageAt: Long = 0L,
    val unreadCount: Int = 0,
    val isOnline: Boolean = false,
    val lastSeenAt: Long = 0L,
    val isTyping: Boolean = false,
    val archive: Int = Archive.MAIN,
    val isMuted: Boolean = false,
    val contactPhone: String = "",
    val contactUsername: String = "",
    val lastMessageStatus: MessageStatus = MessageStatus.SENT
)

@Entity(
    tableName = "messages",
    indices = [Index("chatId"), Index("accountId"), Index("timestamp")]
)
data class Message(
    @PrimaryKey val id: String,                 // "$accountId:$shadMessageId" or local uuid
    val chatId: String,
    val accountId: String,
    val shadMessageId: String = "",
    val senderGuid: String = "",
    val isMine: Boolean = false,
    val type: MessageType = MessageType.TEXT,
    val text: String = "",                      // original text, never rewritten
    val timestamp: Long = 0L,
    val replyToId: String? = null,
    val replyToText: String? = null,
    val replyToSender: String? = null,
    val fileId: String = "",
    val fileName: String = "",
    val mimeType: String = "",
    val fileSize: Long = 0L,
    val localPath: String = "",
    val status: MessageStatus = MessageStatus.SENT,
    val isEdited: Boolean = false,
    val isDeleted: Boolean = false
)

/** General quick message (independent of phone detection). Unlimited count. */
@Entity(tableName = "quick_messages")
data class QuickMessage(
    @PrimaryKey val id: String,
    val title: String,
    val body: String,
    val enabled: Boolean = true,
    val sortOrder: Int = 0,
    val category: String = ""
)

/** Phone-based quick reply template. Unlimited count. */
@Entity(tableName = "phone_replies")
data class PhoneReply(
    @PrimaryKey val id: String,
    val title: String,
    val body: String,
    val enabled: Boolean = true,
    val sortOrder: Int = 0
)

/**
 * Saved two-step verification credential. [encryptedRef] points into the
 * encrypted SecureStore; the password itself is never in the database.
 * A credential is only ever offered for the account it is associated with
 * (or, if unassociated, only after explicit operator confirmation).
 */
@Entity(tableName = "two_step_credentials")
data class TwoStepCredential(
    @PrimaryKey val id: String,
    val label: String,
    val accountPhone: String? = null,           // normalized phone, null = unassociated
    val encryptedRef: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
