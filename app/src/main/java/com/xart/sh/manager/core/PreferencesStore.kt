package com.xart.sh.manager.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.xart.sh.manager.ui.theme.AppTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.prefs: DataStore<Preferences> by preferencesDataStore(name = "xart-prefs")

/** App-level preferences: theme, language, notification toggles. */
class PreferencesStore(private val context: Context) {

    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val LANGUAGE = stringPreferencesKey("language")
        val NOTIFICATIONS = booleanPreferencesKey("notifications")
        val NOTIFICATION_PREVIEW = booleanPreferencesKey("notification_preview")
    }

    val theme: Flow<AppTheme> = context.prefs.data.map { AppTheme.fromName(it[Keys.THEME]) }
    val language: Flow<String> = context.prefs.data.map { it[Keys.LANGUAGE] ?: "fa" }
    val notifications: Flow<Boolean> = context.prefs.data.map { it[Keys.NOTIFICATIONS] ?: true }
    val notificationPreview: Flow<Boolean> = context.prefs.data.map { it[Keys.NOTIFICATION_PREVIEW] ?: true }

    suspend fun setTheme(theme: AppTheme) {
        context.prefs.edit { it[Keys.THEME] = theme.name }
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
}
