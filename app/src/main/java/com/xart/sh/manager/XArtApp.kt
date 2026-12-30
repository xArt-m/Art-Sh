package com.xart.sh.manager

import android.app.Application
import com.xart.sh.manager.accounts.AccountManager
import com.xart.sh.manager.core.PreferencesStore
import com.xart.sh.manager.data.AppDatabase
import com.xart.sh.manager.messaging.MessagingRepository
import com.xart.sh.manager.notifications.NotificationHelper
import com.xart.sh.manager.notifications.SyncWorker
import com.xart.sh.manager.security.SecureStore
import com.xart.sh.manager.security.TwoStepVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Manual dependency container (kept dependency-light on purpose). */
class AppContainer(context: Application) {
    val db: AppDatabase = AppDatabase.get(context)
    val secureStore: SecureStore = SecureStore(context)
    val vault: TwoStepVault = TwoStepVault(db, secureStore)
    val accountManager: AccountManager = AccountManager(db, secureStore, vault)
    val notifications: NotificationHelper = NotificationHelper(context)
    val prefs: PreferencesStore = PreferencesStore(context)
    val messaging: MessagingRepository = MessagingRepository(db, accountManager, notifications, prefs)
    /**
     * One-shot composer prefill keyed by chatId ("accountId:shadGuid"), used
     * when the user picks a real phone number or quick message from the
     * Numbers & Contacts screen. Text is always inserted into the composer
     * for review/editing and never sent automatically.
     */
    val pendingDraft = java.util.concurrent.ConcurrentHashMap<String, String>()
}

class XArtApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notifications.ensureChannels()
        SyncWorker.schedule(this)
        // Foreground sync: the inbox is fresh within seconds of opening
        // the app (the periodic worker above is only a fallback).
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            runCatching { container.messaging.syncAllAccounts() }
        }
    }
}
