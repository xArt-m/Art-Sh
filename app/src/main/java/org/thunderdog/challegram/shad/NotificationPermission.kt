package org.thunderdog.challegram.shad

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.thunderdog.challegram.tool.UI
import java.util.concurrent.atomic.AtomicBoolean

/**
 * xArt Sh 1.11 — Android 13+ notification permission.
 *
 * `POST_NOTIFICATIONS` is a RUNTIME permission on Android 13+. Telegram X's
 * own notification manager already checks it before posting real Telegram
 * notifications; this helper does the same for the real Shad notifications and
 * asks the live activity for it when the user has not granted it yet, so a
 * Shad notification is never dropped silently.
 */
object NotificationPermission {

    private val requested = AtomicBoolean(false)

    /** True when the OS will actually show a notification we post. */
    @JvmStatic
    fun isGranted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            UI.getContext(), Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Asks the foreground activity for POST_NOTIFICATIONS, at most once per
     * process. Safe from any thread; with no live activity it does nothing and
     * the next real notification retries.
     */
    @JvmStatic
    fun requestIfNeeded() {
        if (isGranted()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (!requested.compareAndSet(false, true)) return
        runCatching {
            val activity = UI.getUiContext() ?: return
            ActivityCompat.requestPermissions(
                activity, arrayOf(Manifest.permission.POST_NOTIFICATIONS), PERMISSION_REQUEST_CODE
            )
        }
    }

    const val PERMISSION_REQUEST_CODE = 0x5A1
}
