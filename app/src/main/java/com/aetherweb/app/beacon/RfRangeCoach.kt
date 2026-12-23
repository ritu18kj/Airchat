package com.aetherweb.app.beacon

import kotlin.math.abs

enum class LinkTrend(val label: String) {
    IMPROVING("Signal Improving"),
    STABLE("Link Stable"),
    FADING("Signal Fading — Move Higher"),
    NO_SIGNAL("No Samples Yet")
}

data class RfCoachReport(
    val smoothedRssiDbm: Double,
    val sampleCount: Int,
    val trend: LinkTrend,
    val estimatedQualityPct: Int,
    val advice: String
)

/**
 * Stock-phone RF & Geometry Link Coach (pure physics math, no special hardware).
 * Uses EMA smoothing and slope analysis on live BLE/Wi-Fi RSSI samples to give
 * actionable elevation/Fresnel positioning tips for maximizing outdoor 2.4 GHz reach.
 */
class RfRangeCoach(private val alpha: Double = 0.35) {
    private var ema: Double? = null
    private var previousEma: Double? = null
    private var count: Int = 0

    fun recordRssi(rssiDbm: Int): RfCoachReport {
        val clamped = rssiDbm.coerceIn(-120, -20).toDouble()
        previousEma = ema
        ema = if (ema == null) clamped else (alpha * clamped) + ((1.0 - alpha) * ema!!)
        count++
        return snapshot()
    }

    fun reset() {
        ema = null
        previousEma = null
        count = 0
    }

    fun snapshot(): RfCoachReport {
        val cur = ema ?: return RfCoachReport(
            smoothedRssiDbm = 0.0,
            sampleCount = 0,
            trend = LinkTrend.NO_SIGNAL,
            estimatedQualityPct = 0,
            advice = "Move phones 1.5 m+ off the ground with clear line of sight before testing."
        )
        val delta = previousEma?.let { cur - it } ?: 0.0
        val trend = when {
            count < 2 || abs(delta) < 1.2 -> LinkTrend.STABLE
            delta >= 1.2 -> LinkTrend.IMPROVING
            else -> LinkTrend.FADING
        }
        val quality = (((cur + 105.0) / 55.0) * 100.0).toInt().coerceIn(0, 100)
        val advice = when {
            cur >= -65.0 -> "Strong link (${cur.toInt()} dBm) — Wi-Fi Direct / LAN ideal for full-speed video."
            cur >= -82.0 -> "Moderate link (${cur.toInt()} dBm) — use 2.4 GHz for better wall penetration."
            cur >= -96.0 -> "Weak edge (${cur.toInt()} dBm) — lift phone above 1.5 m to clear ground Fresnel zone; switch to Coded PHY / Beacon slices."
            else -> "Near noise floor (${cur.toInt()} dBm) — queue in Data-Mule or wait for Hybrid Internet / passing AirChat bridge."
        }
        return RfCoachReport(
            smoothedRssiDbm = cur,
            sampleCount = count,
            trend = trend,
            estimatedQualityPct = quality,
            advice = advice
        )
    }
}
