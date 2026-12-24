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

/** Manual dependency container (kept dependency-light on purpose). */
class AppContainer(context: Application) {
    val db: AppDatabase = AppDatabase.get(context)
    val secureStore: SecureStore = SecureStore(context)
    val vault: TwoStepVault = TwoStepVault(db, secureStore)
    val accountManager: AccountManager = AccountManager(db, secureStore, vault)
    val messaging: MessagingRepository = MessagingRepository(db, accountManager)
    val notifications: NotificationHelper = NotificationHelper(context)
    val prefs: PreferencesStore = PreferencesStore(context)
}

class XArtApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notifications.ensureChannels()
        SyncWorker.schedule(this)
    }
}
