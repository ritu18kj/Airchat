package com.aetherweb.app.acap

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadLocalRandom

/**
 * Trickle-inspired duplicate suppression controller (IETF RFC 6206 concepts adapted for BLE Mesh).
 *
 * Replaces blind coin-flip flooding (`Math.random() < p`) with neighbor-overhear suppression:
 *   - When a node receives a new message, it schedules a short jittered backoff window `t`.
 *   - If it overhears `k` identical copies of that message from nearby relays BEFORE `t` fires,
 *     it SUPPRESSES its own redundant transmission — drastically cutting channel collisions and
 *     radio battery burn in dense crowds while guaranteeing delivery in sparse links.
 *   - Priority `P0_SOS` raises the suppression threshold so life-safety alerts always punch through.
 */
class AcapTrickleController(
    private val defaultRedundancyK: Int = 2,
    private val sosRedundancyK: Int = 4,
    private val windowTtlMs: Long = 20_000L
) {
    private data class Counter(
        var seenCount: Int = 1,
        @Volatile var lastSeenMs: Long = System.currentTimeMillis()
    )

    private val counters = ConcurrentHashMap<Long, Counter>()

    @Volatile var suppressedCount: Long = 0L
        private set
    @Volatile var forwardedCount: Long = 0L
        private set

    /**
     * Records an overheard copy of `msgId` and returns the current seen count.
     */
    fun recordOverheard(msgId: Long, nowMs: Long = System.currentTimeMillis()): Int {
        evictStale(nowMs)
        val c = counters.compute(msgId) { _, existing ->
            if (existing == null) Counter(1, nowMs)
            else {
                existing.seenCount++
                existing.lastSeenMs = nowMs
                existing
            }
        }
        return c?.seenCount ?: 1
    }

    /**
     * Computes randomized Trickle backoff delay (ms).
     * High-priority SOS transmits rapidly; lower-priority traffic yields slightly longer to let
     * better-positioned neighbors suppress redundant hops.
     */
    fun computeBackoffMs(priority: AcapPriority, linkScore: Float = 50f): Long {
        val (baseMin, baseMax) = when (priority) {
            AcapPriority.P0_SOS -> 12L to 40L
            AcapPriority.P1_CONTROL -> 18L to 55L
            AcapPriority.P2_VOICE -> 20L to 65L
            AcapPriority.P3_TEXT_DTN -> 45L to 160L
            AcapPriority.P4_BULK -> 90L to 260L
        }
        // Stronger relays (high ETX/battery score) speak sooner so weak relays suppress themselves
        val scoreBias = ((100f - linkScore.coerceIn(0f, 100f)) * 0.6f).toLong()
        return ThreadLocalRandom.current().nextLong(baseMin, baseMax) + scoreBias
    }

    /**
     * Call RIGHT AFTER backoff sleep expires. Returns true if this node should transmit,
     * false if neighbors already saturated redundancy threshold `k` (suppressed!).
     */
    fun shouldTransmitAfterBackoff(
        msgId: Long,
        priority: AcapPriority,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        evictStale(nowMs)
        val thresholdK = if (priority == AcapPriority.P0_SOS) sosRedundancyK else defaultRedundancyK
        val seen = counters[msgId]?.seenCount ?: 1
        return if (seen < thresholdK) {
            forwardedCount++
            true
        } else {
            suppressedCount++
            false
        }
    }

    fun resetMetrics() {
        suppressedCount = 0L
        forwardedCount = 0L
    }

    private fun evictStale(nowMs: Long) {
        if (counters.size < 256) return
        val it = counters.entries.iterator()
        while (it.hasNext()) {
            val (_, v) = it.next()
            if (nowMs - v.lastSeenMs > windowTtlMs) it.remove()
        }
    }
}
