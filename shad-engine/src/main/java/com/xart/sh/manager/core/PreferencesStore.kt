package com.xart.sh.manager.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

private val Context.prefs: DataStore<Preferences> by preferencesDataStore(name = "xart-prefs")

/** App-level preferences: theme, language, notification toggles, custom Telegram theme. */
class PreferencesStore(private val context: Context) {

    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE = stringPreferencesKey("language")
        val NOTIFICATIONS = booleanPreferencesKey("notifications")
        val NOTIFICATION_PREVIEW = booleanPreferencesKey("notification_preview")
        val CUSTOM_THEME_NAME = stringPreferencesKey("custom_theme_name")
        val CUSTOM_THEME_VERSION = longPreferencesKey("custom_theme_version")
        val PHONE_SOURCE = stringPreferencesKey("phone_variable_source")
        val NOTIFICATION_VIBRATION = booleanPreferencesKey("notification_vibration")
        val NOTIFICATION_SOUND = booleanPreferencesKey("notification_sound")
        /** Real dedup ledger: `accountId|chatGuid|messageId` → notified timestamp. */
        val NOTIFIED_MESSAGES = stringPreferencesKey("notified_messages")
    }

    /**
     * The real notification dedup ledger: one entry per message already
     * announced, keyed by `accountId|chatGuid|messageId` so the same message
     * can never produce two notifications across syncs, worker re-runs,
     * reconnects or an app restart. Stored as newline-separated
     * `key=epochMillis` lines, capped to the newest [MAX_NOTIFIED] entries.
     */
    private suspend fun readNotified(): LinkedHashMap<String, Long> {
        val raw = context.prefs.data.first()[Keys.NOTIFIED_MESSAGES] ?: ""
        val out = LinkedHashMap<String, Long>()
        for (line in raw.split('\n')) {
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val ts = line.substring(eq + 1).toLongOrNull() ?: continue
            out[line.substring(0, eq)] = ts
        }
        return out
    }

    /** True exactly once per `account|chat|message` key; records it as notified. */
    suspend fun claimNotification(accountId: String, chatGuid: String, messageId: String): Boolean {
        if (messageId.isBlank()) return false
        val key = keyOf(accountId, chatGuid, messageId)
        val ledger = readNotified()
        if (ledger.containsKey(key)) return false
        ledger[key] = System.currentTimeMillis()
        // Keep the ledger bounded so DataStore never grows without limit.
        while (ledger.size > MAX_NOTIFIED) {
            ledger.remove(ledger.keys.first())
        }
        val encoded = ledger.entries.joinToString("\n") { "${it.key}=${it.value}" }
        runCatching { context.prefs.edit { it[Keys.NOTIFIED_MESSAGES] = encoded } }
        return true
    }

    /** Forgets the dedup ledger (e.g. after the user clears all notifications). */
    suspend fun clearNotified() {
        runCatching { context.prefs.edit { it[Keys.NOTIFIED_MESSAGES] = "" } }
    }

    private fun keyOf(accountId: String, chatGuid: String, messageId: String): String =
        "$accountId|$chatGuid|$messageId"

    companion object {
        /** Hard cap of remembered notified messages. */
        const val MAX_NOTIFIED = 400
    }

    private fun accountNotificationKey(accountId: String) =
        booleanPreferencesKey("notif_account_$accountId")

    private val customThemeFile: File
        get() = File(context.filesDir, "custom_theme.attheme")

    /**
     * Stored theme name as a plain string. v1.10 stored the Compose-side
     * AppTheme enum name here; the Telegram X UI reads its own theme
     * (ThemeController) and this value is only a persisted preference.
     */
    val theme: Flow<String> = context.prefs.data.map { it[Keys.THEME] ?: "TELEGRAM_DARK" }

    /** Display mode: SYSTEM (follow OS), LIGHT or DARK. Default SYSTEM. */
    val themeMode: Flow<String> = context.prefs.data.map { it[Keys.THEME_MODE] ?: "SYSTEM" }
    val language: Flow<String> = context.prefs.data.map { it[Keys.LANGUAGE] ?: "fa" }
    val notifications: Flow<Boolean> = context.prefs.data.map { it[Keys.NOTIFICATIONS] ?: true }
    val notificationPreview: Flow<Boolean> = context.prefs.data.map { it[Keys.NOTIFICATION_PREVIEW] ?: true }
    val notificationVibration: Flow<Boolean> = context.prefs.data.map { it[Keys.NOTIFICATION_VIBRATION] ?: true }
    val notificationSound: Flow<Boolean> = context.prefs.data.map { it[Keys.NOTIFICATION_SOUND] ?: true }
    fun notificationsForAccount(accountId: String): Flow<Boolean> =
        context.prefs.data.map { it[accountNotificationKey(accountId)] ?: true }
    val customThemeName: Flow<String?> = context.prefs.data.map { it[Keys.CUSTOM_THEME_NAME] }
    val customThemeVersion: Flow<Long> =
        context.prefs.data.map { it[Keys.CUSTOM_THEME_VERSION] ?: 0L }
    /**
     * Real source used to expand `{phone}` in quick messages:
     * CONTACT (default) = selected / contact number; ACCOUNT = sending account's number.
     * Never fabricates a value when the chosen source has none.
     */
    val phoneSource: Flow<String> = context.prefs.data.map { it[Keys.PHONE_SOURCE] ?: "CONTACT" }

    suspend fun setPhoneSource(source: String) {
        context.prefs.edit { it[Keys.PHONE_SOURCE] = source }
    }

    suspend fun setTheme(theme: String) {
        context.prefs.edit { it[Keys.THEME] = theme }
    }

    suspend fun setThemeMode(mode: String) {
        context.prefs.edit { it[Keys.THEME_MODE] = mode }
    }

    suspend fun setLanguage(lang: String) {
        context.prefs.edit { it[Keys.LANGUAGE] = lang }
    }

    suspend fun setNotifications(on: Boolean) {
        context.prefs.edit { it[Keys.NOTIFICATIONS] = on }
    }

    suspend fun setNotificationPreview(on: Boolean) {
        context.prefs.edit { it[Keys.NOTIFICATION_PREVIEW] = on }
    }

    suspend fun setNotificationVibration(on: Boolean) {
        context.prefs.edit { it[Keys.NOTIFICATION_VIBRATION] = on }
    }

    suspend fun setNotificationSound(on: Boolean) {
        context.prefs.edit { it[Keys.NOTIFICATION_SOUND] = on }
    }

    suspend fun setNotificationsForAccount(accountId: String, on: Boolean) {
        context.prefs.edit { it[accountNotificationKey(accountId)] = on }
    }

    /**
     * Stores an imported Telegram theme file (raw bytes) in internal storage
     * and bumps [customThemeVersion] so collectors re-parse and apply it.
     * Call [setTheme] with [AppTheme.CUSTOM] afterwards to activate it.
     */
    suspend fun importCustomTheme(bytes: ByteArray, displayName: String) {
        withContext(Dispatchers.IO) {
            customThemeFile.writeBytes(bytes)
        }
        context.prefs.edit { p ->
            p[Keys.CUSTOM_THEME_NAME] = displayName
            p[Keys.CUSTOM_THEME_VERSION] = (p[Keys.CUSTOM_THEME_VERSION] ?: 0L) + 1
        }
    }

    suspend fun loadCustomThemeBytes(): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val f = customThemeFile
            if (f.exists() && f.length() > 0) f.readBytes() else null
        }.getOrNull()
    }

    /** Removes the imported theme; if it was active, falls back to Telegram Dark. */
    suspend fun clearCustomTheme() {
        withContext(Dispatchers.IO) {
            runCatching { customThemeFile.delete() }
        }
        context.prefs.edit { p ->
            p.remove(Keys.CUSTOM_THEME_NAME)
            p[Keys.CUSTOM_THEME_VERSION] = (p[Keys.CUSTOM_THEME_VERSION] ?: 0L) + 1
            if (p[Keys.THEME] == "CUSTOM") {
                p[Keys.THEME] = "TELEGRAM_DARK"
            }
        }
    }

    suspend fun hasCustomTheme(): Boolean =
        context.prefs.data.first()[Keys.CUSTOM_THEME_NAME] != null
}
