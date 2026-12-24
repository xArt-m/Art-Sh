package com.xart.sh.manager.shad

import java.security.MessageDigest

/**
 * AES key derivation for the Shad (IranLMS) `data_enc` envelope.
 *
 * Verified against the live service by the public clients (Esi098/Shad-api
 * and aioshad, both extracted from the official web bundle 4.4.26):
 *
 *  - The AES-256 key is NOT a hash of the secret. It is the bundle's
 *    `createSecretPassphrase(secret)` transform applied to the 32-char
 *    secret (tmp session before login, auth token afterwards):
 *      chunks a,b,c,d = s[0:8], s[8:16], s[16:24], s[24:32]; n = c+a+d+b
 *      digits: +5 mod 10;  other chars: ((code-97+9) mod 26) + 97
 *    The 32-char result is used directly as the AES-256 key, IV = zeros.
 *
 * An earlier version of xArt Sh used SHA-256(secret) here, which the server
 * rejects — login could never succeed. This transform is the fix.
 */
object ShadKeyDerivation {

    fun derive(secret: String): ByteArray {
        val pass = passphrase(secret).toByteArray(Charsets.UTF_8)
        // Normally exactly 32 bytes. Fallback keeps AES legal for odd secrets.
        return if (pass.size == 32) pass
        else MessageDigest.getInstance("SHA-256").digest(pass)
    }

    fun passphrase(secret: String): String {
        // darkob (proven against the live service with real accounts) applies
        // the blind Caesar formula to EVERY character of the reordered
        // 32-char secret — including digits. For tmp_session (lowercase
        // letters only) this is identical to the letter-only transform.
        if (secret.length >= 32) {
            val s = secret.substring(0, 32)
            val n = s.substring(16, 24) + s.substring(0, 8) +
                s.substring(24, 32) + s.substring(8, 16)
            return n.map { ch -> (floorMod(ch.code - 97 + 9, 26) + 97).toChar() }
                .joinToString("")
        }
        fun chunk(from: Int, to: Int): String =
            if (secret.length <= from) "" else secret.substring(from, minOf(to, secret.length))
        val a = chunk(0, 8); val b = chunk(8, 16); val c = chunk(16, 24); val d = chunk(24, 32)
        val n = c + a + d + b
        return n.map { ch ->
            if (ch.isDigit()) {
                ('0'.code + (ch.code - '0'.code + 5) % 10).toChar()
            } else {
                (floorMod(ch.code - 97 + 9, 26) + 97).toChar()
            }
        }.joinToString("")
    }

    private fun floorMod(x: Int, m: Int): Int = ((x % m) + m) % m
}
