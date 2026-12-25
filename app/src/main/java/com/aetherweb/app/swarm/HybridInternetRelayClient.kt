package com.aetherweb.app.swarm

import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class RelayStatus(
    val relayUrl: String = "",
    val connected: Boolean = false,
    val roomId: String = "global-drop",
    val lastError: String? = null,
    val sentFrames: Int = 0,
    val receivedFrames: Int = 0
)

/**
 * Pure-Kotlin E2EE ciphertext envelope codec for Hybrid Internet Relay / Signaling.
 * The relay server only ever sees `{ room, iv, ct }` — plaintext keys NEVER leave the device.
 */
object HybridRelayCrypto {
    private const val SALT_TAG = "airchat-hybrid-relay-v2"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun deriveRoomKey(roomPassphrase: String, roomId: String = "default"): ByteArray {
        val saltMd = java.security.MessageDigest.getInstance("SHA-256")
        saltMd.update(SALT_TAG.toByteArray(Charsets.UTF_8))
        saltMd.update(':'.code.toByte())
        saltMd.update(roomId.toByteArray(Charsets.UTF_8))
        val perRoomSalt = saltMd.digest()
        val spec = PBEKeySpec(
            roomPassphrase.toCharArray(),
            perRoomSalt,
            12_000,
            256
        )
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    fun sealJsonEnvelope(roomId: String, keyBytes: ByteArray, plaintext: ByteArray): String {
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(roomId.toByteArray(Charsets.UTF_8))
        val ct = cipher.doFinal(plaintext)
        val escRoom = roomId.replace("\\", "\\\\").replace("\"", "\\\"")
        val ivB64 = java.util.Base64.getEncoder().encodeToString(iv)
        val ctB64 = java.util.Base64.getEncoder().encodeToString(ct)
        return "{\"v\":1,\"room\":\"$escRoom\",\"iv\":\"$ivB64\",\"ct\":\"$ctB64\"}"
    }

    private fun extractJsonString(json: String, field: String): String? {
        val regex = Regex("\"$field\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val raw = regex.find(json)?.groupValues?.getOrNull(1) ?: return null
        return raw.replace("\\\"", "\"").replace("\\\\", "\\")
    }

    fun openJsonEnvelope(expectedRoomId: String, keyBytes: ByteArray, envelopeJson: String): ByteArray? {
        return try {
            val vMatch = Regex("\"v\"\\s*:\\s*(\\d+)").find(envelopeJson)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (vMatch != 1) return null
            val room = extractJsonString(envelopeJson, "room") ?: return null
            if (room != expectedRoomId) return null
            val ivStr = extractJsonString(envelopeJson, "iv") ?: return null
            val ctStr = extractJsonString(envelopeJson, "ct") ?: return null
            val iv = java.util.Base64.getDecoder().decode(ivStr)
            val ct = java.util.Base64.getDecoder().decode(ctStr)
            if (iv.size != IV_BYTES || ct.size < 16) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(room.toByteArray(Charsets.UTF_8))
            cipher.doFinal(ct)
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Zero-login Hybrid Internet Signaling & E2EE Relay Client.
 * Enables cross-network chat, link drops, and WebRTC/HTTP handoff across cities
 * whenever Internet is available — without breaking offline-first operation.
 */
class HybridInternetRelayClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private var activeKey: ByteArray? = null
    private var lastConfig: Triple<String, String, String>? = null
    private var reconnectAttempt = 0
    @Volatile private var userDisconnected = false
    private val reconnectExecutor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "AirChatRelayReconnect").apply { isDaemon = true }
    }
    @Volatile private var pendingReconnect: java.util.concurrent.ScheduledFuture<*>? = null
    private val pendingOutbound = java.util.concurrent.ConcurrentLinkedQueue<ByteArray>()

    private val _status = MutableStateFlow(RelayStatus())
    val status: StateFlow<RelayStatus> = _status.asStateFlow()

    var onDecryptedPayload: ((roomId: String, payload: ByteArray) -> Unit)? = null
    var onConnected: (() -> Unit)? = null

    fun connect(rawRelayUrl: String, roomId: String, roomPassphrase: String) {
        userDisconnected = false
        reconnectAttempt = 0
        pendingReconnect?.cancel(false)
        pendingReconnect = null
        lastConfig = Triple(rawRelayUrl, roomId, roomPassphrase)
        openSocket(rawRelayUrl, roomId, roomPassphrase)
    }

    fun triggerReconnectIfConfigured() {
        val cfg = lastConfig ?: return
        if (userDisconnected || _status.value.connected) return
        openSocket(cfg.first, cfg.second, cfg.third)
    }

    private fun scheduleReconnect() {
        val cfg = lastConfig ?: return
        if (userDisconnected) return
        val delayMs = (2_000L shl reconnectAttempt.coerceAtMost(4)).coerceAtMost(30_000L)
        reconnectAttempt++
        pendingReconnect?.cancel(false)
        pendingReconnect = reconnectExecutor.schedule({
            if (!userDisconnected && !_status.value.connected) {
                openSocket(cfg.first, cfg.second, cfg.third)
            }
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun openSocket(rawRelayUrl: String, roomId: String, roomPassphrase: String) {
        try { webSocket?.close(1000, "Reconnect") } catch (_: Exception) {}
        webSocket = null
        val trimmed = rawRelayUrl.trim()
        if (!trimmed.startsWith("ws://") && !trimmed.startsWith("wss://") &&
            !trimmed.startsWith("http://") && !trimmed.startsWith("https://")
        ) {
            _status.value = RelayStatus(relayUrl = trimmed, connected = false, roomId = roomId, lastError = "Enter a valid ws:// or wss:// relay URL")
            com.aetherweb.app.hybrid.NetworkFabricManager.updateRelayStatus(configured = false, connected = false)
            return
        }
        val wsUrl = trimmed
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")
        val key = HybridRelayCrypto.deriveRoomKey(roomPassphrase.ifBlank { roomId }, roomId)
        activeKey = key
        _status.value = RelayStatus(relayUrl = wsUrl, connected = false, roomId = roomId, lastError = null)

        val request = Request.Builder().url(wsUrl).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectAttempt = 0
                _status.value = _status.value.copy(connected = true, lastError = null)
                com.aetherweb.app.hybrid.NetworkFabricManager.updateRelayStatus(configured = true, connected = true)
                // Flush queued outbound encrypted messages cleanly upon reconnect
                while (true) {
                    val queued = pendingOutbound.poll() ?: break
                    sendEncrypted(queued)
                }
                onConnected?.invoke()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val k = activeKey ?: return
                val cur = _status.value
                val plain = HybridRelayCrypto.openJsonEnvelope(cur.roomId, k, text) ?: return
                _status.value = cur.copy(receivedFrames = cur.receivedFrames + 1)
                onDecryptedPayload?.invoke(cur.roomId, plain)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _status.value = _status.value.copy(connected = false, lastError = t.message ?: "Relay unreachable (retrying…)")
                com.aetherweb.app.hybrid.NetworkFabricManager.updateRelayStatus(configured = true, connected = false)
                scheduleReconnect()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _status.value = _status.value.copy(connected = false)
                com.aetherweb.app.hybrid.NetworkFabricManager.updateRelayStatus(configured = true, connected = false)
                if (!userDisconnected) scheduleReconnect()
            }
        })
    }

    fun sendEncrypted(payload: ByteArray): Boolean {
        val ws = webSocket
        val key = activeKey
        val cur = _status.value
        if (ws == null || key == null || !cur.connected) {
            if (!userDisconnected && lastConfig != null && pendingOutbound.size < 64) {
                pendingOutbound.offer(payload)
            }
            return false
        }
        val envelope = HybridRelayCrypto.sealJsonEnvelope(cur.roomId, key, payload)
        val ok = ws.send(envelope)
        if (ok) _status.value = cur.copy(sentFrames = cur.sentFrames + 1)
        return ok
    }

    fun disconnect() {
        userDisconnected = true
        pendingReconnect?.cancel(false)
        pendingReconnect = null
        try { webSocket?.close(1000, "User disconnect") } catch (_: Exception) {}
        webSocket = null
        activeKey = null
        _status.value = _status.value.copy(connected = false)
        com.aetherweb.app.hybrid.NetworkFabricManager.updateRelayStatus(
            configured = _status.value.relayUrl.isNotBlank(),
            connected = false
        )
    }
}
