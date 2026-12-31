@file:Suppress("unused")

package org.thunderdog.challegram.shad

import android.content.Context
import android.util.Log
import com.xart.sh.manager.shad.ShadEngineContainer

/**
 * xArt Sh 1.11 — process-wide start-up of the Shad stack.
 *
 * Called ONCE from [org.thunderdog.challegram.BaseApplication.onCreate], before
 * Telegram X's `TdlibManager` starts creating TDLib clients:
 *
 *  1. builds (or reuses) the real Shad engine container — the same Room DB,
 *     encrypted session store, [com.xart.sh.manager.accounts.AccountManager]
 *     and [com.xart.sh.manager.messaging.MessagingRepository] that v1.10 used;
 *  2. installs [ShadAdapter] as the local `org.drinkless.tdlib.Client`
 *     dispatcher, so every TdApi request Telegram X sends is answered by the
 *     real Shad engine instead of failing with "not attached".
 *
 * Nothing here talks to any Telegram endpoint: the only network destinations
 * reachable from this process are the Shad hosts configured inside
 * `shad-engine` (`ShadTransport`).
 */
object ShadBootstrap {

    private const val TAG = "ShadBootstrap"
    @Volatile private var initialized = false

    /** Idempotent: safe to call from Application.onCreate and from services. */
    @JvmStatic
    fun install(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val app = context.applicationContext
            // The engine build (Room + Keystore-backed SecureStore) must never be
            // able to prevent the app from starting: a failure is logged and the
            // app keeps running (every Shad RPC then answers 501/503 — honest,
            // no crash, no fake data).
            val container = try {
                ShadEngineContainer.init(app, NotificationHelper(app))
            } catch (e: Throwable) {
                Log.e(TAG, "ShadEngineContainer.init failed; Shad engine unavailable", e)
                org.thunderdog.challegram.unsorted.StartupCrashLogger.record("ShadEngineContainer.init", e)
                null
            }
            // The adapter is installed even when the container failed: with a
            // null engine it answers every Shad RPC with 503 "Shad engine is
            // not ready yet", which is honest — and, crucially, Telegram X's
            // start-up calls then get a real TdApi answer instead of hitting
            // an unattached Client (which used to end in System.exit(1)).
            ShadAdapter.install(container, app)
            // Periodic background sync for all connected Shad accounts
            // (WorkManager). Best-effort: a missing WorkManager runtime must
            // never crash start-up, and no sync happens without it.
            runCatching { com.xart.sh.manager.shad.ShadSyncWorker.schedule(app) }
                .onFailure { Log.w(TAG, "ShadSyncWorker.schedule failed", it) }
            // Real-time delivery: while a Shad WebSocket is connected the app
            // holds a genuine foreground service so Android does not kill the
            // socket the moment the UI is backgrounded.
            runCatching { installRealtimeServiceHooks(app, container) }
                .onFailure { Log.w(TAG, "realtime service hooks failed", it) }
            initialized = true
            Log.i(TAG, "Shad engine installed (ShadAdapter is the TDLib dispatcher)")
        }
    }

    /** True once [install] completed. */
    @JvmStatic
    fun isInstalled(): Boolean = initialized

    /**
     * Holds a real foreground service (`FetchNotificationService`, the app's
     * existing messaging foreground service) while at least one Shad WebSocket
     * is connected, and stops it when the last socket closes. The service
     * shows the app's own "receiving messages" notification — never a fake
     * message — and keeps the socket process alive in the background.
     */
    private fun installRealtimeServiceHooks(app: Context, container: com.xart.sh.manager.shad.ShadEngineContainer?) {
        val messaging = container?.messaging ?: return
        messaging.onRealtimeStarted = {
            runCatching {
                org.thunderdog.challegram.service.FetchNotificationService.startForegroundTask(
                    app,
                    org.thunderdog.challegram.core.Lang.getString(org.thunderdog.challegram.R.string.RetrievingMessages),
                    null,
                    org.thunderdog.challegram.U.getOtherNotificationChannel(),
                    org.thunderdog.challegram.R.drawable.baseline_sync_white_24,
                    SHAD_REALTIME_PUSH_ID,
                    0,
                    me.vkryl.core.lambda.RunnableBool { }
                )
            }
        }
        messaging.onRealtimeStopped = {
            runCatching {
                org.thunderdog.challegram.service.FetchNotificationService.stopForegroundTask(
                    app, SHAD_REALTIME_PUSH_ID, 0
                )
            }
        }
    }

    /** Push id used for the Shad real-time foreground-service task only. */
    private const val SHAD_REALTIME_PUSH_ID = -0x5A17L
}
