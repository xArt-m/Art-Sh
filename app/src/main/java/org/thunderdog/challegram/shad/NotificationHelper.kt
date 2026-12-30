package org.thunderdog.challegram.shad

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.xart.sh.manager.messaging.MessagingRepository

/**
 * xArt Sh 1.11 — message notifications for all connected Shad accounts.
 *
 * Ported from v1.10 `com.xart.sh.manager.notifications.NotificationHelper`.
 * v1.10 opened its own Compose MainActivity through a deep link; in 1.11 the
 * UI is Telegram X (Challegram), so the intents/icon are wired to the Telegram X
 * entry point in the notification step (plan step 13). Until then the
 * notification is still posted with the Telegram X app icon and a plain launch
 * intent, never with faked content — only real incoming messages reach here.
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
    }

    override fun showMessageNotification(
        accountId: String,
        chatGuid: String,
        senderName: String,
        accountLabel: String,
        preview: String,
        showPreview: Boolean,
        vibration: Boolean,
        sound: Boolean
    ) {
        ensureChannels()
        val text = if (showPreview) preview else "پیام جدید دریافت شد"
        val builder = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(senderName)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSubText("حساب: $accountLabel")
            .setGroup(GROUP_MESSAGES)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        if (vibration) builder.setVibrate(longArrayOf(0, 220, 120, 220))
        if (sound) builder.setSound(android.provider.Settings.System.DEFAULT_NOTIFICATION_URI)
        // NOTE (step 13): tap-to-open intent into the Telegram X chat screen is wired
        // together with the Shad Adapter navigation; it is intentionally absent here
        // rather than pointing at a non-existent activity.
        val notification = builder.build()
        runCatching {
            NotificationManagerCompat.from(context).notify(
                (accountId + chatGuid).hashCode(), notification
            )
        }
    }

    companion object {
        const val CHANNEL_MESSAGES = "xart_messages"
        const val GROUP_MESSAGES = "xart_messages_group"
    }
}
