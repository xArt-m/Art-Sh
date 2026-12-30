package com.xart.sh.manager.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Encrypted storage for secrets: Shad auth tokens, RSA private keys and
 * two-step verification passwords. Backed by Android Keystore via
 * EncryptedSharedPreferences (AES-256-GCM). Nothing secret is ever written
 * to the Room database, logs, or crash reports.
 */
class SecureStore(context: Context) {

    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context.applicationContext,
        "xart-sh-secrets",
        MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun put(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    fun get(key: String): String? = prefs.getString(key, null)

    fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    /** Wipe every secret (used on full logout / data clear). */
    fun clearAll() {
        prefs.edit().clear().apply()
    }
}
