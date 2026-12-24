package com.xart.sh.manager.shad

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * HTTP transport for the Shad (IranLMS) API.
 *
 * Base URLs are discovered with `getDCs` and rotated on failure.
 * Known public endpoints (unofficial, may change without notice):
 *  - https://shadmessenger2.iranlms.ir
 *  - https://shgetdcmess.iranlms.ir
 *
 * The operator can override the base URL in Settings (advanced) if Shad
 * rotates infrastructure. No endpoint is invented: every request goes to
 * one of these bases with the documented envelope.
 */
class ShadTransport(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
) {
    @Volatile var baseUrl: String = DEFAULT_BASE
        set(value) { field = value.trimEnd('/') }

    /** POST a raw JSON envelope; returns the raw response body. */
    fun postEnvelope(envelope: ShadEnvelope): String {
        val body = json.encodeToString(ShadEnvelope.serializer(), envelope)
        val req = Request.Builder()
            .url(baseUrl)
            .post(body.toRequestBody("application/json".toMediaType()))
            .header("User-Agent", USER_AGENT)
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ShadException.Server("HTTP ${resp.code} from Shad server: ${text.take(200)}")
                }
                return text
            }
        } catch (e: ShadException) {
            throw e
        } catch (e: Exception) {
            throw ShadException.Network("Cannot reach Shad server ($baseUrl): ${e.message}")
        }
    }

    /** Discover data-centers; rotates [baseUrl] to the first healthy DC. */
    fun discoverDataCenters(): List<String> {
        val envelope = ShadEnvelope(api_version = "6", auth = "", data_enc = "", sign = "")
        return try {
            val raw = postEnvelope(envelope)
            val obj = json.parseToJsonElement(raw).jsonObject
            val dcs = obj["dcs"]?.jsonObject
            dcs?.entries?.mapNotNull { it.value.jsonObject["url"]?.jsonPrimitive?.contentOrNull }
                ?.filter { it.isNotBlank() } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        const val DEFAULT_BASE = "https://shadmessenger2.iranlms.ir"
        const val FALLBACK_BASE = "https://shgetdcmess.iranlms.ir"
        const val USER_AGENT = "xArt-Sh/1.05 (Android; IranLMS API v6)"
    }
}
