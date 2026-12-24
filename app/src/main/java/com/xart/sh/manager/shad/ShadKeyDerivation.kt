package com.xart.sh.manager.shad

import java.security.MessageDigest

/**
 * Derives the AES-256 key used for `data_enc` from the session auth token.
 *
 * ⚠️ VERIFICATION REQUIRED — READ BEFORE PRODUCTION USE
 * -----------------------------------------------------
 * Public Shad clients agree on the envelope shape (AES-256-CBC, IV = zeros,
 * RSA-SHA256 signature, RSA-OAEP(SHA-1) auth exchange) but the exact
 * auth-token -> AES-key transform is taken from the official web bundle
 * (web.shad.ir) and is NOT published in any stable specification.
 *
 * This implementation uses SHA-256(auth) as the key schedule. It is
 * isolated in this single file on purpose: before xArt Sh can be claimed
 * to talk to the live Shad service, this function MUST be verified
 * byte-for-byte against the current web bundle and a real account, and
 * the result recorded in API_DOCUMENTATION.md. Until then, the server
 * may reject requests and the app surfaces the real server error —
 * it never fabricates a success.
 */
object ShadKeyDerivation {

    fun derive(auth: String): ByteArray {
        // TODO(verify): confirm against live web.shad.ir bundle + real account.
        return MessageDigest.getInstance("SHA-256").digest(auth.toByteArray(Charsets.UTF_8))
    }
}
