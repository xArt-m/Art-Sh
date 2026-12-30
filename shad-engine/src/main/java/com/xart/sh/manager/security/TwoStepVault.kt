package com.xart.sh.manager.security

import com.xart.sh.manager.data.AppDatabase
import com.xart.sh.manager.data.TwoStepCredential
import com.xart.sh.manager.core.DigitNormalizer
import kotlinx.coroutines.flow.Flow
import java.util.UUID

/**
 * Saved two-step verification credentials.
 *
 * Rules enforced here:
 *  - Passwords are stored ONLY in the encrypted SecureStore.
 *  - A credential is offered for autofill ONLY for the account phone it is
 *    associated with. Unassociated credentials require explicit operator
 *    confirmation before use (handled in the login UI).
 *  - Passwords are never logged and never applied silently.
 */
class TwoStepVault(
    private val db: AppDatabase,
    private val secureStore: SecureStore
) {
    fun observe(): Flow<List<TwoStepCredential>> = db.templateDao().observeTwoStep()

    suspend fun add(label: String, accountPhone: String?, password: String) {
        val id = UUID.randomUUID().toString()
        val ref = "2fa:$id"
        secureStore.put(ref, password)
        db.templateDao().upsertTwoStep(
            TwoStepCredential(
                id = id,
                label = label,
                accountPhone = accountPhone?.let { DigitNormalizer.normalizePhone(it) },
                encryptedRef = ref
            )
        )
    }

    suspend fun remove(cred: TwoStepCredential) {
        secureStore.remove(cred.encryptedRef)
        db.templateDao().deleteTwoStep(cred)
    }

    /**
     * Best matching credential for [phone]: exact account association first.
     * Returns the credential row; the caller must still get explicit
     * operator confirmation before reading the secret.
     */
    suspend fun matchFor(phone: String): TwoStepCredential? {
        val normalized = DigitNormalizer.normalizePhone(phone)
        return db.templateDao().twoStepList()
            .firstOrNull { it.accountPhone != null && it.accountPhone == normalized }
    }

    /** Read the secret for a credential the operator has explicitly approved. */
    fun read(cred: TwoStepCredential): String? = secureStore.get(cred.encryptedRef)
}
