package com.aetherweb.app.acap

import android.content.Context
import com.aetherweb.app.data.DtnBundleDao
import com.aetherweb.app.data.DtnBundleEntity
import com.aetherweb.app.data.MeshChatDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/**
 * Central runtime engine for AirChat Adaptive Protocol (ACAP v1).
 *
 * Connects:
 *  - Compact 22-byte binary codec + CRC-16 + optional DEFLATE
 *  - XOR parity FEC + selective NACK reassembler
 *  - Live Neighbor Link Table (EWMA ETX, RSSI, RTT, battery-aware relay election)
 *  - Room-backed persistent DTN bundle store-and-forward queue + 32B Bloom anti-entropy filter
 *  - Adaptive Mode Degradation Ladder (Video -> Voice -> PTT -> Micro-Text -> DTN)
 *  - Built-in Chaos Fault Injector + CSV Telemetry + Multi-Hop Benchmark Runner
 */
object AcapEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val linkTable = NeighborLinkTable()
    val chaosInjector = ChaosFaultInjector()
    val modeController = AcapAdaptiveModeController()
    val telemetry = AcapTelemetry()
    val trickleController = AcapTrickleController()
    val fecFramer = AcapFecFramer(shardPayloadSize = 64, stripeSize = 3)
    val reassembler = AcapFecFramer.Reassembler(stripeSize = 3)

    private var dtnDao: DtnBundleDao? = null
    private var initialized = false

    private val _dtnPendingCount = MutableStateFlow(0)
    val dtnPendingCount: StateFlow<Int> = _dtnPendingCount.asStateFlow()

    private val _lastBenchmark = MutableStateFlow<BenchmarkComparison?>(null)
    val lastBenchmark: StateFlow<BenchmarkComparison?> = _lastBenchmark.asStateFlow()

    private val _isBenchmarkRunning = MutableStateFlow(false)
    val isBenchmarkRunning: StateFlow<Boolean> = _isBenchmarkRunning.asStateFlow()

    private val _sleepOffloadEnabled = MutableStateFlow(true)
    val sleepOffloadEnabled: StateFlow<Boolean> = _sleepOffloadEnabled.asStateFlow()

    private val _wakeEventsCount = MutableStateFlow(0L)
    val wakeEventsCount: StateFlow<Long> = _wakeEventsCount.asStateFlow()

    private val _extAdvTxCount = MutableStateFlow(0L)
    val extAdvTxCount: StateFlow<Long> = _extAdvTxCount.asStateFlow()

    private val _extAdvRxCount = MutableStateFlow(0L)
    val extAdvRxCount: StateFlow<Long> = _extAdvRxCount.asStateFlow()

    private val _trickleSuppressedCount = MutableStateFlow(0L)
    val trickleSuppressedCount: StateFlow<Long> = _trickleSuppressedCount.asStateFlow()

    private val _codedPhySupported = MutableStateFlow(false)
    val codedPhySupported: StateFlow<Boolean> = _codedPhySupported.asStateFlow()

    data class AcapHwCapabilities(
        val codedPhy: Boolean = false,
        val wifiAwareNan: Boolean = false,
        val dualStaApConcurrency: Boolean = false,
        val leAudioBroadcast: Boolean = false
    )

    private val _hwCapabilities = MutableStateFlow(AcapHwCapabilities())
    val hwCapabilities: StateFlow<AcapHwCapabilities> = _hwCapabilities.asStateFlow()

    private val _autoModeEnabled = MutableStateFlow(true)
    val autoModeEnabled: StateFlow<Boolean> = _autoModeEnabled.asStateFlow()

    private val _lastAutoDecision = MutableStateFlow(
        AcapAutoRouter.decide(
            demand = AcapDemand(AcapDemandIntent.IDLE_STANDBY),
            env = AcapEnvContext()
        )
    )
    val lastAutoDecision: StateFlow<AcapRouteDecision> = _lastAutoDecision.asStateFlow()

    private val _lastRelayBurstDecision = MutableStateFlow(
        AcapAutoRouter.shouldUpgradeBleEncounterToWifiBurst(0L, -72, 80)
    )
    val lastRelayBurstDecision: StateFlow<RelayBurstDecision> = _lastRelayBurstDecision.asStateFlow()

    @Volatile
    var roomPrivacyKeyBytes: ByteArray? = null
        private set

    private val _aeadEncryptionEnabled = MutableStateFlow(false)
    val aeadEncryptionEnabled: StateFlow<Boolean> = _aeadEncryptionEnabled.asStateFlow()

    var wifiAwareNanManager: com.aetherweb.app.WifiAwareNanManager? = null
        private set

    fun setRoomPrivacyPin(pin: String) {
        val clean = pin.trim()
        if (clean.isEmpty()) {
            roomPrivacyKeyBytes = null
            _aeadEncryptionEnabled.value = false
        } else {
            roomPrivacyKeyBytes = AcapPrivacy.deriveRoomKeyBytes(clean)
            _aeadEncryptionEnabled.value = true
        }
    }

    fun setAutoModeEnabled(enabled: Boolean) {
        _autoModeEnabled.value = enabled
        if (enabled) refreshAdaptiveMode()
    }

    fun setSleepOffloadEnabled(enabled: Boolean) {
        _sleepOffloadEnabled.value = enabled
    }

    fun setCodedPhySupported(supported: Boolean) {
        _codedPhySupported.value = supported
    }

    fun recordWakeEvent() {
        _wakeEventsCount.value = _wakeEventsCount.value + 1L
    }

    fun recordExtendedAdvTx() {
        _extAdvTxCount.value = _extAdvTxCount.value + 1L
    }

    fun recordExtendedAdvRx() {
        _extAdvRxCount.value = _extAdvRxCount.value + 1L
    }

    fun syncTrickleMetrics() {
        _trickleSuppressedCount.value = trickleController.suppressedCount
    }

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val appCtx = context.applicationContext
        if (wifiAwareNanManager == null) {
            wifiAwareNanManager = com.aetherweb.app.WifiAwareNanManager(appCtx)
        }
        probeHardwareCapabilities(appCtx)
        val dao = MeshChatDatabase.getDatabase(appCtx).dtnBundleDao()
        dtnDao = dao
        scope.launch {
            dao.pruneExpiredOrDelivered()
            dao.observePendingCount()
                .catch { /* Ignore transient db close in tests */ }
                .collect { count -> _dtnPendingCount.value = count }
        }
    }

    private fun probeHardwareCapabilities(context: Context) {
        try {
            val pm = context.packageManager
            val wifiAware = pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_WIFI_AWARE)
            val btMgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
            val btAdapter = btMgr?.adapter
            val coded = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
                btAdapter?.isLeCodedPhySupported == true &&
                btAdapter.isLeExtendedAdvertisingSupported
            val dualStaAp = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                val wifiMgr = context.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
                try { wifiMgr?.isStaApConcurrencySupported == true } catch (_: Exception) { false }
            } else false
            val leAudioBcast = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                try { btAdapter?.isLeAudioBroadcastSourceSupported == android.bluetooth.BluetoothStatusCodes.FEATURE_SUPPORTED } catch (_: Exception) { false }
            } else false

            _codedPhySupported.value = coded
            _hwCapabilities.value = AcapHwCapabilities(
                codedPhy = coded,
                wifiAwareNan = wifiAware,
                dualStaApConcurrency = dualStaAp,
                leAudioBroadcast = leAudioBcast
            )
            refreshAdaptiveMode()
        } catch (_: Exception) {}
    }

    fun evaluateAutoRoute(
        demand: AcapDemand,
        envOverride: AcapEnvContext? = null
    ): AcapRouteDecision {
        val hw = _hwCapabilities.value
        val linkSnapshot = linkTable.snapshot.value
        val avgRssi = if (linkSnapshot.isNotEmpty()) linkSnapshot.map { it.rssiDbm }.average().toInt() else -72
        val avgEtx = if (linkSnapshot.isNotEmpty()) linkSnapshot.map { it.etx }.average().toFloat() else 1.2f
        val (_, rttMs) = linkTable.bestPathSummary()
        val lossPct = if (chaosInjector.config.value.enabled) {
            maxOf(linkTable.estimatedLossPercent(), chaosInjector.config.value.packetLossPercent)
        } else {
            linkTable.estimatedLossPercent()
        }
        val env = envOverride ?: AcapEnvContext(
            codedPhyHw = hw.codedPhy || _codedPhySupported.value,
            wifiAwareHw = hw.wifiAwareNan,
            dualStaApHw = hw.dualStaApConcurrency,
            leAudioBroadcastHw = hw.leAudioBroadcast,
            rssiDbm = avgRssi,
            etx = avgEtx,
            rttMs = rttMs,
            lossPercent = lossPct,
            peerCount = linkSnapshot.size,
            hasActiveWifiLink = linkSnapshot.any { it.radioTier == RadioTier.WIFI_DIRECT_LAN }
        )
        val decision = AcapAutoRouter.decide(demand, env)
        _lastAutoDecision.value = decision
        val estPendingBytes = _dtnPendingCount.value.toLong() * 512L
        _lastRelayBurstDecision.value = AcapAutoRouter.shouldUpgradeBleEncounterToWifiBurst(
            missingDtnBytes = estPendingBytes,
            peerRssiDbm = env.rssiDbm,
            batteryPercent = env.batteryPercent,
            isEmergency = env.isEmergency || demand.intent == AcapDemandIntent.SOS
        )
        return decision
    }

    /**
     * Classifies an outgoing raw JSON/text payload into its ACAP priority lane.
     */
    fun classifyPriority(payload: String): AcapPriority = when {
        payload.contains("\"sos_beacon\"") || payload.contains("\"isEmergency\":true") -> AcapPriority.P0_SOS
        payload.contains("\"delivery_ack\"") || payload.contains("\"sys_handshake\"") || payload.contains("\"radar_ping\"") -> AcapPriority.P1_CONTROL
        payload.contains("\"call_offer\"") || payload.contains("\"call_answer\"") || payload.contains("\"call_audio\"") -> AcapPriority.P2_VOICE
        payload.contains("\"shared_media\"") || payload.length > 2048 -> AcapPriority.P4_BULK
        else -> AcapPriority.P3_TEXT_DTN
    }

    /**
     * Encodes an outgoing message into ACAP v1 binary wire format, records real wire-byte telemetry,
     * and returns the binary frame (plus baseline JSON size for honest comparison).
     */
    fun encodeAndTrack(
        messageUuid: String,
        senderId: String,
        payloadJson: String,
        ttl: Int,
        radioTier: RadioTier,
        hopCount: Int = 0,
        status: String = "DELIVERED",
        retries: Int = 0,
        latencyMs: Long = 0L,
        healedByFec: Boolean = false
    ): ByteArray {
        val priority = classifyPriority(payloadJson)
        val type = when (priority) {
            AcapPriority.P0_SOS -> AcapMessageType.SOS_BEACON
            AcapPriority.P1_CONTROL -> AcapMessageType.ACK
            AcapPriority.P2_VOICE -> AcapMessageType.VOICE_BURST
            else -> AcapMessageType.TEXT
        }
        val rawBytes = payloadJson.toByteArray(Charsets.UTF_8)
        val keyBytes = roomPrivacyKeyBytes
        val sealedPayload = if (keyBytes != null) {
            AcapPrivacy.sealPayload(rawBytes, keyBytes)
        } else {
            AcapPrivacy.compressThenPad(rawBytes)
        }
        val baseFlags = if (priority == AcapPriority.P0_SOS) (AcapFlags.DTN_CARRY or AcapFlags.ACK_REQUIRED) else AcapFlags.DTN_CARRY
        val finalFlags = if (keyBytes != null) (baseFlags or AcapFlags.ENCRYPTED) else baseFlags
        val packet = AcapPacket(
            msgId = AcapCodec.compactMsgId(messageUuid),
            senderId = AcapPrivacy.rotatingRoutingTag(senderId),
            type = type,
            priority = priority,
            ttl = ttl,
            hopCount = hopCount,
            flags = finalFlags,
            payload = sealedPayload
        )
        // Strict privacy order: autoCompress=false so fixed-bucket sizes never collapse/leak length!
        val wireBytes = AcapCodec.encode(packet, autoCompress = false)
        val jsonBaselineBytes = payloadJson.toByteArray(Charsets.UTF_8).size + 190 // Standard MeshRouter JSON envelope overhead

        telemetry.record(
            AcapTelemetryRecord(
                timestampMs = System.currentTimeMillis(),
                msgIdHex = java.lang.Long.toHexString(packet.msgId).takeLast(8),
                hopCount = hopCount,
                radioTier = radioTier.label,
                wireBytes = wireBytes.size,
                jsonBaselineBytes = jsonBaselineBytes,
                latencyMs = latencyMs,
                retries = retries,
                healedByFec = healedByFec,
                status = status
            )
        )
        return wireBytes
    }

    /**
     * Persists a bundle into the Room DTN queue for store-and-forward carry across disconnects.
     */
    fun enqueueDtnBundle(
        messageUuid: String,
        senderId: String,
        senderName: String,
        payloadJson: String,
        ttl: Int,
        hopCount: Int = 0
    ) {
        val dao = dtnDao ?: return
        val priority = classifyPriority(payloadJson)
        val bundleId = AcapCodec.compactMsgId(messageUuid)
        val wireBytes = AcapCodec.encode(
            AcapPacket(
                msgId = bundleId,
                senderId = AcapCodec.compactNodeId(senderId),
                type = if (priority == AcapPriority.P0_SOS) AcapMessageType.SOS_BEACON else AcapMessageType.TEXT,
                priority = priority,
                ttl = ttl,
                hopCount = hopCount,
                flags = AcapFlags.DTN_CARRY,
                payload = payloadJson.toByteArray(Charsets.UTF_8)
            ),
            autoCompress = true
        )
        scope.launch {
            try {
                dao.enqueue(
                    DtnBundleEntity(
                        bundleId = bundleId,
                        originalMessageUuid = messageUuid,
                        senderId = senderId,
                        senderName = senderName,
                        priority = priority.code.toInt(),
                        ttlRemaining = ttl,
                        hopCount = hopCount,
                        wireBytes = wireBytes,
                        rawPayloadJson = payloadJson,
                        expiresAtMs = System.currentTimeMillis() + if (priority == AcapPriority.P0_SOS) 72 * 3600_000L else 24 * 3600_000L
                    )
                )
            } catch (_: Exception) { }
        }
    }

    fun markBundleDelivered(messageUuid: String) {
        val dao = dtnDao ?: return
        val bundleId = AcapCodec.compactMsgId(messageUuid)
        scope.launch {
            try { dao.updateStatus(bundleId, "DELIVERED") } catch (_: Exception) { }
        }
    }

    /**
     * Builds the compact 32-byte Bloom summary of pending DTN bundles to advertise on reconnect.
     */
    suspend fun buildLocalDtnSummary(): ByteArray {
        val dao = dtnDao ?: return DtnSummaryFilter().toBytes()
        val ids = dao.getAllPendingIds()
        return DtnSummaryFilter.encodeSyncPayload(ids)
    }

    /**
     * Returns only the pending DTN bundles that the reconnecting remote peer does NOT have.
     */
    suspend fun computeMissingBundlesForPeer(remoteFilterBytes: ByteArray): List<DtnBundleEntity> {
        val dao = dtnDao ?: return emptyList()
        val remoteFilter = DtnSummaryFilter.fromBytes(remoteFilterBytes) ?: return emptyList()
        val pending = dao.getPendingBundles()
        val missingIds = DtnSummaryFilter.computeMissingIds(pending.map { it.bundleId }, remoteFilter).toSet()
        return pending.filter { it.bundleId in missingIds }
    }

    fun refreshAdaptiveMode() {
        val (estKbps, rttMs) = linkTable.bestPathSummary()
        val lossPct = if (chaosInjector.config.value.enabled) {
            maxOf(linkTable.estimatedLossPercent(), chaosInjector.config.value.packetLossPercent)
        } else {
            linkTable.estimatedLossPercent()
        }
        modeController.evaluate(estKbps, rttMs, lossPct)
        if (_autoModeEnabled.value) {
            evaluateAutoRoute(
                demand = AcapDemand(
                    intent = if (linkTable.snapshot.value.isEmpty()) AcapDemandIntent.IDLE_STANDBY else AcapDemandIntent.MICRO_TEXT
                )
            )
        }
    }

    fun recordNeighborSeen(
        nodeId: String,
        displayName: String = "",
        radioTier: RadioTier,
        rssiDbm: Int = -70,
        rttMs: Float? = null,
        delivered: Boolean? = true,
        batteryPercent: Int? = null
    ) {
        linkTable.recordObservation(
            nodeId = nodeId,
            displayName = displayName,
            radioTier = radioTier,
            rssiDbm = rssiDbm,
            rttMs = rttMs,
            delivered = delivered,
            batteryPercent = batteryPercent
        )
        refreshAdaptiveMode()
    }

    /**
     * Runs the real in-process multi-hop stress benchmark (ACAP v1 vs Naive JSON Flood)
     * off the main thread and updates `lastBenchmark`.
     */
    fun runStressBenchmark(hops: Int = 3, perHopLossPercent: Int = 35, messagesCount: Int = 60) {
        if (_isBenchmarkRunning.value) return
        _isBenchmarkRunning.value = true
        scope.launch(Dispatchers.Default) {
            try {
                val result = AcapBenchmarkRunner.runComparison(
                    messagesCount = messagesCount,
                    hops = hops,
                    perHopLossPercent = perHopLossPercent
                )
                _lastBenchmark.value = result
            } finally {
                _isBenchmarkRunning.value = false
            }
        }
    }

    fun clearDtnQueue() {
        val dao = dtnDao ?: return
        scope.launch {
            try { dao.clearAll() } catch (_: Exception) { }
        }
        trickleController.resetMetrics()
        _trickleSuppressedCount.value = 0L
        _extAdvTxCount.value = 0L
        _extAdvRxCount.value = 0L
        _wakeEventsCount.value = 0L
    }
}
