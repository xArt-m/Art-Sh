package com.xart.sh.manager.tgx

import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.data.AccountStatus
import com.xart.sh.manager.data.Chat
import com.xart.sh.manager.data.Message
import com.xart.sh.manager.data.MessageStatus
import com.xart.sh.manager.data.ShadAccount
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * The ONLY translation layer between the Shad engine's domain models and the
 * Telegram X UI. It never invents data:
 *  - unavailable phone / username stays blank (or the variable stays raw);
 *  - delivery status is copied 1:1 from the server-confirmed [MessageStatus];
 *  - chat identity remains `accountId:shadGuid` so accounts never merge.
 */
object ShadUiAdapter {

    data class UiAccount(
        val id: String,
        val phone: String,
        val displayName: String,
        val username: String,
        val userGuid: String,
        val status: AccountStatus,
        val isActive: Boolean,
        val unreadCount: Int
    ) {
        val label: String get() = displayName.ifBlank { phone }
    }

    data class UiChat(
        val id: String,
        val accountId: String,
        val shadGuid: String,
        val title: String,
        val lastMessage: String,
        val lastMessageAt: Long,
        val unreadCount: Int,
        val isMuted: Boolean,
        val isOnline: Boolean,
        val isGroup: Boolean,
        val isChannel: Boolean,
        val contactPhone: String,
        val contactUsername: String,
        val ownerLabel: String,
        val ownerPhone: String,
        val ownerStatus: AccountStatus,
        val lastMessageStatus: MessageStatus
    )

    enum class UiDelivery { PENDING, SENT, DELIVERED, READ, FAILED }

    data class UiMessage(
        val id: String,
        val chatId: String,
        val accountId: String,
        val shadMessageId: String,
        val isMine: Boolean,
        val text: String,
        val timestamp: Long,
        val status: UiDelivery,
        val isEdited: Boolean,
        val isDeleted: Boolean,
        val replyToId: String?,
        val replyToText: String?,
        val fileName: String,
        val localPath: String
    )

    fun account(a: ShadAccount): UiAccount = UiAccount(
        id = a.id,
        phone = DigitNormalizer.normalizePhone(a.phone),
        displayName = a.displayName,
        username = a.username,
        userGuid = a.userGuid,
        status = a.status,
        isActive = a.isActive,
        unreadCount = a.unreadCount
    )

    fun chat(c: Chat, owner: ShadAccount?): UiChat = UiChat(
        id = c.id,
        accountId = c.accountId,
        shadGuid = c.shadGuid,
        title = c.title.ifBlank { c.contactPhone.ifBlank { "گفتگو" } },
        lastMessage = c.lastMessage,
        lastMessageAt = c.lastMessageAt,
        unreadCount = c.unreadCount,
        isMuted = c.isMuted,
        isOnline = c.isOnline,
        isGroup = c.isGroup,
        isChannel = c.isChannel,
        contactPhone = c.contactPhone,
        contactUsername = c.contactUsername,
        ownerLabel = owner?.displayName?.ifBlank { owner.phone } ?: "",
        ownerPhone = owner?.let { DigitNormalizer.normalizePhone(it.phone) } ?: "",
        ownerStatus = owner?.status ?: AccountStatus.DISCONNECTED,
        lastMessageStatus = c.lastMessageStatus
    )

    fun message(m: Message): UiMessage = UiMessage(
        id = m.id,
        chatId = m.chatId,
        accountId = m.accountId,
        shadMessageId = m.shadMessageId,
        isMine = m.isMine,
        text = m.text,
        timestamp = m.timestamp,
        status = when (m.status) {
            MessageStatus.SENDING -> UiDelivery.PENDING
            MessageStatus.SENT -> UiDelivery.SENT
            MessageStatus.DELIVERED -> UiDelivery.DELIVERED
            MessageStatus.READ -> UiDelivery.READ
            MessageStatus.FAILED -> UiDelivery.FAILED
        },
        isEdited = m.isEdited,
        isDeleted = m.isDeleted,
        replyToId = m.replyToId,
        replyToText = m.replyToText,
        fileName = m.fileName,
        localPath = m.localPath
    )

    /**
     * All 8 smart variables, filled with genuine Shad values at insertion time.
     * Missing values leave the literal `{variable}` intact — never fabricated.
     */
    fun expandQuickTemplate(
        body: String,
        chat: UiChat,
        accountPhone: String,
        phoneSource: String,
        tappedPhone: String? = null
    ): String {
        var out = body
        val contactPhone = chat.contactPhone.takeIf { it.isNotBlank() }
        val accountNum = accountPhone.takeIf { it.isNotBlank() }
        val chosen = if (phoneSource == "ACCOUNT") accountNum ?: contactPhone else contactPhone
        val phone = tappedPhone?.takeIf { it.isNotBlank() } ?: chosen
        if (phone != null) out = out.replace("{phone}", phone)
        if (contactPhone != null) out = out.replace("{contact_phone}", contactPhone)
        if (accountNum != null) out = out.replace("{account_phone}", accountNum)
        chat.title.takeIf { it.isNotBlank() && it != "گفتگو" }?.let { out = out.replace("{name}", it) }
        chat.contactUsername.takeIf { it.isNotBlank() }?.let { out = out.replace("{username}", it.trimStart('@')) }
        out = out.replace("{date}", SimpleDateFormat("yyyy/MM/dd", Locale("fa", "IR")).format(Date()))
        out = out.replace("{time}", SimpleDateFormat("HH:mm", Locale("fa", "IR")).format(Date()))
        return out
    }

    val QUICK_VARIABLES: List<Pair<String, String>> = listOf(
        "{phone}" to "شماره انتخاب‌شده",
        "{contact_phone}" to "شماره مخاطب",
        "{account_phone}" to "شماره حساب ارسال‌کننده",
        "{name}" to "نام مخاطب",
        "{username}" to "نام کاربری",
        "{date}" to "تاریخ",
        "{time}" to "ساعت"
    )

    fun formatListTime(ts: Long): String {
        if (ts <= 0L) return ""
        val cal = Calendar.getInstance().apply { timeInMillis = ts }
        val now = Calendar.getInstance()
        val sameDay = cal.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
            cal.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
        if (sameDay) return SimpleDateFormat("HH:mm", Locale("fa", "IR")).format(Date(ts))
        val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        if (cal.get(Calendar.YEAR) == yesterday.get(Calendar.YEAR) &&
            cal.get(Calendar.DAY_OF_YEAR) == yesterday.get(Calendar.DAY_OF_YEAR)) return "دیروز"
        return SimpleDateFormat("MM/dd", Locale("fa", "IR")).format(Date(ts))
    }

    fun formatMessageTime(ts: Long): String =
        if (ts <= 0L) "" else SimpleDateFormat("HH:mm", Locale("fa", "IR")).format(Date(ts))

    fun dayKey(ts: Long): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = ts }
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    fun dayLabel(ts: Long): String {
        val now = Calendar.getInstance()
        val cal = Calendar.getInstance().apply { timeInMillis = ts }
        if (cal.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
            cal.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)) return "امروز"
        val yest = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        if (cal.get(Calendar.YEAR) == yest.get(Calendar.YEAR) &&
            cal.get(Calendar.DAY_OF_YEAR) == yest.get(Calendar.DAY_OF_YEAR)) return "دیروز"
        return SimpleDateFormat("d MMMM yyyy", Locale("fa", "IR")).format(Date(ts))
    }
}
