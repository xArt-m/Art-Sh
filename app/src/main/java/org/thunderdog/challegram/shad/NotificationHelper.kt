package org.thunderdog.challegram.shad

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.xart.sh.manager.messaging.MessagingRepository
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.tool.Intents
import org.thunderdog.challegram.tool.UI

/**
 * xArt Sh 1.11 — message notifications for all connected Shad accounts.
 *
 * Every notification is derived from a REAL incoming Shad message that the
 * engine already stored (see `MessagingRepository.notifyFreshIncoming`); the
 * engine's dedup ledger (`account|chat|messageId`) is what guarantees one
 * notification per message, across syncs, worker re-runs, reconnects and app
 * restarts. This class only renders it:
 *
 *  - one private-message channel and one group channel;
 *  - a per-account notification tag so two accounts can never overwrite or
 *    reveal each other's notification;
 *  - a tap target that opens the app on the right TGX account, with the chat
 *    id passed through when it can be resolved;
 *  - the Android 13+ runtime permission is checked (and requested by the UI)
 *    instead of being assumed.
 */
class NotificationHelper(private val context: Context) : MessagingRepository.ChatNotifier {

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_MESSAGES) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_MESSAGES,
                    "پیام‌های شاد",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "اعلان پیام‌های جدید از همه حساب‌های شاد" }
            )
        }
        if (nm.getNotificationChannel(CHANNEL_MESSAGES_GROUP) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_MESSAGES_GROUP,
                    "پیام‌های گروهی شاد",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "اعلان پیام‌های جدید گروه‌ها و کانال‌های شاد" }
            )
        }
    }

    /** True when the OS actually allows this app to post notifications. */
    private fun canNotify(): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !nm.areNotificationsEnabled()) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    override fun showMessageNotification(
        accountId: String,
        chatGuid: String,
        messageId: String,
        senderName: String,
        chatTitle: String,
        accountLabel: String,
        preview: String,
        unreadCount: Int,
        showPreview: Boolean,
        vibration: Boolean,
        sound: Boolean
    ) {
        ensureChannels()
        // Never post silently into a permission we do not hold: report it and
        // let the UI ask for POST_NOTIFICATIONS on Android 13+.
        if (!canNotify()) {
            NotificationPermission.requestIfNeeded()
            return
        }
        val text = if (showPreview) preview else "پیام جدید دریافت شد"
        val channel = CHANNEL_MESSAGES
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(senderName)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSubText("حساب: $accountLabel")
            .setGroup(GROUP_MESSAGES)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
        if (unreadCount > 0) {
            builder.setNumber(unreadCount)
        }
        if (vibration) builder.setVibrate(longArrayOf(0, 220, 120, 220))
        if (sound) builder.setSound(android.provider.Settings.System.DEFAULT_NOTIFICATION_URI)

        // Tap target: open Telegram X on the account that owns this message,
        // and the chat itself when the chat id can be resolved for this app.
        val intent = tapIntent(accountId, chatGuid, messageId)
        if (intent != null) {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pending = PendingIntent.getActivity(context, notificationKey(accountId, chatGuid, messageId), intent, flags)
            builder.setContentIntent(pending)
        }

        val notification = builder.build()
        runCatching {
            // Per-account TAG: notifications from different accounts can never
            // collide in the notification shade, even for the same chat guid.
            NotificationManagerCompat.from(context).notify(
                accountId,
                notificationKey(accountId, chatGuid, messageId),
                notification
            )
        }
    }

    /**
     * A real intent into Telegram X's own launch activity. When the owning
     * TGX account id is known the chat is opened directly
     * (`Intents.ACTION_OPEN_CHAT`); otherwise the app opens normally — the
     * notification never points at something that does not exist.
     */
    private fun tapIntent(accountId: String, chatGuid: String, messageId: String): Intent? {
        return runCatching {
            val tgxAccountId = ShadAdapter.tgxAccountFor(accountId)
            if (tgxAccountId != null) {
                val chatId = ShadAdapter.tdChatIdFor(accountId, chatGuid)
                if (chatId != 0L) {
                    val intent = Intents.valueOfLocalChatId(tgxAccountId, chatId, 0L)
                    // MainActivity reads `chat_id` first; `local_id` would be
                    // resolved through Telegram X's own settings map, which
                    // has no entry for a Shad chat. Setting the real id here
                    // makes the tap open the exact conversation.
                    intent.putExtra("chat_id", chatId)
                    intent.setClass(context, MainActivity::class.java)
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    return@runCatching intent
                }
            }
            val launch = UI.getContext().packageManager.getLaunchIntentForPackage(context.packageName)
            launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            launch
        }.getOrNull()
    }

    /** Stable per-message notification code (account+chat+message). */
    private fun notificationKey(accountId: String, chatGuid: String, messageId: String): Int =
        "$accountId|$chatGuid|$messageId".hashCode()

    companion object {
        const val CHANNEL_MESSAGES = "xart_messages"
        const val CHANNEL_MESSAGES_GROUP = "xart_messages_group"
        const val GROUP_MESSAGES = "xart_messages_group"
    }
}
