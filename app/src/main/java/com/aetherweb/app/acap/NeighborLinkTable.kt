package com.aetherweb.app.acap

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.exp

/**
 * Live Neighbor Link Quality Table using real EWMA delivery ratio, ETX (Expected Transmission Count),
 * RSSI, RTT, radio tier capability, and battery-aware relay eligibility.
 *
 * Replaces blind random thinning with evidence-based link scoring so packets prefer strong,
 * high-bandwidth, battery-healthy relays and fall back cleanly when links degrade.
 */
data class NeighborLink(
    val nodeId: String,
    val compactId: Int,
    val displayName: String,
    val radioTier: RadioTier,
    val rssiDbm: Int,
    val ewmaDeliveryRatio: Float, // 0.05..1.0
    val ewmaRttMs: Float,
    val batteryPercent: Int,      // 0..100
    val isEmergencyRelay: Boolean = false,
    val lastSeenMs: Long = System.currentTimeMillis()
) {
    /**
     * ETX = 1 / deliveryRatio (lower is better; 1.0 = lossless, 5.0 = 80% loss).
     */
    val etx: Float
        get() = (1f / ewmaDeliveryRatio.coerceAtLeast(0.05f)).coerceAtMost(20f)

    /**
     * Battery-aware relay eligibility: nodes below 20% conserve battery unless Emergency/SOS is active.
     */
    val canRelayBulk: Boolean
        get() = batteryPercent >= 20 || isEmergencyRelay

    /**
     * Composite forwarding score (0..100, higher is better).
     */
    fun relayScore(priority: AcapPriority, nowMs: Long = System.currentTimeMillis()): Float {
        val ageSec = ((nowMs - lastSeenMs).coerceAtLeast(0L)) / 1000f
        val freshness = exp(-ageSec / 30f) // Decays smoothly after 30s without beacon/packet
        val linkQuality = ewmaDeliveryRatio.coerceIn(0.05f, 1f)
        val bandwidthFactor = when (radioTier) {
            RadioTier.WIFI_DIRECT_LAN -> 1.0f
            RadioTier.WIFI_AWARE -> 0.92f
            RadioTier.BLE_CODED_PHY -> 0.65f
            RadioTier.BLE_LEGACY -> 0.45f
            RadioTier.DTN_DISK -> 0.25f
        }
        val rssiFactor = ((rssiDbm + 105f) / 65f).coerceIn(0.1f, 1f)
        val batteryFactor = when {
            priority == AcapPriority.P0_SOS -> 1.0f
            batteryPercent >= 50 -> 1.0f
            batteryPercent >= 20 -> 0.72f
            else -> 0.20f
        }
        val raw = (linkQuality * 0.45f + bandwidthFactor * 0.25f + rssiFactor * 0.15f + freshness * 0.15f)
        return (raw * batteryFactor * 100f).coerceIn(0f, 100f)
    }
}

class NeighborLinkTable(
    private val staleTimeoutMs: Long = 90_000L,
    private val ewmaAlpha: Float = 0.25f
) {
    private val links = ConcurrentHashMap<String, NeighborLink>()
    private val _snapshot = MutableStateFlow<List<NeighborLink>>(emptyList())
    val snapshot: StateFlow<List<NeighborLink>> = _snapshot.asStateFlow()

    fun recordObservation(
        nodeId: String,
        displayName: String = "",
        radioTier: RadioTier,
        rssiDbm: Int = -70,
        rttMs: Float? = null,
        delivered: Boolean? = null,
        batteryPercent: Int? = null,
        isEmergencyRelay: Boolean? = null,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val existing = links[nodeId]
        val nextDelivery = when {
            delivered == null -> existing?.ewmaDeliveryRatio ?: 0.85f
            existing == null -> if (delivered) 0.90f else 0.40f
            else -> {
                val sample = if (delivered) 1f else 0f
                (existing.ewmaDeliveryRatio * (1f - ewmaAlpha) + sample * ewmaAlpha).coerceIn(0.05f, 1f)
            }
        }
        val nextRtt = when {
            rttMs == null -> existing?.ewmaRttMs ?: 45f
            existing == null -> rttMs.coerceAtLeast(1f)
            else -> existing.ewmaRttMs * (1f - ewmaAlpha) + rttMs.coerceAtLeast(1f) * ewmaAlpha
        }
        val nextTier = when {
            existing == null -> radioTier
            nowMs - existing.lastSeenMs > 20_000L -> radioTier
            radioTier.code >= existing.radioTier.code -> radioTier
            else -> existing.radioTier
        }
        links[nodeId] = NeighborLink(
            nodeId = nodeId,
            compactId = AcapCodec.compactNodeId(nodeId),
            displayName = displayName.ifBlank { existing?.displayName ?: nodeId.take(8) },
            radioTier = nextTier,
            rssiDbm = rssiDbm,
            ewmaDeliveryRatio = nextDelivery,
            ewmaRttMs = nextRtt,
            batteryPercent = (batteryPercent ?: existing?.batteryPercent ?: 80).coerceIn(0, 100),
            isEmergencyRelay = isEmergencyRelay ?: existing?.isEmergencyRelay ?: false,
            lastSeenMs = nowMs
        )
        pruneAndPublish(nowMs)
    }

    fun selectBestRelays(
        priority: AcapPriority,
        maxCount: Int = 3,
        nowMs: Long = System.currentTimeMillis()
    ): List<NeighborLink> {
        pruneAndPublish(nowMs)
        return links.values
            .filter { priority == AcapPriority.P0_SOS || priority == AcapPriority.P1_CONTROL || it.canRelayBulk || priority == AcapPriority.P3_TEXT_DTN }
            .sortedByDescending { it.relayScore(priority, nowMs) }
            .take(maxCount)
    }

    /**
     * Best overall path estimate used by the Adaptive Media Degradation Ladder.
     */
    fun bestPathSummary(nowMs: Long = System.currentTimeMillis()): Pair<Float, Float> {
        pruneAndPublish(nowMs)
        val best = links.values.maxByOrNull { it.relayScore(AcapPriority.P2_VOICE, nowMs) }
            ?: return 0f to 999f
        val estKbps = when (best.radioTier) {
            RadioTier.WIFI_DIRECT_LAN -> 2000f * best.ewmaDeliveryRatio
            RadioTier.WIFI_AWARE -> 800f * best.ewmaDeliveryRatio
            RadioTier.BLE_CODED_PHY -> 45f * best.ewmaDeliveryRatio
            RadioTier.BLE_LEGACY -> 16f * best.ewmaDeliveryRatio
            RadioTier.DTN_DISK -> 0f
        }
        return estKbps to best.ewmaRttMs
    }

    fun estimatedLossPercent(nowMs: Long = System.currentTimeMillis()): Int {
        pruneAndPublish(nowMs)
        val best = links.values.maxByOrNull { it.relayScore(AcapPriority.P2_VOICE, nowMs) }
            ?: return 100
        return ((1f - best.ewmaDeliveryRatio) * 100f).toInt().coerceIn(0, 100)
    }

    fun remove(nodeId: String) {
        links.remove(nodeId)
        _snapshot.value = links.values.toList()
    }

    fun clear() {
        links.clear()
        _snapshot.value = emptyList()
    }

    private fun pruneAndPublish(nowMs: Long) {
        val it = links.entries.iterator()
        while (it.hasNext()) {
            val (_, v) = it.next()
            if (nowMs - v.lastSeenMs > staleTimeoutMs) {
                it.remove()
            }
        }
        _snapshot.value = links.values.sortedByDescending { it.relayScore(AcapPriority.P3_TEXT_DTN, nowMs) }
    }
}
