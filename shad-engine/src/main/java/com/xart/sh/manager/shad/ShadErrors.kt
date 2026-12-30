package com.xart.sh.manager.shad

/** Errors surfaced from the Shad (IranLMS) layer. Messages are shown to the
 *  operator verbatim — the app never pretends an operation succeeded. */
sealed class ShadException(message: String, val code: String? = null) : Exception(message) {
    class Network(msg: String) : ShadException(msg, "NETWORK")
    class Auth(msg: String, code: String? = null) : ShadException(msg, code ?: "AUTH")
    class TwoStepRequired(val hint: String = "") : ShadException(
        if (hint.isBlank()) "This account requires two-step verification (passkey)."
        else "This account requires two-step verification. Hint: $hint",
        "TWO_STEP"
    )
    class RateLimited(msg: String) : ShadException(msg, "RATE_LIMIT")
    class Server(msg: String, code: String? = null) : ShadException(msg, code ?: "SERVER")
    class Unsupported(msg: String) : ShadException(msg, "UNSUPPORTED")
    class Crypto(msg: String) : ShadException(msg, "CRYPTO")
}
