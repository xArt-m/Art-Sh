package com.xart.sh.manager.shad

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * HTTP transport for the Shad (IranLMS) API.
 *
 * Discovery: plain (unencrypted) getDCs call returns the live API URL pool
 * and storage hosts; hardcoded fallbacks from the same live response are
 * used until discovery succeeds. Envelope calls fail over across the pool.
 * Download/upload chunk calls go to per-DC storage hosts.
 */
class ShadTransport(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build(),
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
) {
    @Volatile var apiUrls: List<String> = DEFAULT_API_URLS
    @Volatile private var storageUrls: Map<String, String> = emptyMap()
    /** Socket hosts as returned by the server (`default_sockets`); empty until discovery. */
    @Volatile var socketUrls: List<String> = emptyList()
        private set
    private val index = AtomicInteger(0)

    fun urlsInOrder(): List<String> {
        val urls = apiUrls.ifEmpty { DEFAULT_API_URLS }
        val start = Math.floorMod(index.get(), urls.size)
        return (0 until urls.size).map { urls[(start + it) % urls.size] }.take(4)
    }

    fun rotate() { index.incrementAndGet() }

    /** Remember the endpoint that just answered so later calls start there. */
    fun markGood(url: String) {
        var i = apiUrls.indexOf(url)
        if (i < 0) i = apiUrls.indexOf(url.trimEnd('/'))
        if (i >= 0) index.set(i)
    }

    fun storages(): Map<String, String> {
        if (storageUrls.isEmpty()) discoverDataCenters()
        return storageUrls
    }

    /** GET a URL with the web-client headers; throws on failure. */
    fun getTo(url: String): String {
        val req = Request.Builder()
            .url(url)
            .get()
            .header("Origin", ORIGIN)
            .header("Referer", ORIGIN + "/")
            .header("User-Agent", USER_AGENT)
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw ShadException.Server("HTTP ${resp.code}", "HTTP_${resp.code}")
                text
            }
        } catch (e: ShadException) {
            throw e
        } catch (e: Exception) {
            throw ShadException.Network("Cannot reach Shad DC server: ${e.message}")
        }
    }

    /**
     * GET a URL and return the raw response bytes (GET semantics: works for
     * static assets such as `avatarUrl`). Same headers/timeouts as [getTo];
     * throws [ShadException.Server] for a non-2xx response and
     * [ShadException.Network] when the host is unreachable. No fallback data.
     */
    fun fetchBytes(url: String): ByteArray {
        val req = Request.Builder()
            .url(url)
            .get()
            .header("Origin", ORIGIN)
            .header("Referer", ORIGIN + "/")
            .header("User-Agent", USER_AGENT)
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw ShadException.Server("HTTP ${resp.code}", "HTTP_${resp.code}")
                resp.body?.bytes() ?: ByteArray(0)
            }
        } catch (e: ShadException) {
            throw e
        } catch (e: Exception) {
            throw ShadException.Network("Cannot fetch $url: ${e.message}")
        }
    }

    private fun parseSockets(data: JsonObject) {
        val urls = socketUrlsFrom(data)
        if (urls.isNotEmpty()) socketUrls = urls
    }

    private fun parseStorages(data: JsonObject) {
        val stor = (data["storages"] ?: data["storage"])?.let {
            runCatching { it.jsonObject }.getOrNull()
        } ?: return
        val m = stor.entries.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.content?.let { k to it }
        }.toMap()
        if (m.isNotEmpty()) storageUrls = m
    }

    /**
     * DC discovery. Primary path mirrors darkob: a plain GET on the DC
     * service returns {data:{API:{code:endpoint}, default_api, default_apis}}.
     * Falls back to the Esi098-style POST getDCs (default_api_urls).
     */
    fun discoverDataCenters(): List<String> {
        // 1) GET discovery (darkob parity)
        try {
            val raw = getTo(DC_URL)
            val root = json.parseToJsonElement(raw).jsonObject
            val data = root["data"]?.jsonObject ?: root
            parseStorages(data)
            parseSockets(data)
            val apiMap = data["API"]?.let { runCatching { it.jsonObject }.getOrNull() }
            if (apiMap != null && apiMap.isNotEmpty()) {
                val ordered = LinkedHashSet<String>()
                fun addCode(code: String?) {
                    val ep = code?.let { (apiMap[it] as? JsonPrimitive)?.content }
                    if (!ep.isNullOrBlank()) ordered += ep.trimEnd('/')
                }
                addCode((data["default_api"] as? JsonPrimitive)?.content)
                (data["default_apis"] as? kotlinx.serialization.json.JsonArray)?.forEach { el ->
                    addCode((el as? JsonPrimitive)?.content)
                }
                apiMap.values.forEach { el ->
                    (el as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }?.let { ordered += it.trimEnd('/') }
                }
                val urls = ordered.toList()
                if (urls.isNotEmpty()) {
                    apiUrls = urls
                    return urls
                }
            }
        } catch (_: Exception) {
            // fall through to POST discovery
        }
        // 2) POST getDCs (api_version 4, no encryption)
        return try {
            val payload = buildJsonObject {
                put("api_version", JsonPrimitive("4"))
                put("method", JsonPrimitive("getDCs"))
                put("data", JsonObject(emptyMap()))
                put("client", ShadClientInfo)
            }
            val raw = postTo(DC_URL, json.encodeToString(JsonObject.serializer(), payload), "application/json")
            val root = json.parseToJsonElement(raw).jsonObject
            val data = root["data"]?.jsonObject ?: root
            parseStorages(data)
            parseSockets(data)
            val urls = data["default_api_urls"]?.let { el ->
                runCatching { el.jsonArray.mapNotNull { it.jsonPrimitive.content } }.getOrNull()
            } ?: emptyList()
            if (urls.isNotEmpty()) apiUrls = urls
            urls
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** POST a JSON body; throws [ShadException.Network]/[ShadException.Server]. */
    fun postTo(url: String, bodyJson: String, contentType: String): String {
        val req = Request.Builder()
            .url(url)
            .post(bodyJson.toRequestBody(contentType.toMediaType()))
            .header("Origin", ORIGIN)
            .header("Referer", ORIGIN + "/")
            .header("User-Agent", USER_AGENT)
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (resp.code >= 500) throw ShadException.Server("HTTP ${resp.code}", "HTTP_5XX")
                if (!resp.isSuccessful) throw ShadException.Server("HTTP ${resp.code}: ${text.take(160)}", "HTTP_${resp.code}")
                text
            }
        } catch (e: ShadException) {
            throw e
        } catch (e: Exception) {
            throw ShadException.Network("Cannot reach Shad server: ${e.message}")
        }
    }

    /** POST raw bytes (file chunks); returns body bytes + response headers. */
    fun postBytes(url: String, body: ByteArray, headers: Map<String, String>): Pair<ByteArray, Map<String, String>> {
        val contentType = headers["Content-Type"] ?: "application/octet-stream"
        val reqBuilder = Request.Builder()
            .url(url)
            .post(body.toRequestBody(contentType.toMediaType()))
            .header("User-Agent", USER_AGENT)
        headers.forEach { (k, v) -> if (!k.equals("Content-Type", true)) reqBuilder.header(k, v) }
        val req = reqBuilder.build()
        return try {
            client.newCall(req).execute().use { resp ->
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                val hdrs = resp.headers.toMap().mapKeys { it.key.lowercase() }
                if (resp.code >= 500) throw ShadException.Server("HTTP ${resp.code}", "HTTP_5XX")
                if (!resp.isSuccessful) throw ShadException.Server("HTTP ${resp.code}", "HTTP_${resp.code}")
                bytes to hdrs
            }
        } catch (e: ShadException) {
            throw e
        } catch (e: Exception) {
            throw ShadException.Network("File transfer failed: ${e.message}")
        }
    }

    companion object {
        const val DC_URL = "https://shgetdcmess.iranlms.ir"
        const val ORIGIN = "https://web.shad.ir"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        /** Fallbacks from a live getDCs response; refreshed on discovery. */
        val DEFAULT_API_URLS = listOf(
            "https://shadmessenger125.iranlms.ir",
            "https://shadmessenger180.iranlms.ir",
            "https://shadmessenger152.iranlms.ir"
        )

        /**
         * Extracts the REAL socket hosts from a getDCs/getDC response body
         * (`data.default_sockets`). Pure so it can be unit-tested; returns an
         * empty list when the server does not send usable ws:// / wss:// URLs.
         */
        fun socketUrlsFrom(data: JsonObject): List<String> {
            val arr = data["default_sockets"]?.let { runCatching { it.jsonArray }.getOrNull() }
                ?: return emptyList()
            return arr.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }
                .filter { it.startsWith("wss://") || it.startsWith("ws://") }
        }

        /** Same, from a full response envelope (`{data:{...}}` or bare data). */
        fun socketUrlsFromEnvelope(body: String): List<String> = runCatching {
            val json = Json { ignoreUnknownKeys = true; isLenient = true }
            val root = json.parseToJsonElement(body).jsonObject
            val data = root["data"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: root
            socketUrlsFrom(data)
        }.getOrDefault(emptyList())
    }
}
