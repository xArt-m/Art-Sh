package com.xart.sh.manager.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.xart.sh.manager.MainActivity
import com.xart.sh.manager.R

/**
 * Message notifications for ALL connected accounts.
 *
 * Each notification names the sender, the connected account and a message
 * preview (subject to the operator's privacy setting). Tapping opens the
 * exact conversation under the exact account via a deep link.
 */
class NotificationHelper(private val context: Context) {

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

    fun showMessageNotification(
        accountId: String,
        chatGuid: String,
        senderName: String,
        accountLabel: String,
        preview: String,
        showPreview: Boolean = true,
        vibration: Boolean = true,
        sound: Boolean = true
    ) {
        ensureChannels()
        val deepLink = Uri.parse("xartsh://chat/$accountId/$chatGuid")
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = deepLink
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            (accountId + chatGuid).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (showPreview) preview else "پیام جدید دریافت شد"
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(senderName)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSubText("حساب: $accountLabel")
            .setGroup(GROUP_MESSAGES)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVibrate(if (vibration) longArrayOf(0, 220, 120, 220) else null)
            .setSound(
                if (sound) android.provider.Settings.System.DEFAULT_NOTIFICATION_URI else null
            )
            .build()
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
