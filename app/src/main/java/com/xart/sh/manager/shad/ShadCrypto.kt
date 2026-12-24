package com.xart.sh.manager.shad

import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic primitives for the Shad (IranLMS) protocol.
 *
 *  - data_enc : AES-256-CBC, IV = 16 zero bytes (per public clients)
 *  - sign     : RSA-SHA256 signature over the ciphertext, client private key
 *  - signIn   : server returns the auth token RSA-OAEP(SHA-1)-encrypted
 *               with the client public key; decrypted here with the
 *               client private key.
 */
object ShadCrypto {

    private val ZERO_IV = ByteArray(16)

    fun generateKeyPair(): Pair<String, String> {
        val gen = KeyPairGenerator.getInstance("RSA")
        gen.initialize(2048)
        val kp = gen.generateKeyPair()
        val pub = Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)
        val priv = Base64.encodeToString(kp.private.encoded, Base64.NO_WRAP)
        return pub to priv
    }

    fun publicKeyFromBase64(b64: String): PublicKey =
        KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.decode(b64, Base64.NO_WRAP)))

    fun privateKeyFromBase64(b64: String): PrivateKey =
        KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.decode(b64, Base64.NO_WRAP)))

    fun encryptData(plainJson: String, auth: String): String {
        val key = SecretKeySpec(ShadKeyDerivation.derive(auth), "AES")
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(ZERO_IV))
        val ct = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    fun decryptData(dataEnc: String, auth: String): String {
        val key = SecretKeySpec(ShadKeyDerivation.derive(auth), "AES")
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(ZERO_IV))
        val pt = cipher.doFinal(Base64.decode(dataEnc, Base64.NO_WRAP))
        return String(pt, Charsets.UTF_8)
    }

    fun sign(dataEnc: String, privateKeyB64: String): String {
        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(privateKeyFromBase64(privateKeyB64))
        sig.update(dataEnc.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(sig.sign(), Base64.NO_WRAP)
    }

    /** Decrypt the auth token returned by signIn (RSA-OAEP with SHA-1). */
    fun decryptAuthToken(encryptedB64: String, privateKeyB64: String): String {
        val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            privateKeyFromBase64(privateKeyB64),
            OAEPParameterSpec("SHA-1", "MGF1", java.security.spec.MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)
        )
        val pt = cipher.doFinal(Base64.decode(encryptedB64, Base64.NO_WRAP))
        return String(pt, Charsets.UTF_8)
    }
}
