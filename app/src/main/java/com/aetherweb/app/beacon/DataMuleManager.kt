package com.aetherweb.app.beacon

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

enum class MulePriority(val rank: Int, val label: String) {
    SOS(3, "SOS"),
    HIGH(2, "High"),
    NORMAL(1, "Normal")
}

enum class MuleStatus(val label: String) {
    CARRIED_LOCALLY("Carried locally — waiting for bridge or target"),
    UPLOADED_BRIDGE("Uploaded to Hybrid Internet Bridge"),
    DELIVERED("Delivered"),
    EXPIRED("Expired")
}

data class MuleCapsule(
    val capsuleId: String,
    val destinationHint: String,
    val payloadPreview: String,
    val encryptedBytes: ByteArray,
    val priority: MulePriority,
    val createdAtMs: Long,
    val ttlMs: Long,
    val hops: Int = 0,
    val status: MuleStatus = MuleStatus.CARRIED_LOCALLY
) {
    fun isExpired(nowMs: Long): Boolean = nowMs - createdAtMs > ttlMs
}

/**
 * Pure-software Store-Carry-Forward Data-Mule manager.
 * Holds priority-ordered encrypted capsules (with TTL expiry & dedup digest) until
 * the user's own phone or a friend's phone encounters the destination or ANY internet bridge.
 */
class DataMuleManager(private val maxCapsules: Int = 64) {
    private val store = ConcurrentHashMap<String, MuleCapsule>()
    private var persistenceFile: java.io.File? = null
    private val _capsules = MutableStateFlow<List<MuleCapsule>>(emptyList())
    val capsules: StateFlow<List<MuleCapsule>> = _capsules.asStateFlow()

    fun attachPersistenceFile(file: java.io.File) {
        persistenceFile = file
        loadFromDisk(file)
    }

    private fun saveToDisk() {
        val file = persistenceFile ?: return
        try {
            val encoder = java.util.Base64.getEncoder()
            val sb = StringBuilder()
            for (c in store.values) {
                val dest = encoder.encodeToString(c.destinationHint.toByteArray(Charsets.UTF_8))
                val prev = encoder.encodeToString(c.payloadPreview.toByteArray(Charsets.UTF_8))
                val enc = encoder.encodeToString(c.encryptedBytes)
                sb.append(c.capsuleId).append('|')
                    .append(dest).append('|')
                    .append(prev).append('|')
                    .append(enc).append('|')
                    .append(c.priority.name).append('|')
                    .append(c.createdAtMs).append('|')
                    .append(c.ttlMs).append('|')
                    .append(c.hops).append('|')
                    .append(c.status.name)
                    .append('\n')
            }
            val tmp = java.io.File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(sb.toString(), Charsets.UTF_8)
            tmp.renameTo(file)
        } catch (_: Exception) {}
    }

    private fun loadFromDisk(file: java.io.File) {
        if (!file.exists()) return
        try {
            val decoder = java.util.Base64.getDecoder()
            file.readLines(Charsets.UTF_8).forEach { line ->
                if (line.isBlank()) return@forEach
                val parts = line.split('|')
                if (parts.size < 9) return@forEach
                val id = parts[0]
                val dest = String(decoder.decode(parts[1]), Charsets.UTF_8)
                val prev = String(decoder.decode(parts[2]), Charsets.UTF_8)
                val bytes = decoder.decode(parts[3])
                val prio = runCatching { MulePriority.valueOf(parts[4]) }.getOrDefault(MulePriority.NORMAL)
                val created = parts[5].toLongOrNull() ?: return@forEach
                val ttl = parts[6].toLongOrNull() ?: (10 * 60 * 1000L)
                val hops = parts[7].toIntOrNull() ?: 0
                val status = runCatching { MuleStatus.valueOf(parts[8]) }.getOrDefault(MuleStatus.CARRIED_LOCALLY)
                store[id] = MuleCapsule(id, dest, prev, bytes, prio, created, ttl, hops, status)
            }
            publish(System.currentTimeMillis(), persist = false)
        } catch (_: Exception) {}
    }

    fun enqueue(
        destinationHint: String,
        payloadPreview: String,
        encryptedBytes: ByteArray,
        priority: MulePriority = MulePriority.NORMAL,
        ttlMs: Long = 10 * 60 * 1000L, // Default matches 10-minute delivery tolerance
        nowMs: Long = System.currentTimeMillis()
    ): MuleCapsule {
        val id = digestId(destinationHint, encryptedBytes)
        val capsule = MuleCapsule(
            capsuleId = id,
            destinationHint = destinationHint,
            payloadPreview = payloadPreview.take(80),
            encryptedBytes = encryptedBytes,
            priority = priority,
            createdAtMs = nowMs,
            ttlMs = ttlMs
        )
        store[id] = capsule
        evictIfNeeded(nowMs)
        publish(nowMs)
        return capsule
    }

    /**
     * Returns pending non-expired capsules ordered by highest priority first, then oldest first.
     */
    fun getPendingForFlush(nowMs: Long = System.currentTimeMillis()): List<MuleCapsule> {
        pruneExpired(nowMs)
        return store.values
            .filter { it.status == MuleStatus.CARRIED_LOCALLY }
            .sortedWith(compareByDescending<MuleCapsule> { it.priority.rank }.thenBy { it.createdAtMs })
    }

    /**
     * Opportunistically flushes pending capsules through a live transport bridge (e.g., Hybrid Internet Relay).
     * Returns count of capsules successfully handed off.
     */
    fun flushToBridge(nowMs: Long = System.currentTimeMillis(), sender: (MuleCapsule) -> Boolean): Int {
        var sent = 0
        for (cap in getPendingForFlush(nowMs)) {
            if (sender(cap)) {
                store[cap.capsuleId] = cap.copy(status = MuleStatus.UPLOADED_BRIDGE, hops = cap.hops + 1)
                sent++
            }
        }
        if (sent > 0) publish(nowMs)
        return sent
    }

    fun pruneExpired(nowMs: Long = System.currentTimeMillis()): Int {
        var removed = 0
        val it = store.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.value.isExpired(nowMs) && e.value.status == MuleStatus.CARRIED_LOCALLY) {
                store[e.key] = e.value.copy(status = MuleStatus.EXPIRED)
                removed++
            }
        }
        if (removed > 0) publish(nowMs)
        return removed
    }

    private fun evictIfNeeded(nowMs: Long) {
        if (store.size <= maxCapsules) return
        val victims = store.values
            .sortedWith(compareBy<MuleCapsule> { if (it.isExpired(nowMs)) 0 else 1 }.thenBy { it.priority.rank }.thenBy { it.createdAtMs })
            .take(store.size - maxCapsules)
        victims.forEach { store.remove(it.capsuleId) }
    }

    private fun publish(nowMs: Long, persist: Boolean = true) {
        _capsules.value = store.values
            .sortedWith(compareByDescending<MuleCapsule> { it.priority.rank }.thenByDescending { it.createdAtMs })
        if (persist) saveToDisk()
    }

    private fun digestId(dest: String, bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(dest.toByteArray(Charsets.UTF_8))
        md.update(':'.code.toByte())
        md.update(bytes)
        return md.digest().take(8).joinToString("") { "%02x".format(it) }
    }
}
