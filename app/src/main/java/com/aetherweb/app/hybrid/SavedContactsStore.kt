package com.aetherweb.app.hybrid

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Instagram-style saved contact backed by a device's persistent local ID (key fingerprint).
 * Lets users follow/save an @handle once and keep DM history across restarts —
 * zero phone number, zero email, zero cloud signup required.
 */
data class SavedContact(
    val peerId: String,
    val displayName: String,
    val handle: String,
    val savedAtMs: Long = System.currentTimeMillis(),
    val lastSeenMs: Long = System.currentTimeMillis()
)

object SavedContactsStore {
    private val map = ConcurrentHashMap<String, SavedContact>()
    private var persistenceFile: File? = null

    private val _contacts = MutableStateFlow<List<SavedContact>>(emptyList())
    val contacts: StateFlow<List<SavedContact>> = _contacts.asStateFlow()

    fun attachPersistenceFile(file: File) {
        persistenceFile = file
        load(file)
    }

    fun normalizeHandle(raw: String): String {
        val cleaned = raw.trim()
            .removePrefix("@")
            .lowercase()
            .replace(Regex("[^a-z0-9._]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_', '.')
            .take(24)
        return if (cleaned.isEmpty()) "" else "@$cleaned"
    }

    fun followOrUpdate(
        peerId: String,
        displayName: String,
        handle: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): SavedContact {
        val safeName = displayName.trim().ifBlank { "Friend" }.take(40)
        val normHandle = normalizeHandle(handle.ifBlank { safeName })
        val existing = map[peerId]
        val entry = SavedContact(
            peerId = peerId.trim(),
            displayName = safeName,
            handle = normHandle.ifBlank { "@${peerId.take(6).lowercase()}" },
            savedAtMs = existing?.savedAtMs ?: nowMs,
            lastSeenMs = nowMs
        )
        map[entry.peerId] = entry
        publish(persist = true)
        return entry
    }

    fun unfollow(peerId: String) {
        if (map.remove(peerId) != null) {
            publish(persist = true)
        }
    }

    fun isFollowing(peerId: String): Boolean = map.containsKey(peerId)

    fun findByHandle(rawHandle: String): SavedContact? {
        val target = normalizeHandle(rawHandle)
        if (target.isEmpty()) return null
        return map.values.firstOrNull { it.handle.equals(target, ignoreCase = true) }
    }

    private val SAFE_PEER_ID_REGEX = Regex("^[a-zA-Z0-9_.:-]{2,80}$")

    fun buildShareIdentityText(peerId: String, displayName: String, handle: String): String {
        val norm = normalizeHandle(handle.ifBlank { displayName })
        val encName = java.net.URLEncoder.encode(displayName.trim().take(40), "UTF-8").replace("+", "%20")
        val encHandle = java.net.URLEncoder.encode(norm.removePrefix("@"), "UTF-8")
        return "airchat://id/${peerId.trim()}?name=$encName&handle=$encHandle"
    }

    fun parseShareIdentity(raw: String): SavedContact? {
        val s = raw.trim()
        if (!s.startsWith("airchat://id/", ignoreCase = true)) return null
        val after = s.substring("airchat://id/".length)
        val idPart = after.substringBefore("?").trim()
        if (!SAFE_PEER_ID_REGEX.matches(idPart)) return null
        val query = after.substringAfter("?", "")
        var name = ""
        var handle = ""
        query.split("&").forEach { kv ->
            val k = kv.substringBefore("=")
            val vRaw = kv.substringAfter("=", "")
            val v = runCatching { java.net.URLDecoder.decode(vRaw, "UTF-8") }.getOrDefault(vRaw)
            if (k == "name") name = v.trim().take(40)
            if (k == "handle") handle = v.trim().take(32)
        }
        val cleanName = name.ifBlank { handle.ifBlank { "Friend" } }
        return SavedContact(
            peerId = idPart,
            displayName = cleanName,
            handle = normalizeHandle(handle.ifBlank { cleanName }).ifBlank { "@${idPart.take(6).lowercase()}" }
        )
    }

    fun resetForTest() {
        map.clear()
        persistenceFile = null
        _contacts.value = emptyList()
    }

    private fun publish(persist: Boolean) {
        _contacts.value = map.values.sortedByDescending { it.lastSeenMs }
        if (persist) save()
    }

    private fun save() {
        val file = persistenceFile ?: return
        try {
            val enc = Base64.getEncoder()
            val sb = StringBuilder()
            for (c in map.values) {
                sb.append(enc.encodeToString(c.peerId.toByteArray(Charsets.UTF_8))).append('|')
                    .append(enc.encodeToString(c.displayName.toByteArray(Charsets.UTF_8))).append('|')
                    .append(enc.encodeToString(c.handle.toByteArray(Charsets.UTF_8))).append('|')
                    .append(c.savedAtMs).append('|')
                    .append(c.lastSeenMs).append('\n')
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(sb.toString(), Charsets.UTF_8)
            tmp.renameTo(file)
        } catch (_: Exception) {}
    }

    private fun load(file: File) {
        if (!file.exists()) return
        try {
            val dec = Base64.getDecoder()
            file.readLines(Charsets.UTF_8).forEach { line ->
                if (line.isBlank()) return@forEach
                val parts = line.split('|')
                if (parts.size < 5) return@forEach
                val id = String(dec.decode(parts[0]), Charsets.UTF_8)
                val name = String(dec.decode(parts[1]), Charsets.UTF_8)
                val handle = String(dec.decode(parts[2]), Charsets.UTF_8)
                val savedAt = parts[3].toLongOrNull() ?: 0L
                val seenAt = parts[4].toLongOrNull() ?: savedAt
                map[id] = SavedContact(id, name, handle, savedAt, seenAt)
            }
            publish(persist = false)
        } catch (_: Exception) {}
    }
}
