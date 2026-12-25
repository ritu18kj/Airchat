package com.aetherweb.app.hybrid

import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin guards that keep AirChat's automatic transport selection
 * zero-popup whenever possible and prevent Wi-Fi reconnect spam/loops.
 * Zero Android dependencies so every edge case is JVM unit-tested.
 */
object AutoConnectGuard {
    private const val BASE_BACKOFF_MS = 30_000L
    private const val MAX_BACKOFF_MS = 300_000L // 5 min cap after repeated cancels/failures
    private const val LAN_DIAL_COOLDOWN_MS = 15_000L

    private data class SsidAttempt(
        val lastAttemptMs: Long,
        val failureCount: Int
    )

    private val ssidAttempts = ConcurrentHashMap<String, SsidAttempt>()
    private val lanDialTimestamps = ConcurrentHashMap<String, Long>()

    /**
     * Only auto-join a BLE-advertised LocalOnlyHotspot when NO zero-popup
     * path (existing Wi-Fi, shared LAN, or Wi-Fi Aware NAN) is available
     * and the per-SSID cooldown/backoff has elapsed.
     */
    fun shouldAutoJoinHotspot(
        ssid: String,
        pwd: String,
        autoJoinEnabled: Boolean,
        isHotspotActive: Boolean,
        isWifiConnected: Boolean,
        hasLanPeers: Boolean,
        hasWifiAwarePeers: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val cleanSsid = ssid.trim().removeSurrounding("\"")
        val cleanPwd = pwd.trim().removeSurrounding("\"")
        if (!autoJoinEnabled) return false
        if (cleanSsid.isBlank() || cleanSsid == "5G_PROXIMITY") return false
        if (cleanPwd.isBlank() || cleanPwd == "PRIVATE") return false
        if (isHotspotActive) return false
        if (isWifiConnected) return false
        if (hasLanPeers) return false
        if (hasWifiAwarePeers) return false

        val attempt = ssidAttempts[cleanSsid] ?: return true
        val waitMs = backoffForFailures(attempt.failureCount)
        return (nowMs - attempt.lastAttemptMs) >= waitMs
    }

    fun recordHotspotAttempt(ssid: String, nowMs: Long = System.currentTimeMillis()) {
        val clean = ssid.trim().removeSurrounding("\"")
        if (clean.isBlank()) return
        val prev = ssidAttempts[clean]
        ssidAttempts[clean] = SsidAttempt(
            lastAttemptMs = nowMs,
            failureCount = (prev?.failureCount ?: 0) + 1
        )
    }

    fun recordHotspotSuccess(ssid: String) {
        val clean = ssid.trim().removeSurrounding("\"")
        if (clean.isBlank()) return
        ssidAttempts.remove(clean)
    }

    fun recordHotspotFailure(ssid: String, nowMs: Long = System.currentTimeMillis()) {
        val clean = ssid.trim().removeSurrounding("\"")
        if (clean.isBlank()) return
        val prev = ssidAttempts[clean]
        val failures = ((prev?.failureCount ?: 0) + 1).coerceAtLeast(1)
        ssidAttempts[clean] = SsidAttempt(lastAttemptMs = nowMs, failureCount = failures)
    }

    /**
     * Prevents mDNS/UDP discovery beacons (sent every ~3.5s) from hammering
     * TCP socket dials to the same LAN IP.
     */
    fun shouldDialLanIp(ip: String, localIp: String?, nowMs: Long = System.currentTimeMillis()): Boolean {
        val clean = ip.trim()
        if (clean.isBlank() || clean == "0.0.0.0" || clean == "127.0.0.1") return false
        if (!localIp.isNullOrBlank() && clean == localIp.trim()) return false
        val last = lanDialTimestamps[clean] ?: return true
        return (nowMs - last) >= LAN_DIAL_COOLDOWN_MS
    }

    fun recordLanDial(ip: String, nowMs: Long = System.currentTimeMillis()) {
        val clean = ip.trim()
        if (clean.isNotBlank()) lanDialTimestamps[clean] = nowMs
    }

    /**
     * Deterministic tie-breaker when two phones discover each other simultaneously:
     * the lexicographically smaller node ID stays host/initiator so they don't swap roles.
     */
    fun shouldLocalActAsHost(localNodeId: String, remoteNodeId: String): Boolean {
        if (localNodeId.isBlank() || remoteNodeId.isBlank()) return false
        return localNodeId.compareTo(remoteNodeId, ignoreCase = true) < 0
    }

    fun backoffForFailures(failureCount: Int): Long {
        if (failureCount <= 0) return 0L
        val shift = (failureCount - 1).coerceAtMost(4)
        return (BASE_BACKOFF_MS shl shift).coerceAtMost(MAX_BACKOFF_MS)
    }

    fun resetForTest() {
        ssidAttempts.clear()
        lanDialTimestamps.clear()
    }
}
