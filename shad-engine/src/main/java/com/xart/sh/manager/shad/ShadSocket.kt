package com.xart.sh.manager.shad

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * xArt Sh 1.11 — real Shad WebSocket update stream.
 *
 * Shad's own web client keeps a WSS connection to `wss://shsocket5.iranlms.ir:80`
 * (alternates 1 and 13) and receives chat updates on it. The handshake is a
 * plain frame:
 *
 *     {"api_version":"5","auth":"<token>","data":"","method":"handShake"}
 *
 * and the server answers `{"status":"OK","status_det":"OK"}`; after that an
 * empty `{}` is sent periodically and the server pushes update frames as JSON.
 *
 * This class wraps that protocol with the reconnect/back-off the app needs.
 * It does NOT invent events: every frame it hands to [onFrame] is a real frame
 * the server sent. The engine uses it only as a WAKE-UP — when a frame says
 * something changed, the repository re-reads the REAL server state (getChats /
 * getMessages), so a socket frame can never create a message or a state that
 * the server did not actually return.
 */
class ShadSocket(
    private val auth: String,
    private val onFrame: (String) -> Unit,
    private val onState: (connected: Boolean) -> Unit = {},
    /** Socket hosts discovered by the server (`default_sockets`); empty -> [SOCKET_URLS]. */
    private val urls: List<String> = emptyList(),
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS) // long-lived socket
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stopped = AtomicBoolean(false)
    private var socket: WebSocket? = null
    private var reconnectJob: Job? = null

    fun start() {
        if (stopped.get()) return
        connect(attempt = 0)
    }

    fun stop() {
        stopped.set(true)
        reconnectJob?.cancel()
        runCatching { socket?.close(1000, "bye") }
        socket = null
        scope.cancel()
    }

    private fun connect(attempt: Int) {
        if (stopped.get()) return
        val pool = urls.ifEmpty { SOCKET_URLS }
        val url = pool[attempt % pool.size]
        val request = Request.Builder()
            .url(url)
            .header("Origin", ShadTransport.ORIGIN)
            .header("User-Agent", ShadTransport.USER_AGENT)
            .build()
        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                super.onOpen(webSocket, response)
                // Real handshake frame (verified live against shsocket5).
                val hello = buildJsonObject {
                    put("api_version", JsonPrimitive("5"))
                    put("auth", JsonPrimitive(auth))
                    put("data", JsonPrimitive(""))
                    put("method", JsonPrimitive("handShake"))
                }
                webSocket.send(json.encodeToString(JsonObject.serializer(), hello))
                onState(true)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                super.onMessage(webSocket, text)
                // Keep-alive ping expected by the server.
                if (text.trim() == "{}" || text.isBlank()) return
                runCatching { onFrame(text) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                super.onClosing(webSocket, code, reason)
                runCatching { webSocket.close(1000, null) }
                onState(false)
                scheduleReconnect(attempt)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                super.onClosed(webSocket, code, reason)
                onState(false)
                scheduleReconnect(attempt)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                super.onFailure(webSocket, t, response)
                onState(false)
                scheduleReconnect(attempt)
            }
        })
        socket = ws
    }

    /**
     * Exponential back-off reconnect, capped at 60s. The socket is only a
     * wake-up channel, so a long outage just means the polling fallback keeps
     * working until the socket is back.
     */
    private fun scheduleReconnect(attempt: Int) {
        if (stopped.get()) return
        reconnectJob?.cancel()
        val delayMs = (1_000L shl attempt.coerceAtMost(6)).coerceAtMost(60_000L)
        reconnectJob = scope.launch {
            delay(delayMs)
            if (isActive && !stopped.get()) {
                connect(attempt + 1)
            }
        }
    }

    companion object {
        /** Fallback socket hosts (from getDCs); rotated on reconnect. The engine
         *  feeds the server-returned `default_sockets` through [urls] when available. */
        val SOCKET_URLS = listOf(
            "wss://shsocket5.iranlms.ir:80",
            "wss://shsocket1.iranlms.ir:80",
            "wss://shsocket13.iranlms.ir:80"
        )
    }
}
