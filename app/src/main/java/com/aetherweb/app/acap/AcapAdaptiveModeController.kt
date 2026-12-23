package com.aetherweb.app.acap

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Automatic Graceful Degradation Mode Ladder with Hysteresis.
 *
 * Prevents flapping on noisy links: upgrading requires 2 consecutive strong readings,
 * while downgrading happens immediately on severe degradation so users never see "Connection Lost".
 */
enum class AcapAdaptiveMode(
    val label: String,
    val shortLabel: String,
    val detail: String
) {
    LIVE_VIDEO("Live Video", "Video", "High throughput (>400 kbps, <120 ms RTT)"),
    REALTIME_VOICE("Real-Time Voice", "Voice", "Balanced link (24–400 kbps, <15% loss)"),
    WALKIE_TALKIE_PTT("Walkie-Talkie PTT", "PTT", "Weak link (8–24 kbps) — half-duplex bursts"),
    MICRO_TEXT_CLIP("Micro-Text + Clip", "Micro", "Multi-hop BLE — compact binary + voice bursts"),
    DTN_STORE_FORWARD("DTN Store & Forward", "DTN", "Disconnected — queued on disk for carry & sync")
}

class AcapAdaptiveModeController {
    private val _currentMode = MutableStateFlow(AcapAdaptiveMode.DTN_STORE_FORWARD)
    val currentMode: StateFlow<AcapAdaptiveMode> = _currentMode.asStateFlow()

    private var upgradeStreak = 0
    private var pendingUpgradeTarget: AcapAdaptiveMode? = null

    fun evaluate(estimatedKbps: Float, rttMs: Float, lossPercent: Int): AcapAdaptiveMode {
        val target = when {
            estimatedKbps <= 0.1f || lossPercent >= 95 -> AcapAdaptiveMode.DTN_STORE_FORWARD
            estimatedKbps >= 400f && rttMs <= 120f && lossPercent <= 10 -> AcapAdaptiveMode.LIVE_VIDEO
            estimatedKbps >= 24f && lossPercent <= 20 -> AcapAdaptiveMode.REALTIME_VOICE
            estimatedKbps >= 8f && lossPercent <= 45 -> AcapAdaptiveMode.WALKIE_TALKIE_PTT
            else -> AcapAdaptiveMode.MICRO_TEXT_CLIP
        }

        val current = _currentMode.value
        if (target == current) {
            upgradeStreak = 0
            pendingUpgradeTarget = null
            return current
        }

        // Ordinal 0 is highest bandwidth (LIVE_VIDEO), 4 is DTN_STORE_FORWARD
        val isDowngrade = target.ordinal > current.ordinal
        if (isDowngrade) {
            upgradeStreak = 0
            pendingUpgradeTarget = null
            _currentMode.value = target
            return target
        }

        // Upgrade requires 2 consecutive observations to stop rapid mode flapping
        if (pendingUpgradeTarget == target) {
            upgradeStreak++
            if (upgradeStreak >= 2) {
                _currentMode.value = target
                upgradeStreak = 0
                pendingUpgradeTarget = null
            }
        } else {
            pendingUpgradeTarget = target
            upgradeStreak = 1
        }
        return _currentMode.value
    }

    fun reset(mode: AcapAdaptiveMode = AcapAdaptiveMode.DTN_STORE_FORWARD) {
        upgradeStreak = 0
        pendingUpgradeTarget = null
        _currentMode.value = mode
    }
}
