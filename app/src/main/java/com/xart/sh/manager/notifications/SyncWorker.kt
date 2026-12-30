package com.xart.sh.manager.notifications

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xart.sh.manager.XArtApp
import java.util.concurrent.TimeUnit

/**
 * Periodic background sync for every connected account.
 *
 * Note (see KNOWN_ISSUES.md): periodic WorkManager polling is a fallback.
 * Reliable real-time delivery needs Shad's WebSocket update channel
 * (darkob listens on WS and recovers via the timestamp-state
 * getChatsUpdates event stream). Until that path is verified live for
 * Shad, this worker runs the proven full sync; the foreground loop uses
 * light first-page polls (MessagingRepository.pollUpdates).
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as XArtApp
        val accounts = app.container.accountManager.accounts()
        for (account in accounts) {
            runCatching { app.container.messaging.syncAccount(account) }
        }
        return Result.success()
    }

    companion object {
        private const val UNIQUE = "xart-sync"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
