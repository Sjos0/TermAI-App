package com.example.data

import java.io.Closeable
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject

/** Outbound WebSocket client for the encrypted TermAI relay v1 protocol. */
class RelayTransport(
    invite: RelayInvite,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
        .build(),
    private val onInviteUpdated: (RelayInvite) -> Unit = {},
) : Closeable {
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var currentInvite = invite
    private var socket: WebSocket? = null
    private var protocol: RelayProtocolClient? = null
    private var handshakeComplete = false
    private var connected = false
    private var ready = CompletableDeferred<Unit>()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private val streams = ConcurrentHashMap<String, (TermaiApi.StreamEvent) -> Unit>()
    @Volatile private var closed = false

    val updatedInvite: RelayInvite get() = synchronized(lock) { currentInvite }

    suspend fun connect() {
        val signal = synchronized(lock) {
            check(!closed) { "relay_transport_closed" }
            if (connected && socket != null) return
            if (socket == null || socket?.let { false } == true) {
                ready = CompletableDeferred()
                val request = Request.Builder().url(currentInvite.connectUrl()).build()
                socket = client.newWebSocket(request, listener)
            }
            ready
        }
        withTimeout(20_000) { signal.await() }
    }

    suspend fun pair(code: String): JSONObject {
        require(code.matches(Regex("[0-9]{6}"))) { "invalid_pairing_code" }
        return sendRequest(JSONObject().put("type", "pair").put("code", code))
    }

    suspend fun request(method: String, path: String, body: JSONObject = JSONObject(), token: String = ""): JSONObject {
        require(method.uppercase() in setOf("GET", "POST")) { "relay_method_rejected" }
        require(path.startsWith("/") && !path.startsWith("//")) { "relay_path_rejected" }
        val message = JSONObject()
            .put("type", "http")
            .put("method", method.uppercase())
            .put("path", path)
            .put("body", body)
            .put("token", token)
        return sendRequest(message)
    }

    fun streamMessage(
        sessionId: String,
        content: String,
        token: String,
        onEvent: (TermaiApi.StreamEvent) -> Unit,
    ): RelayStreamHandle {
        val id = UUID.randomUUID().toString()
        val job = scope.launch {
            try {
                connect()
                streams[id] = onEvent
                val message = JSONObject()
                    .put("type", "stream")
                    .put("id", id)
                    .put("method", "POST")
                    .put("path", "/api/v1/sessions/$sessionId/messages")
                    .put("body", JSONObject().put("content", content))
                    .put("token", token)
                if (!sendEncrypted(message)) throw IOException("relay_send_failed")
            } catch (error: Exception) {
                streams.remove(id)
                onEvent(TermaiApi.StreamEvent.Error(error.message ?: "relay_connection_failed"))
            }
        }
        return RelayStreamHandle {
            streams.remove(id)
            job.cancel()
            scope.launch { runCatching { connect(); sendEncrypted(JSONObject().put("type", "cancel").put("id", id)) } }
        }
    }

    private suspend fun sendRequest(message: JSONObject): JSONObject {
        connect()
        val id = UUID.randomUUID().toString()
        message.put("id", id)
        val result = CompletableDeferred<JSONObject>()
        pending[id] = result
        if (!sendEncrypted(message)) {
            pending.remove(id)
            throw IOException("relay_send_failed")
        }
        return try {
            withTimeout(35_000) { result.await() }
        } finally {
            pending.remove(id)
        }
    }

    private fun sendEncrypted(message: JSONObject): Boolean = synchronized(lock) {
        val activeSocket = socket ?: return false
        val activeProtocol = protocol ?: return false
        if (!connected) return false
        activeSocket.send(ByteString.of(*activeProtocol.encryptJson(message)))
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            val grant = synchronized(lock) { currentInvite.grant }
            val auth = JSONObject().put("type", "client.auth").put("grant", grant)
            if (!webSocket.send(auth.toString())) fail(IOException("relay_auth_send_failed"))
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val message = runCatching { JSONObject(text) }.getOrNull()
            if (message?.optString("type") == "client.ready") {
                try {
                    val next = synchronized(lock) {
                        RelayProtocolClient(currentInvite.gatewayId, currentInvite.gatewayPublicKey).also {
                            protocol = it
                            handshakeComplete = false
                        }
                    }
                    if (!webSocket.send(ByteString.of(*next.clientHelloFrame()))) fail(IOException("relay_handshake_send_failed"))
                } catch (error: Exception) {
                    fail(error)
                }
            } else if (message?.optString("type") == "client.error") {
                fail(IOException(message.optString("error", "relay_auth_failed")))
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            try {
                val payload = synchronized(lock) {
                    val activeProtocol = protocol ?: throw IOException("relay_handshake_missing")
                    if (!handshakeComplete) {
                        activeProtocol.completeServerHandshake(bytes.toByteArray())
                        handshakeComplete = true
                        connected = true
                        ready.complete(Unit)
                        null
                    } else {
                        activeProtocol.decryptJson(bytes.toByteArray())
                    }
                } ?: return
                handlePayload(payload)
            } catch (error: Exception) {
                fail(error)
                webSocket.close(1008, "invalid_encrypted_frame")
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
            fail(IOException("relay_closed"))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            fail(IOException("relay_connection_failed", t))
        }
    }

    private fun handlePayload(payload: JSONObject) {
        when (payload.optString("type")) {
            "relay.grant" -> {
                val grant = payload.optString("grant")
                val expiresAt = payload.optLong("expiresAt")
                if (grant.length in 40..128 && expiresAt > System.currentTimeMillis()) {
                    val updated = synchronized(lock) { currentInvite.withGrant(grant, expiresAt).also { currentInvite = it } }
                    onInviteUpdated(updated)
                }
            }
            "pair.result", "http.response" -> {
                val id = payload.optString("id")
                val deferred = pending.remove(id)
                if (payload.optString("type") == "pair.result") {
                    val relayGrant = payload.optJSONObject("relayGrant")
                    if (relayGrant != null) {
                        val grant = relayGrant.optString("grant")
                        val expiresAt = relayGrant.optLong("expiresAt")
                        if (grant.length in 40..128 && expiresAt > System.currentTimeMillis()) {
                            val updated = synchronized(lock) { currentInvite.withGrant(grant, expiresAt).also { currentInvite = it } }
                            onInviteUpdated(updated)
                        }
                    }
                }
                deferred?.complete(payload)
            }
            "stream.event" -> {
                val id = payload.optString("id")
                streams[id]?.invoke(parseStreamEvent(payload.optString("event"), payload.optString("data")))
            }
            "stream.done" -> streams.remove(payload.optString("id"))?.invoke(TermaiApi.StreamEvent.Done)
            "stream.error" -> streams.remove(payload.optString("id"))?.invoke(
                TermaiApi.StreamEvent.Error(payload.optString("error", "relay_stream_failed")),
            )
        }
    }

    private fun parseStreamEvent(type: String, data: String): TermaiApi.StreamEvent {
        val json = runCatching { JSONObject(data) }.getOrNull()
        return when (type.lowercase()) {
            "token" -> TermaiApi.StreamEvent.Token(json?.optString("text")?.ifBlank { json.optString("token") } ?: data)
            "tool" -> TermaiApi.StreamEvent.Tool(json?.optString("name")?.ifBlank { json.optString("tool") } ?: data, json?.optString("detail") ?: "")
            "approval_request" -> TermaiApi.StreamEvent.Approval(
                json?.optString("id")?.ifBlank { "appr_${System.currentTimeMillis()}" } ?: "appr_${System.currentTimeMillis()}",
                json?.optString("description")?.ifBlank { json.optString("message") } ?: data,
                json?.optString("command")?.ifBlank { json.optString("action") } ?: data,
            )
            "error" -> TermaiApi.StreamEvent.Error(json?.optString("message")?.ifBlank { json.optString("error") } ?: data)
            "done" -> TermaiApi.StreamEvent.Done
            else -> if (data == "[DONE]") TermaiApi.StreamEvent.Done else TermaiApi.StreamEvent.Token(data)
        }
    }

    private fun fail(error: Throwable) {
        synchronized(lock) {
            connected = false
            handshakeComplete = false
            protocol = null
            socket = null
            if (!ready.isCompleted) ready.completeExceptionally(error)
        }
        pending.values.forEach { it.completeExceptionally(error) }
        pending.clear()
        streams.values.forEach { it(TermaiApi.StreamEvent.Error(error.message ?: "relay_connection_failed")) }
        streams.clear()
    }

    override fun close() {
        closed = true
        synchronized(lock) { socket?.close(1000, "client_closed"); socket = null; connected = false; protocol = null }
        fail(IOException("relay_transport_closed"))
        scope.cancel()
    }
}

class RelayStreamHandle(private val cancelAction: () -> Unit) {
    fun cancel() = cancelAction()
}
