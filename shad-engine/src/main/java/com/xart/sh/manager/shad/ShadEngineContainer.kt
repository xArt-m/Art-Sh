package com.xart.sh.manager.shad

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xart.sh.manager.accounts.AccountManager
import com.xart.sh.manager.core.PreferencesStore
import com.xart.sh.manager.data.AppDatabase
import com.xart.sh.manager.messaging.MessagingRepository
import com.xart.sh.manager.security.SecureStore
import com.xart.sh.manager.security.TwoStepVault
import java.util.concurrent.TimeUnit

/**
 * xArt Sh 1.11 — single entry point to the real Shad engine.
 *
 * Ported from v1.10 (where `XArtApp.container` wired the same objects). The
 * Telegram X UI (app module) must obtain Shad data through the Shad Adapter
 * (see docs/ADAPTER_MAPPING.md) which in turn talks to the objects exposed
 * here; nothing else in the app talks to Shad servers.
 *
 * The engine is deliberately UI-independent: notifications are supplied by the
 * app through [MessagingRepository.ChatNotifier].
 */
class ShadEngineContainer(context: Context, notifier: MessagingRepository.ChatNotifier? = null) {

    private val appContext = context.applicationContext

    val database: AppDatabase = AppDatabase.get(appContext)
    val secureStore: SecureStore = SecureStore(appContext)
    val twoStepVault: TwoStepVault = TwoStepVault(database, secureStore)
    val accountManager: AccountManager = AccountManager(database, secureStore, twoStepVault)
    val preferences: PreferencesStore = PreferencesStore(appContext)
    /**
     * The engine's HTTP transport, exposed read-only so the Shad Adapter can
     * fetch REAL bytes from URLs Shad itself returned (e.g. `chat.avatarUrl`)
     * using the same OkHttp client, headers and timeouts as every API call.
     */
    val transport: ShadTransport = ShadTransport()
    val messaging: MessagingRepository = MessagingRepository(
        db = database,
        accounts = accountManager,
        notifier = notifier,
        prefs = preferences,
        transport = transport
    )

    companion object {
        @Volatile private var instance: ShadEngineContainer? = null

        /** Must be called once from Application.onCreate() before any engine use. */
        fun init(context: Context, notifier: MessagingRepository.ChatNotifier? = null): ShadEngineContainer =
            instance ?: synchronized(this) {
                instance ?: ShadEngineContainer(context, notifier).also { instance = it }
            }

        fun get(): ShadEngineContainer =
            instance ?: error("ShadEngineContainer.init(context) has not been called")
    }
}

/**
 * Periodic background sync for every connected account (ported from v1.10
 * `SyncWorker`, which lived in the app module and cast the application to XArtApp).
 * Registered in the app manifest; WorkManager instantiates it by class name.
 */
class ShadSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val engine = ShadEngineContainer.get()
        val accounts = engine.accountManager.accounts()
        for (account in accounts) {
            // Light poll first (real server state, cheapest path) and only
            // then the full sync when the account has never been synced. This
            // keeps the background worker from re-reading every chat each run
            // while still catching up on a cold start.
            runCatching { engine.messaging.pollUpdates(account) }
            if (account.lastSyncAt <= 0L) {
                runCatching { engine.messaging.syncAccount(account) }
            }
        }
        return Result.success()
    }

    companion object {
        private const val UNIQUE = "xart-sync"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<ShadSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
