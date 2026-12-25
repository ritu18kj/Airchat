package com.aetherweb.app.hybrid

import android.content.Context
import java.util.Base64
import java.util.UUID

data class RelayConfig(
    val url: String = "",
    val roomId: String = "global-drop",
    val passphrase: String = "",
    val enabled: Boolean = false
)

data class RelayChatEnvelope(
    val messageId: String,
    val senderId: String,
    val senderName: String,
    val recipientId: String?,
    val text: String,
    val timestampMs: Long
)

/**
 * Persists the user's zero-knowledge wss:// relay configuration across restarts
 * and encodes/decodes live chat envelopes without org.json so codec tests run
 * directly on the plain JVM.
 */
object RelayConfigStore {
    private const val PREFS_NAME = "airchat_relay_prefs"
    private const val KEY_URL = "relay_url"
    private const val KEY_ROOM = "relay_room"
    private const val KEY_PASS = "relay_pass"
    private const val KEY_ENABLED = "relay_enabled"
    private const val CHAT_PREFIX = "ACWAN1|"

    fun load(context: Context): RelayConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return RelayConfig(
            url = prefs.getString(KEY_URL, "").orEmpty().trim(),
            roomId = prefs.getString(KEY_ROOM, "global-drop").orEmpty().ifBlank { "global-drop" },
            passphrase = prefs.getString(KEY_PASS, "").orEmpty(),
            enabled = prefs.getBoolean(KEY_ENABLED, false)
        )
    }

    fun save(context: Context, config: RelayConfig) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_URL, config.url.trim())
            .putString(KEY_ROOM, config.roomId.trim().ifBlank { "global-drop" })
            .putString(KEY_PASS, config.passphrase)
            .putBoolean(KEY_ENABLED, config.enabled && config.url.isNotBlank())
            .apply()
    }

    fun setDisabled(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_ENABLED, false).apply()
    }

    fun encodeChatEnvelope(
        senderId: String,
        senderName: String,
        text: String,
        recipientId: String? = null,
        messageId: String = UUID.randomUUID().toString(),
        timestampMs: Long = System.currentTimeMillis()
    ): ByteArray {
        val enc = Base64.getEncoder()
        fun b64(s: String): String = enc.encodeToString(s.toByteArray(Charsets.UTF_8))
        val frame = buildString {
            append(CHAT_PREFIX)
            append(b64(messageId)).append('|')
            append(b64(senderId.ifBlank { "anon" })).append('|')
            append(b64(senderName.ifBlank { "Friend" })).append('|')
            append(b64(recipientId.orEmpty())).append('|')
            append(b64(text)).append('|')
            append(timestampMs)
        }
        return frame.toByteArray(Charsets.UTF_8)
    }

    fun decodeChatEnvelope(bytes: ByteArray, fallbackSenderId: String = "relay-peer"): RelayChatEnvelope? {
        val raw = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull() ?: return null
        if (raw.isBlank()) return null
        if (!raw.startsWith(CHAT_PREFIX)) {
            return RelayChatEnvelope(
                messageId = "wan_${raw.hashCode()}_${System.currentTimeMillis() / 5000}",
                senderId = fallbackSenderId,
                senderName = "Online Friend",
                recipientId = null,
                text = raw,
                timestampMs = System.currentTimeMillis()
            )
        }
        return runCatching {
            val parts = raw.removePrefix(CHAT_PREFIX).split('|')
            if (parts.size < 6) return null
            val dec = Base64.getDecoder()
            fun str(i: Int): String = String(dec.decode(parts[i]), Charsets.UTF_8)
            val rec = str(3).ifBlank { null }
            RelayChatEnvelope(
                messageId = str(0).ifBlank { UUID.randomUUID().toString() },
                senderId = str(1).ifBlank { fallbackSenderId },
                senderName = str(2).ifBlank { "Online Friend" },
                recipientId = rec,
                text = str(4),
                timestampMs = parts[5].toLongOrNull() ?: System.currentTimeMillis()
            )
        }.getOrNull()
    }

    /**
     * Builds a single shareable `airchat://relay?...` deep link / QR payload so
     * two phones pair the encrypted relay in 1 scan instead of typing 3 fields.
     */
    fun encodeRelayLink(config: RelayConfig): String? {
        val cleanUrl = config.url.trim()
        if (!isValidRelayUrl(cleanUrl)) return null
        val cleanRoom = config.roomId.trim().ifBlank { "global-drop" }
        fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
        return buildString {
            append("airchat://relay?url=").append(enc(cleanUrl))
            append("&room=").append(enc(cleanRoom))
            if (config.passphrase.isNotEmpty()) {
                append("&pass=").append(enc(config.passphrase))
            }
        }
    }

    fun decodeRelayLink(raw: String): RelayConfig? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("airchat://relay", ignoreCase = true)) return null
        val queryIndex = trimmed.indexOf('?')
        if (queryIndex < 0 || queryIndex == trimmed.lastIndex) return null
        val params = mutableMapOf<String, String>()
        for (pair in trimmed.substring(queryIndex + 1).split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val k = runCatching { java.net.URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrNull() ?: continue
            val v = runCatching { java.net.URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrNull() ?: continue
            params[k] = v
        }
        val url = params["url"].orEmpty().trim()
        if (!isValidRelayUrl(url)) return null
        val room = params["room"].orEmpty().trim().ifBlank { "global-drop" }
        val pass = params["pass"].orEmpty()
        return RelayConfig(url = url, roomId = room, passphrase = pass, enabled = true)
    }

    fun isValidRelayUrl(url: String): Boolean {
        val u = url.trim().lowercase()
        return u.startsWith("wss://") || u.startsWith("ws://") ||
            u.startsWith("https://") || u.startsWith("http://")
    }
}
