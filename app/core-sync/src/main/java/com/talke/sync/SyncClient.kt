package com.talke.sync

import android.os.Build
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit

/**
 * the websocket client half of the phone link.
 *
 * the handshake is plaintext (a hello with our public key, a welcome with
 * theirs), and every frame after it is sealed with the shared key. ws:// is fine
 * on a home network because the payloads are already encrypted above it.
 */
class SyncClient(
    private val store: SyncStore,
    private val onEvent: (SyncEvent) -> Unit,
) {

    private val http = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private var socket: WebSocket? = null
    private var sessionKey: ByteArray? = null

    val isConnected: Boolean get() = socket != null && sessionKey != null

    fun connect(address: String, port: Int) {
        close()
        val request = Request.Builder().url("ws://$address:$port/").build()
        socket = http.newWebSocket(request, listener)
    }

    fun send(envelope: Envelope): Boolean {
        val open = socket ?: return false
        val key = sessionKey ?: return false
        val frame = runCatching { Pairing.seal(key, SyncProtocol.encode(envelope).toByteArray()) }.getOrNull()
            ?: return false
        return open.send(frame.toByteString())
    }

    fun close() {
        runCatching { socket?.close(1000, "bye") }
        socket = null
        sessionKey = null
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            val identity = store.identity()
            val hello = Hello(
                deviceId = store.deviceId,
                deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                publicKey = Pairing.b64(identity.publicKey),
                fingerprint = Pairing.fingerprint(identity.publicKey),
            )
            webSocket.send(SyncProtocol.json.encodeToString(Hello.serializer(), hello))
            onEvent(SyncEvent.Opening)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val welcome = runCatching {
                SyncProtocol.json.decodeFromString(Welcome.serializer(), text)
            }.getOrNull()

            if (welcome == null) {
                // a plaintext envelope is only accepted before pairing, as a nudge
                runCatching { SyncProtocol.decode(text) }.getOrNull()?.let { onEvent(SyncEvent.Received(it)) }
                return
            }

            val peerKey = Pairing.unb64(welcome.publicKey)
            if (peerKey == null) {
                onEvent(SyncEvent.Failed("the desktop sent a welcome without a usable key"))
                return
            }
            sessionKey = store.identity().session(peerKey, store.deviceId, welcome.deviceId)
            onEvent(SyncEvent.Paired(welcome.deviceName, welcome.deviceId))
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val key = sessionKey ?: return
            val plain = runCatching { Pairing.open(key, bytes.toByteArray()) }.getOrNull() ?: return
            val envelope = runCatching { SyncProtocol.decode(String(plain)) }.getOrNull() ?: return
            onEvent(SyncEvent.Received(envelope))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            sessionKey = null
            onEvent(SyncEvent.Failed(t.message ?: "the link dropped"))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            sessionKey = null
            onEvent(SyncEvent.Closed)
        }
    }
}

sealed interface SyncEvent {
    /** the socket opened, waiting for the desktop's welcome */
    data object Opening : SyncEvent

    /** keys exchanged, frames are now encrypted */
    data class Paired(val deviceName: String, val deviceId: String) : SyncEvent

    data class Received(val envelope: Envelope) : SyncEvent

    data class Failed(val message: String) : SyncEvent

    data object Closed : SyncEvent
}

/** pull a typed payload out of an envelope without a full serializer per type. */
fun Envelope.payloadObject(): JsonObject? = payload
