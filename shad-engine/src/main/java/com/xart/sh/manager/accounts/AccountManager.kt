package com.xart.sh.manager.accounts

import com.xart.sh.manager.core.AppResult
import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.data.AccountStatus
import com.xart.sh.manager.data.AppDatabase
import com.xart.sh.manager.data.ShadAccount
import com.xart.sh.manager.security.SecureStore
import com.xart.sh.manager.security.TwoStepVault
import com.xart.sh.manager.shad.IranLmsShadClient
import com.xart.sh.manager.shad.ShadCrypto
import com.xart.sh.manager.shad.ShadException
import com.xart.sh.manager.shad.ShadService
import kotlinx.coroutines.flow.Flow
import java.util.UUID

/**
 * Unlimited multi-account manager.
 *
 * There is intentionally NO account cap: accounts are bounded only by
 * device resources and Shad's own limits. Each account owns an
 * independent [ShadService] session, independent encrypted credentials
 * and independent sync state. One account failing never disconnects
 * the others.
 */
class AccountManager(
    private val db: AppDatabase,
    private val secureStore: SecureStore,
    private val vault: TwoStepVault
) {
    fun observeAccounts(): Flow<List<ShadAccount>> = db.accountDao().observeAll()

    suspend fun accounts(): List<ShadAccount> = db.accountDao().all()

    suspend fun activeAccount(): ShadAccount? = db.accountDao().active()

    suspend fun setActive(id: String) {
        db.accountDao().clearActive()
        val acc = db.accountDao().byId(id) ?: return
        db.accountDao().upsert(acc.copy(isActive = true))
    }

    suspend fun setStatus(id: String, status: AccountStatus) {
        val acc = db.accountDao().byId(id) ?: return
        db.accountDao().upsert(acc.copy(status = status))
    }

    /** Build the live client for a stored account (restores its session). */
    // One live client per account: reuses the connection pool and the
    // sticky (last-good) data-center endpoint instead of re-discovering
    // DCs on every single operation. Evicted on logout/re-login.
    private val clients = java.util.concurrent.ConcurrentHashMap<String, ShadService>()

    /**
     * The account's REAL Shad auth token (from the encrypted SecureStore), used
     * by the WebSocket wake-up channel. Empty when the account has no session.
     * Never logged.
     */
    fun authFor(account: ShadAccount): String = secureStore.get(account.authRef).orEmpty()

    fun clientFor(account: ShadAccount): ShadService {
        val client = clients.getOrPut(account.id) {
            val auth = secureStore.get(account.authRef).orEmpty()
            val priv = secureStore.get(account.privateKeyRef).orEmpty()
            IranLmsShadClient(auth = auth, privateKeyB64 = priv)
        }
        if (account.userGuid.isNotBlank()) (client as? IranLmsShadClient)?.setMeGuid(account.userGuid)
        return client
    }

    // ---------- login flow ----------

    data class PendingLogin(
        val phone: String,
        val phoneCodeHash: String,
        val publicKeyB64: String,
        val privateKeyB64: String,
        val tmpSession: String
    )

    /** Step 1: request SMS code. Returns a pending login to complete later. */
    suspend fun requestCode(rawPhone: String, passKey: String? = null): AppResult<PendingLogin> {
        val phone = DigitNormalizer.normalizePhone(rawPhone)
        if (phone.filter { it.isDigit() }.length < 10) return AppResult.Err("شماره تلفن معتبر نیست.")
        return try {
            val (pub, priv) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                ShadCrypto.generateKeyPair()
            }
            val tmp = ShadCrypto.newTmpSession()
            val client = IranLmsShadClient()
            val hash = client.sendCode(phone, pub, tmp, passKey)
            AppResult.Ok(PendingLogin(phone, hash, pub, priv, tmp))
        } catch (e: ShadException.TwoStepRequired) {
            AppResult.Err("TWO_STEP_REQUIRED|" + e.hint)
        } catch (e: ShadException) {
            AppResult.Err(e.message ?: "خطا در ارسال کد")
        }
    }

    /**
     * Step 2: verify code (+ optional two-step password). On success the
     * session is stored encrypted and the account joins the unified inbox.
     * 2FA (passkey) is handled at the sendCode step — see requestCode.
     */
    suspend fun verifyCode(
        pending: PendingLogin,
        rawCode: String
    ): AppResult<ShadAccount> {
        val code = DigitNormalizer.normalize(rawCode).filter { it.isDigit() }
        return try {
            val client = IranLmsShadClient()
            val result = client.signIn(
                phone = pending.phone,
                code = code,
                phoneCodeHash = pending.phoneCodeHash,
                publicKeyB64 = pending.publicKeyB64,
                privateKeyB64 = pending.privateKeyB64,
                tmpSession = pending.tmpSession
            )
            runCatching { client.registerDevice() }
            // Now registered: fetch the real profile for display (best-effort).
            val profiledUser = runCatching { client.getUserInfo() }.getOrNull()
            val effectiveUser = if (profiledUser != null && profiledUser.userGuid.isNotBlank()) profiledUser else result.user

            val id = UUID.randomUUID().toString()
            val authRef = "auth:$id"
            val privRef = "priv:$id"
            secureStore.put(authRef, result.auth)
            secureStore.put(privRef, pending.privateKeyB64)

            val existing = db.accountDao().byPhone(pending.phone)
            val account = (existing ?: ShadAccount(id = id, phone = pending.phone)).copy(
                displayName = effectiveUser.displayName,
                username = effectiveUser.username,
                userGuid = effectiveUser.userGuid,
                avatarUrl = effectiveUser.avatarUrl,
                status = AccountStatus.CONNECTED,
                authRef = authRef,
                privateKeyRef = privRef,
                isActive = existing?.isActive ?: (db.accountDao().active() == null)
            )
            // Re-login of a known phone: drop the cached client + old keys
            // so no stale session can ever be used for this account again.
            existing?.let {
                clients.remove(it.id)
                if (it.authRef != authRef) secureStore.remove(it.authRef)
                if (it.privateKeyRef != privRef) secureStore.remove(it.privateKeyRef)
            }
            db.accountDao().upsert(account)
            AppResult.Ok(account)
        } catch (e: ShadException.TwoStepRequired) {
            AppResult.Err("TWO_STEP_REQUIRED|" + e.hint)
        } catch (e: ShadException) {
            AppResult.Err(e.message ?: "خطا در ورود")
        }
    }

    /** Saved 2FA credential matching this phone (for explicit autofill offer). */
    suspend fun savedTwoStepFor(phone: String) = vault.matchFor(phone)

    fun readTwoStep(cred: com.xart.sh.manager.data.TwoStepCredential): String? = vault.read(cred)

    // ---------- lifecycle ----------

    suspend fun removeAccount(id: String) {
        val acc = db.accountDao().byId(id) ?: return
        runCatching { clientFor(acc).logout() }
        clients.remove(id)
        secureStore.remove(acc.authRef)
        secureStore.remove(acc.privateKeyRef)
        db.messageDao().deleteByAccount(id)
        db.chatDao().deleteByAccount(id)
        db.accountDao().deleteById(id)
    }

    suspend fun reconnect(id: String): AppResult<Unit> {
        val acc = db.accountDao().byId(id) ?: return AppResult.Err("حساب یافت نشد.")
        return try {
            setStatus(id, AccountStatus.CONNECTING)
            val client = clientFor(acc)
            val me = client.getUserInfo()
            db.accountDao().upsert(
                acc.copy(
                    displayName = me.displayName.ifBlank { acc.displayName },
                    username = me.username.ifBlank { acc.username },
                    userGuid = me.userGuid.ifBlank { acc.userGuid },
                    status = AccountStatus.CONNECTED
                )
            )
            AppResult.Ok(Unit)
        } catch (e: ShadException) {
            setStatus(id, AccountStatus.ERROR)
            AppResult.Err(e.message ?: "اتصال ناموفق بود.")
        }
    }
}
