package com.aetherweb.app.acap

/**
 * AirChat Adaptive Multi-Modal Auto-Router ("AI Auto Mode").
 *
 * Just like a multi-model AI router dynamically picks the optimal model per prompt,
 * AcapAutoRouter inspects:
 *   1. User Demand Vector (intent, payload size, deadline, peer APK availability, range preference)
 *   2. Live Hardware Capabilities (Coded PHY S=8, Wi-Fi Aware NAN, Dual STA+AP, LE Audio Auracast)
 *   3. Measured Link & Device Telemetry (RSSI, ETX, RTT, loss%, battery%, screen state, crowd size)
 *
 * And outputs a deterministic, explainable routing + codec + power decision in <1 ms:
 *   - Which radio & frequency band to activate
 *   - Which framing / codec / integrity strategy to use
 *   - Which power profile to apply
 *   - Whether an opportunistic BLE encounter should upgrade to a short Wi-Fi burst ("Relay-Burst")
 */
enum class AcapDemandIntent(val label: String) {
    IDLE_STANDBY("Idle Standby"),
    SOS("SOS Emergency"),
    MICRO_TEXT("Quick Text"),
    PTT_VOICE("Walkie-Talkie PTT"),
    LIVE_VOICE("Live Voice Call"),
    LIVE_VIDEO("Live Video Call"),
    BULK_FILE("File / APK Share"),
    CLIPBOARD("Clipboard Sync"),
    WEB_GUEST("Browser Guest (No APK)")
}

data class AcapDemand(
    val intent: AcapDemandIntent,
    val payloadBytes: Long = 128L,
    val deadlineMs: Long = 5_000L,
    val peerHasApk: Boolean = true,
    val prefersMaxRange: Boolean = false
)

data class AcapEnvContext(
    val codedPhyHw: Boolean = false,
    val wifiAwareHw: Boolean = false,
    val dualStaApHw: Boolean = false,
    val leAudioBroadcastHw: Boolean = false,
    val rssiDbm: Int = -72,
    val etx: Float = 1.2f,
    val rttMs: Float = 85f,
    val lossPercent: Int = 5,
    val batteryPercent: Int = 78,
    val screenOn: Boolean = true,
    val peerCount: Int = 2,
    val hasActiveWifiLink: Boolean = false,
    val isEmergency: Boolean = false
)

enum class AcapRouteRadio(val label: String, val rangeHint: String, val throughputHint: String) {
    SLEEP_OFFLOAD("HW PendingIntent Sleep", "Passive Listen", "0 kbps (Doze)"),
    BLE_LEGACY_1M("BLE 1M PHY", "10–40 m", "~20–80 kbps"),
    BLE_CODED_PHY_S8("BLE Coded PHY S=8", "150–300 m LOS / 30–70 m indoor", "~125 kbps raw"),
    WIFI_AWARE_NAN("Wi-Fi Aware (NAN)", "10–30 m (1-hop)", "50–250 Mbps"),
    WIFI_DIRECT_2_4GHZ("Wi-Fi Direct 2.4 GHz", "35–90 m (walls)", "20–65 Mbps"),
    WIFI_DIRECT_5GHZ("Wi-Fi Direct 5 GHz", "10–35 m (LOS)", "120–450 Mbps"),
    LOCAL_HOTSPOT_PORTAL("LocalOnlyHotspot :8080", "25–60 m (universal)", "40–180 Mbps"),
    DTN_STORE_CARRY("DTN Store-and-Carry", "Unlimited (delay-tolerant)", "Sync on encounter"),
    PARALLEL_SOS_ALL("Parallel (Coded+1M+Wi-Fi)", "Max reachable", "Dual-path redundant")
}

enum class AcapRouteCodec(val label: String) {
    NONE_LISTEN("HW UUID Filter"),
    ACAP_BINARY_FEC("ACAP 22B + XOR-FEC"),
    AMR_NB_475_PTT("AMR-NB 4.75 kbps Burst"),
    IMA_ADPCM_LIVE("IMA-ADPCM 4:1 UDP"),
    WEBRTC_720P("WebRTC HD 720p"),
    WEBRTC_480P("WebRTC 480p"),
    WEBRTC_240P("WebRTC Low 240p"),
    WEBRTC_AUDIO_ONLY("WebRTC Audio-Only"),
    RESUMABLE_CHUNKED_SHA256("Resumable Range + SHA-256"),
    OFFLINE_PORTAL_HTTP("Offline Web Portal + APK")
}

enum class AcapPowerProfile(val label: String) {
    DOZE_HARDWARE_OFFLOAD("Doze HW Offload"),
    BURST_THEN_SLEEP("Burst-then-Sleep"),
    TRICKLE_BALANCED("Trickle Balanced"),
    HIGH_THROUGHPUT_BURST("Short High-Speed Burst"),
    EMERGENCY_OVERRIDE("Emergency Full Power")
}

data class AcapRouteDecision(
    val intent: AcapDemandIntent,
    val radio: AcapRouteRadio,
    val fallbackRadio: AcapRouteRadio,
    val codec: AcapRouteCodec,
    val power: AcapPowerProfile,
    val useFec: Boolean,
    val trickleK: Int,
    val bypassBatteryFloor: Boolean,
    val shortBadge: String,
    val reason: String,
    val confidencePercent: Int,
    val storeCarryUpgradeHint: String? = null
)

data class RelayBurstDecision(
    val shouldUpgradeToWifi: Boolean,
    val recommendedBand: String,
    val reason: String
)

object AcapAutoRouter {

    const val FAR_RSSI_THRESHOLD_DBM = -82
    const val BLACKOUT_LOSS_PERCENT = 95
    const val DENSE_CROWD_PEER_COUNT = 12
    const val LOW_BATTERY_FLOOR_PERCENT = 20
    const val LARGE_FILE_BYTES = 5L * 1024L * 1024L
    const val RELAY_BURST_MIN_BYTES = 4L * 1024L

    /**
     * Computes the optimal Radio, Band, Codec, Resilience & Power profile for a demand vector.
     */
    fun decide(demand: AcapDemand, env: AcapEnvContext): AcapRouteDecision {
        val effectiveEmergency = env.isEmergency || demand.intent == AcapDemandIntent.SOS
        val lowBattery = env.batteryPercent <= LOW_BATTERY_FLOOR_PERCENT
        val isBlackout = env.lossPercent >= BLACKOUT_LOSS_PERCENT || (env.peerCount == 0 && !env.hasActiveWifiLink)
        val isFarOrWeak = env.rssiDbm <= FAR_RSSI_THRESHOLD_DBM || demand.prefersMaxRange
        val isDenseCrowd = env.peerCount >= DENSE_CROWD_PEER_COUNT
        val bleLongRangeRadio = if (env.codedPhyHw) AcapRouteRadio.BLE_CODED_PHY_S8 else AcapRouteRadio.BLE_LEGACY_1M

        // 0. SOS always bypasses battery floor, sleep, and single-radio limits
        if (effectiveEmergency) {
            return AcapRouteDecision(
                intent = demand.intent,
                radio = AcapRouteRadio.PARALLEL_SOS_ALL,
                fallbackRadio = AcapRouteRadio.DTN_STORE_CARRY,
                codec = AcapRouteCodec.ACAP_BINARY_FEC,
                power = AcapPowerProfile.EMERGENCY_OVERRIDE,
                useFec = true,
                trickleK = 4,
                bypassBatteryFloor = true,
                shortBadge = "AUTO → Parallel SOS (k=4)",
                reason = "Emergency priority bypasses ${env.batteryPercent}% battery floor and floods Coded PHY + 1M + Wi-Fi with 2x XOR-FEC.",
                confidencePercent = if (env.codedPhyHw) 98 else 88,
                storeCarryUpgradeHint = "Persisted 72h in DTN vault for disconnected peers."
            )
        }

        // 1. Idle screen-off background listening -> Hardware PendingIntent Sleep Offload
        if (demand.intent == AcapDemandIntent.IDLE_STANDBY || (!env.screenOn && demand.intent == AcapDemandIntent.MICRO_TEXT && env.peerCount == 0)) {
            return AcapRouteDecision(
                intent = demand.intent,
                radio = AcapRouteRadio.SLEEP_OFFLOAD,
                fallbackRadio = AcapRouteRadio.BLE_LEGACY_1M,
                codec = AcapRouteCodec.NONE_LISTEN,
                power = AcapPowerProfile.DOZE_HARDWARE_OFFLOAD,
                useFec = false,
                trickleK = 2,
                bypassBatteryFloor = false,
                shortBadge = "AUTO → HW Sleep Offload",
                reason = "Screen off / idle: pushes static UUID ScanFilter into Bluetooth silicon to target ~2–4%/day idle drain.",
                confidencePercent = 94
            )
        }

        // 2. Peer does not have APK (iPhone, laptop, or new Android guest) -> Universal Hotspot Portal
        if (demand.intent == AcapDemandIntent.WEB_GUEST || !demand.peerHasApk) {
            return AcapRouteDecision(
                intent = demand.intent,
                radio = AcapRouteRadio.LOCAL_HOTSPOT_PORTAL,
                fallbackRadio = AcapRouteRadio.WIFI_DIRECT_2_4GHZ,
                codec = if (demand.intent == AcapDemandIntent.LIVE_VIDEO) AcapRouteCodec.WEBRTC_480P else AcapRouteCodec.OFFLINE_PORTAL_HTTP,
                power = if (lowBattery) AcapPowerProfile.BURST_THEN_SLEEP else AcapPowerProfile.HIGH_THROUGHPUT_BURST,
                useFec = false,
                trickleK = 1,
                bypassBatteryFloor = false,
                shortBadge = "AUTO → Local Portal :8080",
                reason = "Zero-install guest (Safari/Chrome/PC): iOS blocks Web Bluetooth, so LocalOnlyHotspot QR + offline HTTP portal + /download-apk guarantees 100% reach.",
                confidencePercent = 96,
                storeCarryUpgradeHint = "Offer /download-apk over local Wi-Fi (30–100 MB/s)."
            )
        }

        // 3. Complete blackout / zero peers -> DTN Store-and-Carry (except live calls warn explicitly)
        if (isBlackout) {
            val isRealtime = demand.intent == AcapDemandIntent.LIVE_VIDEO || demand.intent == AcapDemandIntent.LIVE_VOICE
            return AcapRouteDecision(
                intent = demand.intent,
                radio = AcapRouteRadio.DTN_STORE_CARRY,
                fallbackRadio = bleLongRangeRadio,
                codec = if (demand.intent == AcapDemandIntent.PTT_VOICE) AcapRouteCodec.AMR_NB_475_PTT else AcapRouteCodec.ACAP_BINARY_FEC,
                power = AcapPowerProfile.BURST_THEN_SLEEP,
                useFec = true,
                trickleK = 2,
                bypassBatteryFloor = false,
                shortBadge = "AUTO → DTN Vault (0 links)",
                reason = if (isRealtime) {
                    "No reachable peers (loss ${env.lossPercent}%). Live stream suspended; convert to PTT burst / text and carry in Room DTN vault."
                } else {
                    "No reachable peers (loss ${env.lossPercent}%). Stored encrypted in Room DTN vault for 32B Bloom anti-entropy sync on next encounter."
                },
                confidencePercent = 93,
                storeCarryUpgradeHint = "Auto-upgrades to short Wi-Fi burst when missing queue > 4 KB."
            )
        }

        // 4. Intent-specific multi-modal orchestration
        return when (demand.intent) {
            AcapDemandIntent.LIVE_VIDEO -> decideVideo(demand, env, lowBattery, isFarOrWeak, bleLongRangeRadio)
            AcapDemandIntent.LIVE_VOICE -> decideLiveVoice(demand, env, lowBattery, isFarOrWeak, bleLongRangeRadio)
            AcapDemandIntent.PTT_VOICE -> decidePttVoice(demand, env, lowBattery, isFarOrWeak, bleLongRangeRadio)
            AcapDemandIntent.BULK_FILE -> decideBulkFile(demand, env, lowBattery, isFarOrWeak)
            AcapDemandIntent.CLIPBOARD -> decideClipboard(demand, env, lowBattery, isFarOrWeak, bleLongRangeRadio)
            AcapDemandIntent.MICRO_TEXT,
            AcapDemandIntent.SOS,
            AcapDemandIntent.IDLE_STANDBY,
            AcapDemandIntent.WEB_GUEST -> decideMicroText(demand, env, lowBattery, isFarOrWeak, isDenseCrowd, bleLongRangeRadio)
        }
    }

    private fun decideVideo(
        demand: AcapDemand,
        env: AcapEnvContext,
        lowBattery: Boolean,
        isFarOrWeak: Boolean,
        bleLongRange: AcapRouteRadio
    ): AcapRouteDecision {
        // Severely degraded -> honest graceful step-down to audio-only / PTT burst
        if (env.lossPercent >= 45 || env.rttMs >= 650f || (!env.hasActiveWifiLink && isFarOrWeak && lowBattery)) {
            return AcapRouteDecision(
                intent = demand.intent,
                radio = if (env.hasActiveWifiLink) AcapRouteRadio.WIFI_DIRECT_2_4GHZ else bleLongRange,
                fallbackRadio = AcapRouteRadio.DTN_STORE_CARRY,
                codec = if (env.hasActiveWifiLink) AcapRouteCodec.WEBRTC_AUDIO_ONLY else AcapRouteCodec.AMR_NB_475_PTT,
                power = AcapPowerProfile.TRICKLE_BALANCED,
                useFec = true,
                trickleK = 2,
                bypassBatteryFloor = false,
                shortBadge = if (env.hasActiveWifiLink) "AUTO → Audio-Only (loss ${env.lossPercent}%)" else "AUTO → PTT Burst (weak link)",
                reason = "Video link unsustainable (${env.lossPercent}% loss, ${env.rttMs.toInt()} ms RTT). Stepping down seamlessly without dropping the call.",
                confidencePercent = 91
            )
        }

        val prefer5Ghz = !isFarOrWeak && !lowBattery && env.lossPercent < 15
        val radio = when {
            prefer5Ghz -> AcapRouteRadio.WIFI_DIRECT_5GHZ
            else -> AcapRouteRadio.WIFI_DIRECT_2_4GHZ
        }
        val codec = when {
            lowBattery || env.lossPercent >= 25 || env.rttMs >= 300f -> AcapRouteCodec.WEBRTC_240P
            env.lossPercent >= 12 || env.rttMs >= 160f || isFarOrWeak -> AcapRouteCodec.WEBRTC_480P
            else -> AcapRouteCodec.WEBRTC_720P
        }
        return AcapRouteDecision(
            intent = demand.intent,
            radio = radio,
            fallbackRadio = AcapRouteRadio.WIFI_DIRECT_2_4GHZ,
            codec = codec,
            power = AcapPowerProfile.HIGH_THROUGHPUT_BURST,
            useFec = false,
            trickleK = 1,
            bypassBatteryFloor = false,
            shortBadge = "AUTO → ${if (prefer5Ghz) "5 GHz" else "2.4 GHz"} ${codec.label.removePrefix("WebRTC ")}",
            reason = if (prefer5Ghz) {
                "Strong close link (${env.rssiDbm} dBm, ${env.lossPercent}% loss) favors 5 GHz clean spectrum for low-jitter HD WebRTC."
            } else {
                "Weak/noisy or low-battery conditions favor 2.4 GHz wall penetration and adaptive ${codec.label}."
            },
            confidencePercent = 92
        )
    }

    private fun decideLiveVoice(
        demand: AcapDemand,
        env: AcapEnvContext,
        lowBattery: Boolean,
        isFarOrWeak: Boolean,
        bleLongRange: AcapRouteRadio
    ): AcapRouteDecision {
        if (!env.hasActiveWifiLink && (env.lossPercent >= 30 || isFarOrWeak)) {
            return AcapRouteDecision(
                intent = demand.intent,
                radio = bleLongRange,
                fallbackRadio = AcapRouteRadio.DTN_STORE_CARRY,
                codec = AcapRouteCodec.AMR_NB_475_PTT,
                power = AcapPowerProfile.BURST_THEN_SLEEP,
                useFec = true,
                trickleK = 2,
                bypassBatteryFloor = false,
                shortBadge = "AUTO → PTT ${if (env.codedPhyHw) "Coded S=8" else "BLE 1M"}",
                reason = "No stable Wi-Fi (${env.rssiDbm} dBm, ${env.lossPercent}% loss). Switching live call to connectionless AMR-NB 4.75 kbps XOR-FEC walkie-talkie bursts.",
                confidencePercent = 89
            )
        }
        return AcapRouteDecision(
            intent = demand.intent,
            radio = AcapRouteRadio.WIFI_DIRECT_2_4GHZ,
            fallbackRadio = bleLongRange,
            codec = AcapRouteCodec.IMA_ADPCM_LIVE,
            power = if (lowBattery) AcapPowerProfile.TRICKLE_BALANCED else AcapPowerProfile.HIGH_THROUGHPUT_BURST,
            useFec = env.lossPercent >= 15,
            trickleK = 1,
            bypassBatteryFloor = false,
            shortBadge = "AUTO → 2.4 GHz ADPCM",
            reason = "2.4 GHz Wi-Fi maximizes wall penetration while zero-allocation IMA-ADPCM 4:1 keeps live voice crisp with low jitter.",
            confidencePercent = 93
        )
    }

    private fun decidePttVoice(
        demand: AcapDemand,
        env: AcapEnvContext,
        lowBattery: Boolean,
        isFarOrWeak: Boolean,
        bleLongRange: AcapRouteRadio
    ): AcapRouteDecision {
        val useWifi = env.hasActiveWifiLink && !isFarOrWeak && env.lossPercent < 25
        val radio = if (useWifi) AcapRouteRadio.WIFI_DIRECT_2_4GHZ else bleLongRange
        val codec = if (useWifi) AcapRouteCodec.IMA_ADPCM_LIVE else AcapRouteCodec.AMR_NB_475_PTT
        return AcapRouteDecision(
            intent = demand.intent,
            radio = radio,
            fallbackRadio = AcapRouteRadio.DTN_STORE_CARRY,
            codec = codec,
            power = if (useWifi && !lowBattery) AcapPowerProfile.TRICKLE_BALANCED else AcapPowerProfile.BURST_THEN_SLEEP,
            useFec = true,
            trickleK = 2,
            bypassBatteryFloor = false,
            shortBadge = if (useWifi) "AUTO → Wi-Fi PTT" else if (env.codedPhyHw) "AUTO → S=8 AMR-NB 4.75k" else "AUTO → BLE 1M AMR-NB",
            reason = if (useWifi) {
                "Existing Wi-Fi link reused with zero radio wake penalty."
            } else {
                "Connectionless ${radio.label} + XOR-FEC sends ~593 B/s AMR-NB bursts with zero GATT handshake overhead."
            },
            confidencePercent = if (env.codedPhyHw || useWifi) 94 else 82,
            storeCarryUpgradeHint = if (lowBattery) "Battery ${env.batteryPercent}%: keeping Wi-Fi asleep." else null
        )
    }

    private fun decideBulkFile(
        demand: AcapDemand,
        env: AcapEnvContext,
        lowBattery: Boolean,
        isFarOrWeak: Boolean
    ): AcapRouteDecision {
        val radio = when {
            env.wifiAwareHw && !isFarOrWeak && demand.payloadBytes <= 50L * 1024L * 1024L && !env.hasActiveWifiLink ->
                AcapRouteRadio.WIFI_AWARE_NAN
            !isFarOrWeak && demand.payloadBytes >= LARGE_FILE_BYTES ->
                AcapRouteRadio.WIFI_DIRECT_5GHZ
            isFarOrWeak ->
                AcapRouteRadio.WIFI_DIRECT_2_4GHZ
            else ->
                AcapRouteRadio.LOCAL_HOTSPOT_PORTAL
        }
        return AcapRouteDecision(
            intent = demand.intent,
            radio = radio,
            fallbackRadio = AcapRouteRadio.WIFI_DIRECT_2_4GHZ,
            codec = AcapRouteCodec.RESUMABLE_CHUNKED_SHA256,
            power = if (lowBattery) AcapPowerProfile.BURST_THEN_SLEEP else AcapPowerProfile.HIGH_THROUGHPUT_BURST,
            useFec = false,
            trickleK = 1,
            bypassBatteryFloor = false,
            shortBadge = "AUTO → ${radio.label.replace("Wi-Fi Direct ", "")} Resumable",
            reason = "Bulk transfer (${formatSize(demand.payloadBytes)}) uses byte-offset Range/RESUME + SHA-256 so walk-aways never restart from 0%.",
            confidencePercent = 95,
            storeCarryUpgradeHint = if (isFarOrWeak) "Move closer for automatic 5 GHz boost (3–5x faster)." else "Tear down Wi-Fi immediately after SHA-256 verify."
        )
    }

    private fun decideClipboard(
        demand: AcapDemand,
        env: AcapEnvContext,
        lowBattery: Boolean,
        isFarOrWeak: Boolean,
        bleLongRange: AcapRouteRadio
    ): AcapRouteDecision {
        val smallEnoughForBle = demand.payloadBytes <= 2048L
        val radio = when {
            env.hasActiveWifiLink -> AcapRouteRadio.WIFI_DIRECT_2_4GHZ
            smallEnoughForBle && isFarOrWeak -> bleLongRange
            smallEnoughForBle -> AcapRouteRadio.BLE_LEGACY_1M
            else -> AcapRouteRadio.LOCAL_HOTSPOT_PORTAL
        }
        return AcapRouteDecision(
            intent = demand.intent,
            radio = radio,
            fallbackRadio = AcapRouteRadio.DTN_STORE_CARRY,
            codec = if (smallEnoughForBle) AcapRouteCodec.ACAP_BINARY_FEC else AcapRouteCodec.RESUMABLE_CHUNKED_SHA256,
            power = if (lowBattery) AcapPowerProfile.BURST_THEN_SLEEP else AcapPowerProfile.TRICKLE_BALANCED,
            useFec = smallEnoughForBle,
            trickleK = 2,
            bypassBatteryFloor = false,
            shortBadge = "AUTO → ${if (env.hasActiveWifiLink) "Wi-Fi" else radio.label}",
            reason = if (smallEnoughForBle) {
                "Compact clipboard (${formatSize(demand.payloadBytes)}) avoids waking Wi-Fi radio unnecessarily."
            } else {
                "Large clipboard payload exceeds BLE burst budget; promoting to resumable local Wi-Fi."
            },
            confidencePercent = 91
        )
    }

    private fun decideMicroText(
        demand: AcapDemand,
        env: AcapEnvContext,
        lowBattery: Boolean,
        isFarOrWeak: Boolean,
        isDenseCrowd: Boolean,
        bleLongRange: AcapRouteRadio
    ): AcapRouteDecision {
        val radio = when {
            env.hasActiveWifiLink && !isFarOrWeak && env.lossPercent < 20 -> AcapRouteRadio.WIFI_DIRECT_2_4GHZ
            isDenseCrowd && !isFarOrWeak -> AcapRouteRadio.BLE_LEGACY_1M // Avoid 8x S=8 airtime collision storms in crowds
            isFarOrWeak || env.lossPercent >= 20 -> bleLongRange
            else -> AcapRouteRadio.BLE_LEGACY_1M
        }
        val trickleK = if (isDenseCrowd) 2 else 3
        val power = when {
            lowBattery -> AcapPowerProfile.BURST_THEN_SLEEP
            isDenseCrowd -> AcapPowerProfile.TRICKLE_BALANCED
            else -> AcapPowerProfile.BURST_THEN_SLEEP
        }
        val badge = when (radio) {
            AcapRouteRadio.BLE_CODED_PHY_S8 -> "AUTO → Coded PHY S=8"
            AcapRouteRadio.WIFI_DIRECT_2_4GHZ -> "AUTO → Wi-Fi Fast Path"
            else -> if (isDenseCrowd) "AUTO → BLE 1M (Trickle k=$trickleK)" else "AUTO → BLE 1M Burst"
        }
        val reason = when {
            radio == AcapRouteRadio.BLE_CODED_PHY_S8 ->
                "Weak/far link (${env.rssiDbm} dBm, ${env.lossPercent}% loss): +12 dB S=8 coding gain reaches 1–2 more walls with zero GATT handshake."
            isDenseCrowd ->
                "Dense crowd (${env.peerCount} peers): avoiding 8x S=8 airtime bloat; BLE 1M + Trickle k=$trickleK suppresses redundant floods."
            env.hasActiveWifiLink ->
                "Active Wi-Fi link reused for near-instant ACAP binary delivery."
            else ->
                "Healthy short-range link (${env.rssiDbm} dBm): fast BLE 1M burst saves airtime & battery."
        }
        return AcapRouteDecision(
            intent = demand.intent,
            radio = radio,
            fallbackRadio = AcapRouteRadio.DTN_STORE_CARRY,
            codec = AcapRouteCodec.ACAP_BINARY_FEC,
            power = power,
            useFec = isFarOrWeak || env.lossPercent >= 15,
            trickleK = trickleK,
            bypassBatteryFloor = false,
            shortBadge = badge,
            reason = reason,
            confidencePercent = if (radio == AcapRouteRadio.BLE_CODED_PHY_S8 && !env.codedPhyHw) 75 else 93
        )
    }

    /**
     * Original "Relay-Burst Switching" policy:
     * Keep phones asleep on BLE/Coded PHY while exchanging 32B Bloom DTN diffs.
     * Promote to a short 3–10s Wi-Fi burst ONLY when missing delta warrants spinning up Wi-Fi.
     */
    fun shouldUpgradeBleEncounterToWifiBurst(
        missingDtnBytes: Long,
        peerRssiDbm: Int,
        batteryPercent: Int,
        isEmergency: Boolean = false
    ): RelayBurstDecision {
        if (missingDtnBytes <= 0L) {
            return RelayBurstDecision(false, "NONE", "Bloom diff matched — zero missing bundles.")
        }
        if (batteryPercent <= LOW_BATTERY_FLOOR_PERCENT && !isEmergency) {
            return RelayBurstDecision(false, "BLE", "Battery $batteryPercent% below floor; stay on low-power BLE for non-SOS delta.")
        }
        if (missingDtnBytes < RELAY_BURST_MIN_BYTES) {
            return RelayBurstDecision(false, "BLE", "Small delta (${formatSize(missingDtnBytes)}) drains faster over BLE than Wi-Fi wake overhead.")
        }
        if (peerRssiDbm <= -88) {
            return RelayBurstDecision(false, "BLE_CODED_S8", "Peer too weak ($peerRssiDbm dBm) for stable Wi-Fi burst; carry via Coded PHY.")
        }
        val band = if (peerRssiDbm >= -68) "5 GHz" else "2.4 GHz"
        return RelayBurstDecision(
            shouldUpgradeToWifi = true,
            recommendedBand = band,
            reason = "Missing ${formatSize(missingDtnBytes)} at $peerRssiDbm dBm — trigger short $band burst, drain queue, then sleep."
        )
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> "${"%.1f".format(bytes / (1024.0 * 1024.0 * 1024.0))} GB"
        bytes >= 1024L * 1024L -> "${"%.1f".format(bytes / (1024.0 * 1024.0))} MB"
        bytes >= 1024L -> "${bytes / 1024L} KB"
        else -> "${bytes} B"
    }
}
