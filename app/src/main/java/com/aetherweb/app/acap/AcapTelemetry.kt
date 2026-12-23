package com.aetherweb.app.acap

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Real per-packet telemetry recorder exporting publishable CSV datasets
 * (msgId, hops, radioTier, wireBytes, jsonBaselineBytes, latencyMs, retries, healedByFec, status).
 */
data class AcapTelemetryRecord(
    val timestampMs: Long,
    val msgIdHex: String,
    val hopCount: Int,
    val radioTier: String,
    val wireBytes: Int,
    val jsonBaselineBytes: Int,
    val latencyMs: Long,
    val retries: Int,
    val healedByFec: Boolean,
    val status: String // "DELIVERED", "DTN_QUEUED", "DROPPED", "CORRUPTED"
) {
    val compressionRatio: Float
        get() = if (wireBytes > 0) jsonBaselineBytes.toFloat() / wireBytes.toFloat() else 1f
}

data class AcapTelemetrySummary(
    val totalPackets: Int = 0,
    val deliveredCount: Int = 0,
    val dtnQueuedCount: Int = 0,
    val droppedCount: Int = 0,
    val fecHealedCount: Int = 0,
    val totalWireBytes: Long = 0L,
    val totalJsonBaselineBytes: Long = 0L,
    val avgLatencyMs: Float = 0f
) {
    val deliveryRatePercent: Float
        get() = if (totalPackets == 0) 0f else (deliveredCount * 100f) / totalPackets
    val avgCompressionFactor: Float
        get() = if (totalWireBytes <= 0L) 1f else totalJsonBaselineBytes.toFloat() / totalWireBytes.toFloat()
}

class AcapTelemetry(private val maxRecords: Int = 500) {
    private val records = ConcurrentLinkedDeque<AcapTelemetryRecord>()
    private val _summary = MutableStateFlow(AcapTelemetrySummary())
    val summary: StateFlow<AcapTelemetrySummary> = _summary.asStateFlow()

    fun record(entry: AcapTelemetryRecord) {
        records.addLast(entry)
        while (records.size > maxRecords) {
            records.pollFirst()
        }
        recomputeSummary()
    }

    fun recent(limit: Int = 50): List<AcapTelemetryRecord> =
        records.toList().takeLast(limit).reversed()

    fun clear() {
        records.clear()
        _summary.value = AcapTelemetrySummary()
    }

    fun exportCsv(): String {
        val sb = StringBuilder()
        sb.appendLine("timestamp_ms,msg_id,hops,radio_tier,wire_bytes,json_baseline_bytes,compression_x,latency_ms,retries,healed_by_fec,status")
        for (r in records) {
            sb.appendLine(
                "${r.timestampMs},${r.msgIdHex},${r.hopCount},${r.radioTier},${r.wireBytes},${r.jsonBaselineBytes}," +
                    "${String.format(java.util.Locale.US, "%.2f", r.compressionRatio)},${r.latencyMs},${r.retries},${r.healedByFec},${r.status}"
            )
        }
        return sb.toString()
    }

    private fun recomputeSummary() {
        val snapshot = records.toList()
        if (snapshot.isEmpty()) {
            _summary.value = AcapTelemetrySummary()
            return
        }
        var delivered = 0
        var queued = 0
        var dropped = 0
        var healed = 0
        var wire = 0L
        var json = 0L
        var latencySum = 0L
        var latencyCount = 0
        for (r in snapshot) {
            when (r.status) {
                "DELIVERED" -> {
                    delivered++
                    latencySum += r.latencyMs
                    latencyCount++
                }
                "DTN_QUEUED" -> queued++
                else -> dropped++
            }
            if (r.healedByFec) healed++
            wire += r.wireBytes
            json += r.jsonBaselineBytes
        }
        _summary.value = AcapTelemetrySummary(
            totalPackets = snapshot.size,
            deliveredCount = delivered,
            dtnQueuedCount = queued,
            droppedCount = dropped,
            fecHealedCount = healed,
            totalWireBytes = wire,
            totalJsonBaselineBytes = json,
            avgLatencyMs = if (latencyCount > 0) latencySum.toFloat() / latencyCount else 0f
        )
    }
}
