package com.aetherweb.app.acap

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

/**
 * Built-in Chaos Fault Injector for repeatable stress testing of ACAP v1.
 *
 * Allows injecting controlled packet loss (0..90%), artificial RTT jitter,
 * blackout state (simulating dead zones / background OS kill), and relay failure.
 */
data class ChaosConfig(
    val enabled: Boolean = false,
    val packetLossPercent: Int = 0,     // 0..90
    val addedJitterMs: Long = 0L,       // 0..1500
    val blackoutActive: Boolean = false, // 100% drop until restored
    val maxHopsCap: Int = 7
)

class ChaosFaultInjector(
    private val random: Random = Random.Default
) {
    private val _config = MutableStateFlow(ChaosConfig())
    val config: StateFlow<ChaosConfig> = _config.asStateFlow()

    @Volatile var totalEvaluated: Long = 0L
        private set
    @Volatile var totalDropped: Long = 0L
        private set

    fun update(transform: (ChaosConfig) -> ChaosConfig) {
        val next = transform(_config.value)
        _config.value = next.copy(
            packetLossPercent = next.packetLossPercent.coerceIn(0, 90),
            addedJitterMs = next.addedJitterMs.coerceIn(0L, 2_000L),
            maxHopsCap = next.maxHopsCap.coerceIn(1, 16)
        )
    }

    fun setConfig(config: ChaosConfig) {
        _config.value = config.copy(
            packetLossPercent = config.packetLossPercent.coerceIn(0, 90),
            addedJitterMs = config.addedJitterMs.coerceIn(0L, 2_000L),
            maxHopsCap = config.maxHopsCap.coerceIn(1, 16)
        )
    }

    fun resetCounters() {
        totalEvaluated = 0L
        totalDropped = 0L
    }

    /**
     * Returns true if the packet should be DROPPED on this hop.
     */
    fun shouldDrop(hopIndex: Int = 0): Boolean {
        val cfg = _config.value
        if (!cfg.enabled) return false
        totalEvaluated++
        if (cfg.blackoutActive || hopIndex >= cfg.maxHopsCap) {
            totalDropped++
            return true
        }
        if (cfg.packetLossPercent <= 0) return false
        val drop = random.nextInt(100) < cfg.packetLossPercent
        if (drop) totalDropped++
        return drop
    }

    fun sampleJitterMs(): Long {
        val cfg = _config.value
        if (!cfg.enabled || cfg.addedJitterMs <= 0L) return 0L
        return random.nextLong(0L, cfg.addedJitterMs + 1L)
    }
}
