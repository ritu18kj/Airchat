package com.aetherweb.app

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * BitChat-Grade BLE Mesh Transport + Dedicated Wi-Fi Auto-Bridge
 *
 * Key architectural upgrades inspired by permissionlesstech/bitchat-android:
 * 1. Tiny 6-byte ServiceData beacon inside the BLE Advertisement (< 15 bytes total)
 *    so Android 12, 13, 14, 15, and 16 NEVER fail with ADVERTISE_FAILED_DATA_TOO_LARGE.
 *    Beacon layout: [0xBC, chatSeqHi, chatSeqLo, wifiFlag, wifiHashHi, wifiHashLo]
 * 2. Dedicated Wi-Fi Room Bridge Characteristic (MESH_WIFI_BRIDGE_CHAR_UUID) completely
 *    separated from the BLE Chat Characteristic (MESH_CHAR_UUID). Chat traffic never
 *    overwrites Wi-Fi credentials, and Wi-Fi credentials never overwrite chat.
 * 3. Universal 20-byte ATT Chunk Slicer (0x02 frame header) + Offset GATT Reads so
 *    even devices stuck on the minimum 23-byte BLE MTU exchange full chat messages
 *    and Wi-Fi SSID/Password/IP handshakes 100% reliably in a single connection.
 * 4. Message-ID LRU Deduplication Cache so nearby peers receive each broadcast once.
 */
@SuppressLint("MissingPermission")
class BleMeshManager(
    private val context: Context,
    private val onWebBleMessage: (text: String, sender: String) -> Unit = { _, _ -> }
) {
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager.adapter
    private val scanner: BluetoothLeScanner? get() = bluetoothAdapter?.bluetoothLeScanner
    private val advertiser: BluetoothLeAdvertiser? get() = bluetoothAdapter?.bluetoothLeAdvertiser

    // 16-bit assigned UUID base keeps advertisement packets ultra-compact (<15 bytes)
    private val MESH_SERVICE_UUID = UUID.fromString("0000FEAA-0000-1000-8000-00805F9B34FB")
    private val MESH_CHAR_UUID = UUID.fromString("0000FEAB-0000-1000-8000-00805F9B34FB")
    // Dedicated Wi-Fi Auto-Bridge Characteristic (never collides with chat)
    private val MESH_WIFI_BRIDGE_CHAR_UUID = UUID.fromString("0000FEAC-0000-1000-8000-00805F9B34FB")
    // Dedicated 16-bit ServiceData UUID for connectionless ScanResponse Wi-Fi frames (0xB0 / 0xB1)
    private val WIFI_SCAN_RESP_UUID = UUID.fromString("0000FEAD-0000-1000-8000-00805F9B34FB")
    // Connectionless ACAP v1 Extended Advertising UUID (BLE Coded PHY S=8 / zero-GATT broadcast)
    private val ACAP_ADV_UUID = BlePendingIntentReceiver.ACAP_ADV_UUID
    private val PARCEL_UUID = ParcelUuid(MESH_SERVICE_UUID)
    private val WIFI_BEACON_PARCEL_UUID = ParcelUuid(WIFI_SCAN_RESP_UUID)
    private val ACAP_ADV_PARCEL_UUID = BlePendingIntentReceiver.ACAP_ADV_PARCEL_UUID

    // Door 4 (BLE + browser): web-guest chat characteristic
    private val MESH_WEB_CHAR_UUID = UUID.fromString("ca7061c5-06fc-4258-9ed5-e04a8f6a02fa")
    private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

    private val _incomingPackets = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val incomingPackets = _incomingPackets.asSharedFlow()

    private val _activeNodes = MutableStateFlow<List<MeshNode>>(emptyList())
    val activeNodes: StateFlow<List<MeshNode>> = _activeNodes.asStateFlow()

    private var isScanning = false
    var emergencyMode = false
    var longRangeMode = true
    private var isAdvertising = false
    private var gattServer: BluetoothGattServer? = null

    // Door 4 state: web-BLE guests with CCCD notify enabled
    private val webBleSubscribed = Collections.synchronizedSet(mutableSetOf<String>())
    private val webBleReassembly = ConcurrentHashMap<String, MutableMap<Int, WebBleChunks>>()
    // Native APK peers subscribed to MESH_CHAR_UUID notifications
    private val apkBleSubscribed = Collections.synchronizedSet(mutableSetOf<String>())
    private val apkChunkReassembly = ConcurrentHashMap<String, MutableMap<Int, WebBleChunks>>()

    // Deduplication cache for BitChat-style message IDs (prevents duplicate chat processing)
    private val seenBlePacketHashes = Collections.synchronizedSet(LinkedHashSet<Int>())

    private data class WebBleChunks(val total: Int, val chunks: Array<ByteArray?>, var lastSeen: Long)

    // Windows >= 30s total cycle prevent Android 7-16 AppScanStats from triggering SCAN_FAILED_SCANNING_TOO_FREQUENTLY (max 5 starts / 30s)
    enum class BleDutyCycle(val scanWindowMs: Long, val scanRestMs: Long, val label: String) {
        HIGH_ACTIVITY(28000L, 2500L, "SOS Boost (92% Duty)"),
        BALANCED(22000L, 8500L, "Active Mesh (72% Duty)"),
        ECO_SAVER(10000L, 22000L, "Battery Saver (31% Duty)"),
        ECO_STANDBY(5000L, 45000L, "Eco Standby (10% Duty)"),
        CONTINUOUS(0L, 0L, "Continuous Low Latency (100% Duty)")
    }

    var currentDutyCycle: BleDutyCycle = BleDutyCycle.BALANCED
        private set
    private var dutyCycleJob: kotlinx.coroutines.Job? = null
    private var shouldScan = false
    private var lastPeerActivityTime = System.currentTimeMillis()

    fun notifyPeerActivity() {
        lastPeerActivityTime = System.currentTimeMillis()
    }

    fun setDutyCycleMode(mode: BleDutyCycle) {
        currentDutyCycle = mode
        DiagnosticLogger.log("BLE Optimizer", "Duty Cycle", "Adaptive duty cycle mode changed to: ${mode.label}", EventStatus.INFO)
    }

    private var throttleReceiver: android.content.BroadcastReceiver? = null
    private var autoThrottleActive = false

    fun initAutoThrottle() {
        if (autoThrottleActive) return
        autoThrottleActive = true
        try {
            val battery = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            val level = battery?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, 100) ?: 100
            val scale = battery?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level * 100 / scale.coerceAtLeast(1) < 20) {
                setDutyCycleMode(BleDutyCycle.ECO_STANDBY)
            }
        } catch (e: Exception) { }

        throttleReceiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: android.content.Context?, intent: android.content.Intent?) {
                when (intent?.action) {
                    android.content.Intent.ACTION_SCREEN_OFF -> {
                        if (currentDutyCycle != BleDutyCycle.ECO_STANDBY) {
                            setDutyCycleMode(BleDutyCycle.ECO_SAVER)
                        }
                        if (com.aetherweb.app.acap.AcapEngine.sleepOffloadEnabled.value && !emergencyMode) {
                            startHardwareOffloadSleepScan()
                        }
                    }
                    android.content.Intent.ACTION_SCREEN_ON -> {
                        stopHardwareOffloadSleepScan()
                        if (currentDutyCycle == BleDutyCycle.ECO_SAVER) setDutyCycleMode(BleDutyCycle.BALANCED)
                        if (shouldScan && !isScanning) startSingleScanSession()
                    }
                    android.content.Intent.ACTION_BATTERY_LOW -> setDutyCycleMode(BleDutyCycle.ECO_STANDBY)
                    android.content.Intent.ACTION_BATTERY_OKAY -> {
                        if (currentDutyCycle == BleDutyCycle.ECO_SAVER) setDutyCycleMode(BleDutyCycle.BALANCED)
                    }
                }
            }
        }
        val filter = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_SCREEN_OFF)
            addAction(android.content.Intent.ACTION_SCREEN_ON)
            addAction(android.content.Intent.ACTION_BATTERY_LOW)
            addAction(android.content.Intent.ACTION_BATTERY_OKAY)
        }
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(throttleReceiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(throttleReceiver, filter)
            }
        } catch (e: Exception) {
            Log.w("BleMeshManager", "Auto-throttle receiver registration failed", e)
        }
    }

    fun releaseAutoThrottle() {
        try { throttleReceiver?.let { context.unregisterReceiver(it) } } catch (e: Exception) { }
        throttleReceiver = null
        autoThrottleActive = false
    }

    val isCodedPhySupported: Boolean
        get() = (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O && bluetoothAdapter?.isLeCodedPhySupported == true)

    // Dedicated non-colliding buffers:
    // 1. Latest BLE Chat / Mesh packet
    @Volatile
    private var currentChatPayload: ByteArray = ByteArray(0)
    @Volatile
    private var chatSequenceNumber: Int = 1

    // 2. Dedicated Wi-Fi Room Auto-Bridge Handshake JSON
    @Volatile
    private var currentWifiBridgePayload: ByteArray = ByteArray(0)
    @Volatile
    private var wifiBridgeHash: Int = 0

    // Outbound queue of recent chat payloads to actively push via 20-byte chunks when connecting to peers
    private val outboundChatQueue = ConcurrentLinkedQueue<ByteArray>()

    // Per-device state tracking from compact 6-byte BLE ServiceData beacons
    private data class PeerBeaconState(
        val lastChatSeq: Int,
        val lastWifiHash: Int,
        val lastReadTimestamp: Long
    )
    private val peerBeaconStates = ConcurrentHashMap<String, PeerBeaconState>()

    // Legacy S:/P:/I: fallback state
    private var lastHandshakeSsid: String? = null
    private var lastHandshakePwd: String? = null
    private var lastHandshakeIp: String? = null

    private val broadcastQueue = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    private val scope = CoroutineScope(Dispatchers.IO)

    @Volatile
    private var bridgeSsid: String = ""
    @Volatile
    private var bridgePwd: String = ""
    @Volatile
    private var bridgeIp: String = "192.168.43.1"
    @Volatile
    private var bridgePin: String = ""
    @Volatile
    private var scanResponseFrameIndex: Int = 0
    private var scanResponseRotatorJob: kotlinx.coroutines.Job? = null

    private data class ConnectionlessWifiParts(
        var hashByte: Int = -1,
        var ssid: String? = null,
        var ip: String? = null,
        var pwd: String? = null,
        var pin: String? = null,
        var lastEmittedHash: Int = -1
    )
    private val peerConnectionlessWifiCache = ConcurrentHashMap<String, ConnectionlessWifiParts>()

    fun updateWifiBridgeCredentials(ssid: String, pwd: String, ip: String, roomPin: String = "") {
        val cleanSsid = ssid.trim().removeSurrounding("\"")
        val cleanPwd = pwd.trim().removeSurrounding("\"")
        if (cleanSsid.isBlank() && roomPin.isBlank()) return
        startGattServer()
        val effectivePin = roomPin.trim().ifBlank { MeshNetworkManager.uiState.value.webSessionPin }
        bridgeSsid = cleanSsid.ifBlank { "5G_PROXIMITY" }
        bridgePwd = cleanPwd
        bridgeIp = ip.trim().ifBlank { "192.168.43.1" }
        bridgePin = effectivePin

        val cleanHandshake = org.json.JSONObject().apply {
            put("type", "handshake")
            put("ssid", bridgeSsid)
            put("pwd", bridgePwd)
            put("ip", bridgeIp)
            if (effectivePin.isNotBlank()) {
                put("roomPin", effectivePin)
            }
        }.toString()
        currentWifiBridgePayload = cleanHandshake.toByteArray(StandardCharsets.UTF_8)
        wifiBridgeHash = (cleanHandshake.hashCode() and 0xFFFF).let { if (it == 0) 1 else it }
        Log.i("BleMeshManager", "Direct Wi-Fi/5G Bridge characteristic updated (${currentWifiBridgePayload.size} B, hash=$wifiBridgeHash, pin=$effectivePin)")
        refreshBleAdvertisement()
        ensureScanResponseRotator()
    }

    private fun ensureScanResponseRotator() {
        if (scanResponseRotatorJob?.isActive == true) return
        scanResponseRotatorJob = scope.launch {
            while (isActive && currentWifiBridgePayload.isNotEmpty()) {
                delay(1100L)
                if (bluetoothAdapter?.isEnabled == true && isAdvertising) {
                    scanResponseFrameIndex = (scanResponseFrameIndex + 1) % 2
                    refreshBleAdvertisement()
                }
            }
        }
    }

    /**
     * Builds a 2-frame connectionless ScanResponse ServiceData payload (strictly <= 26 bytes)
     * so nearby scanners receive the full Wi-Fi SSID, Password, 4-byte IPv4, and 6-digit PIN
     * directly inside ScanCallback.onScanResult() in ~1.1s WITHOUT needing a GATT connection!
     */
    private fun buildConnectionlessWifiScanResponseBytes(): ByteArray? {
        if (currentWifiBridgePayload.isEmpty() || bridgeSsid.isBlank()) return null
        val hashByte = (wifiBridgeHash and 0xFF).toByte()
        return if (scanResponseFrameIndex % 2 == 0) {
            // Frame 0 (0xB0): [0xB0, hashByte, ip0, ip1, ip2, ip3, ...ssidBytes (max 20B)]
            val ipParts = bridgeIp.split(".").mapNotNull { it.toIntOrNull() }
            val ip0 = (ipParts.getOrElse(0) { 192 } and 0xFF).toByte()
            val ip1 = (ipParts.getOrElse(1) { 168 } and 0xFF).toByte()
            val ip2 = (ipParts.getOrElse(2) { 43 } and 0xFF).toByte()
            val ip3 = (ipParts.getOrElse(3) { 1 } and 0xFF).toByte()
            val ssidBytes = bridgeSsid.toByteArray(StandardCharsets.UTF_8)
            val len = minOf(ssidBytes.size, 20)
            val out = ByteArray(6 + len)
            out[0] = 0xB0.toByte()
            out[1] = hashByte
            out[2] = ip0
            out[3] = ip1
            out[4] = ip2
            out[5] = ip3
            System.arraycopy(ssidBytes, 0, out, 6, len)
            out
        } else {
            // Frame 1 (0xB1): [0xB1, hashByte, pin0..pin5 (6B), ...pwdBytes (max 18B)]
            val pinFixed = bridgePin.take(6).padEnd(6, ' ')
            val pinBytes = pinFixed.toByteArray(StandardCharsets.US_ASCII)
            val pwdBytes = bridgePwd.toByteArray(StandardCharsets.UTF_8)
            val len = minOf(pwdBytes.size, 18)
            val out = ByteArray(8 + len)
            out[0] = 0xB1.toByte()
            out[1] = hashByte
            System.arraycopy(pinBytes, 0, out, 2, 6)
            System.arraycopy(pwdBytes, 0, out, 8, len)
            out
        }
    }

    init {
        scope.launch {
            for (rawPayload in broadcastQueue) {
                val adapter = bluetoothAdapter
                val adv = advertiser
                if (adapter?.isEnabled == true && adv != null) {
                    startGattServer()
                    // Strip heavy ECDSA signature & publicKey from BLE GATT packets so they stay <220B (never truncated by 511B ATT Read limit)
                    val payload = try {
                        val obj = org.json.JSONObject(rawPayload)
                        var innerStr = obj.optString("payload", "")
                        if (innerStr.startsWith("GZ:")) {
                            innerStr = NetworkUtils.decompressPayload(innerStr)
                        }
                        if (innerStr.contains("\"sys_handshake\"")) {
                            val innerObj = org.json.JSONObject(innerStr)
                            val ssid = innerObj.optString("ssid", "")
                            val pwd = innerObj.optString("pwd", "")
                            val ip = innerObj.optString("ip", "192.168.49.1")
                            val roomPin = innerObj.optString("roomPin", "")
                            if (ssid.isNotEmpty() || roomPin.isNotEmpty()) {
                                updateWifiBridgeCredentials(ssid, pwd, ip, roomPin)
                            }
                            continue
                        }
                        obj.remove("signature")
                        obj.remove("publicKey")
                        obj.toString()
                    } catch (e: Exception) {
                        rawPayload
                    }

                    // Standard BLE Chat / Mesh Packet
                    val payloadBytes = payload.toByteArray(StandardCharsets.UTF_8)
                    currentChatPayload = payloadBytes
                    chatSequenceNumber = (chatSequenceNumber + 1) and 0xFFFF
                    if (chatSequenceNumber == 0) chatSequenceNumber = 1

                    while (outboundChatQueue.size >= 5) {
                        outboundChatQueue.poll()
                    }
                    outboundChatQueue.offer(payloadBytes)

                    // Push immediately in 20-byte BitChat chunks to any already-connected APK subscribers
                    notifyApkSubscribersIn20ByteChunks(payloadBytes)

                    // Update tiny 6-byte ServiceData beacon so nearby scanners immediately pull the new message
                    refreshBleAdvertisement()
                    delay(1200)
                }
            }
        }
    }

    /**
     * Builds the compact 6-byte ServiceData beacon that fits effortlessly inside the 31-byte
     * legacy BLE advertisement ceiling on Android 10 through Android 16:
     *   Byte 0: 0xBC (BitChat magic byte)
     *   Byte 1: chatSequenceNumber High
     *   Byte 2: chatSequenceNumber Low
     *   Byte 3: flags (bit 0 = hasWifiOr5GBridge, bit 1 = emergencyMode)
     *   Byte 4: wifiBridgeHash High
     *   Byte 5: wifiBridgeHash Low
     */
    private fun buildCompactBeaconBytes(): ByteArray {
        val hasWifi = currentWifiBridgePayload.isNotEmpty()
        val flags = (if (hasWifi) 0x01 else 0x00) or (if (emergencyMode) 0x02 else 0x00)
        val wHash = if (hasWifi) wifiBridgeHash else 0
        return byteArrayOf(
            0xBC.toByte(),
            ((chatSequenceNumber shr 8) and 0xFF).toByte(),
            (chatSequenceNumber and 0xFF).toByte(),
            flags.toByte(),
            ((wHash shr 8) and 0xFF).toByte(),
            (wHash and 0xFF).toByte()
        )
    }

    private fun refreshBleAdvertisement() {
        val adapter = bluetoothAdapter ?: return
        val adv = advertiser ?: return
        if (!adapter.isEnabled) return

        val beaconBytes = buildCompactBeaconBytes()
        val txPower = if (emergencyMode) AdvertiseSettings.ADVERTISE_TX_POWER_HIGH else AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM
        val advMode = if (emergencyMode) AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY else AdvertiseSettings.ADVERTISE_MODE_BALANCED

        // Total size: 3 (flags) + 4 (16-bit service UUID) + 10 (service data with 6-byte payload) = 17 bytes!
        // Strictly <= 31 bytes so Android 12-16 never fails with DATA_TOO_LARGE.
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(PARCEL_UUID)
            .addServiceData(PARCEL_UUID, beaconBytes)
            .build()

        val wifiScanRespBytes = buildConnectionlessWifiScanResponseBytes()
        val scanResponse = if (wifiScanRespBytes != null) {
            AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .setIncludeTxPowerLevel(false)
                .addServiceData(WIFI_BEACON_PARCEL_UUID, wifiScanRespBytes)
                .build()
        } else null

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(advMode)
            .setConnectable(true)
            .setTimeout(0) // Continuous low-power beacon while active so nearby peers always see the room
            .setTxPowerLevel(txPower)
            .build()

        try {
            adv.stopAdvertising(advertiseCallback)
            if (scanResponse != null) {
                adv.startAdvertising(settings, data, scanResponse, advertiseCallback)
            } else {
                adv.startAdvertising(settings, data, advertiseCallback)
            }
            isAdvertising = true
        } catch (e: Exception) {
            Log.e("BleMeshManager", "Failed to start compact BLE advertising", e)
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            if (adapter.isLeCodedPhySupported && adapter.isLeExtendedAdvertisingSupported) {
                try {
                    val params = AdvertisingSetParameters.Builder()
                        .setLegacyMode(false)
                        .setConnectable(true)
                        .setInterval(AdvertisingSetParameters.INTERVAL_MEDIUM)
                        .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)
                        .setPrimaryPhy(BluetoothDevice.PHY_LE_CODED)
                        .setSecondaryPhy(BluetoothDevice.PHY_LE_CODED)
                        .build()

                    if (currentAdvertisingSet != null) {
                        adv.stopAdvertisingSet(advertiseSetCallback as AdvertisingSetCallback)
                    }
                    adv.startAdvertisingSet(params, data, null, null, null, advertiseSetCallback as AdvertisingSetCallback)
                } catch (e: Exception) {}
            }
        }
    }

    // BitChat-grade binary chunk assembly buffers
    private val binaryChunkAssembly = ConcurrentHashMap<String, ConcurrentHashMap<Int, ByteArray>>()
    private val binaryChunkExpectation = ConcurrentHashMap<String, Int>()
    private val binaryChunkTimestamps = ConcurrentHashMap<String, Long>()

    private fun handleBinaryChunkFrame(framed: BlePacketFramer.FramedChunk) {
        val groupId = framed.groupId
        val total = framed.totalChunks
        val index = framed.chunkIndex

        val chunkMap = binaryChunkAssembly.getOrPut(groupId) { ConcurrentHashMap() }
        chunkMap[index] = framed.payload
        binaryChunkExpectation[groupId] = total
        binaryChunkTimestamps[groupId] = System.currentTimeMillis()

        if (chunkMap.size == total) {
            val totalBytes = (0 until total).sumOf { chunkMap[it]?.size ?: 0 }
            val assembled = ByteBuffer.allocate(totalBytes)
            for (i in 0 until total) {
                chunkMap[i]?.let { assembled.put(it) }
            }
            binaryChunkAssembly.remove(groupId)
            binaryChunkExpectation.remove(groupId)
            binaryChunkTimestamps.remove(groupId)

            val fullJson = String(assembled.array(), StandardCharsets.UTF_8)
            emitDeduplicatedPacket(fullJson)
        }
        cleanStaleChunks()
    }

    private fun emitDeduplicatedPacket(json: String) {
        if (json.isBlank()) return
        // Always allow Wi-Fi handshakes through so UI can display popup if not connected
        if (!json.contains("\"type\":\"handshake\"")) {
            val hash = json.hashCode()
            synchronized(seenBlePacketHashes) {
                if (!seenBlePacketHashes.add(hash)) {
                    return // Already processed this exact BLE packet
                }
                if (seenBlePacketHashes.size > 300) {
                    val first = seenBlePacketHashes.iterator().next()
                    seenBlePacketHashes.remove(first)
                }
            }
        }
        _incomingPackets.tryEmit(json)
    }

    private fun cleanStaleChunks() {
        val now = System.currentTimeMillis()
        val it = binaryChunkTimestamps.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (now - entry.value > 15_000L) {
                binaryChunkAssembly.remove(entry.key)
                binaryChunkExpectation.remove(entry.key)
                it.remove()
            }
        }
    }

    // GATT Connection Governor (max 3 concurrent outbound connections)
    private val MAX_CONCURRENT_GATT = 3
    private val gattGovernorSemaphore = java.util.concurrent.Semaphore(MAX_CONCURRENT_GATT, true)
    private val activeGattCount = java.util.concurrent.atomic.AtomicInteger(0)
    private val pendingGattQueue = ConcurrentLinkedQueue<BluetoothDevice>()
    private val gattWatchdogs = ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    private val recentDevices = ConcurrentHashMap<String, Long>()

    private fun releaseGattSlot(deviceAddress: String) {
        gattWatchdogs.remove(deviceAddress)?.cancel()
        activeGattCount.decrementAndGet()
        try {
            gattGovernorSemaphore.release()
        } catch (e: Exception) {}

        val nextDevice = pendingGattQueue.poll()
        if (nextDevice != null) {
            scope.launch {
                connectAndSyncPeer(nextDevice, readWifi = true, readChat = true)
            }
        }
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                webBleSubscribed.remove(device.address)
                webBleReassembly.remove(device.address)
                apkBleSubscribed.remove(device.address)
                apkChunkReassembly.remove(device.address)
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (characteristic.uuid == MESH_CHAR_UUID) {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
                }
                if (value != null && value.isNotEmpty()) {
                    // Check if this is a 20-byte BitChat chunk (0x02 header)
                    if (value.size >= 5 && value[0] == 0x02.toByte()) {
                        handleApk20ByteChunk(device.address, value)
                    } else {
                        val framed = BlePacketFramer.decodeChunk(value)
                        if (framed != null) {
                            handleBinaryChunkFrame(framed)
                        } else {
                            val payloadString = String(value, StandardCharsets.UTF_8)
                            handleGlobalReceivedData(payloadString.toByteArray(StandardCharsets.UTF_8))
                        }
                    }
                }
            } else if (characteristic.uuid == MESH_WEB_CHAR_UUID) {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
                }
                if (value != null && value.size >= 5) {
                    handleWebBleChunk(device.address, value)
                }
            } else {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null)
                }
            }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic
        ) {
            when (characteristic.uuid) {
                MESH_WIFI_BRIDGE_CHAR_UUID -> {
                    val payload = currentWifiBridgePayload
                    val value = if (offset in 0 until payload.size) {
                        val length = kotlin.math.min(payload.size - offset, 500)
                        payload.copyOfRange(offset, offset + length)
                    } else {
                        ByteArray(0)
                    }
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
                }
                MESH_CHAR_UUID -> {
                    val payload = if (currentChatPayload.isNotEmpty()) currentChatPayload else currentWifiBridgePayload
                    val value = if (offset in 0 until payload.size) {
                        val length = kotlin.math.min(payload.size - offset, 500)
                        payload.copyOfRange(offset, offset + length)
                    } else {
                        ByteArray(0)
                    }
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
                }
                else -> {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null)
                }
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (descriptor.uuid == CCCD_UUID) {
                val enabled = value != null && value.size >= 2 && value[0] == 0x01.toByte()
                if (descriptor.characteristic?.uuid == MESH_WEB_CHAR_UUID) {
                    if (enabled) webBleSubscribed.add(device.address)
                    else webBleSubscribed.remove(device.address)
                } else if (descriptor.characteristic?.uuid == MESH_CHAR_UUID) {
                    if (enabled) apkBleSubscribed.add(device.address)
                    else apkBleSubscribed.remove(device.address)
                }
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
                }
            } else {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null)
                }
            }
        }
    }

    // Reassemble 20-byte BitChat chunks (0x02 header) from native APK peers
    private fun handleApk20ByteChunk(deviceAddress: String, chunk: ByteArray) {
        try {
            if (chunk[0] != 0x02.toByte()) return
            val msgId = ((chunk[1].toInt() and 0xFF) shl 8) or (chunk[2].toInt() and 0xFF)
            val seq = chunk[3].toInt() and 0xFF
            val total = chunk[4].toInt() and 0xFF
            if (total < 1 || total > 120 || seq >= total) return
            val payload = chunk.copyOfRange(5, chunk.size)
            val devMap = apkChunkReassembly.getOrPut(deviceAddress) { mutableMapOf() }
            val now = System.currentTimeMillis()
            val staleKeys = devMap.entries.filter { now - it.value.lastSeen > 20_000 }.map { it.key }
            for (k in staleKeys) devMap.remove(k)
            val msg = devMap.getOrPut(msgId) { WebBleChunks(total, arrayOfNulls(total), now) }
            if (msg.total != total) return
            msg.chunks[seq] = payload
            msg.lastSeen = now
            if (msg.chunks.all { it != null }) {
                devMap.remove(msgId)
                val fullBytes = msg.chunks.filterNotNull().flatMap { it.asList() }.toByteArray()
                handleGlobalReceivedData(fullBytes)
            }
        } catch (e: Exception) {
            Log.e("BleMeshManager", "APK 20-byte chunk reassembly failed", e)
        }
    }

    private fun notifyApkSubscribersIn20ByteChunks(payloadBytes: ByteArray) {
        val subscribers = apkBleSubscribed.toList()
        if (subscribers.isEmpty() || payloadBytes.isEmpty()) return
        try {
            val total = (payloadBytes.size + 14) / 15
            if (total < 1 || total > 120) return
            val msgId = (System.currentTimeMillis() % 65536).toInt()
            val meshChar = gattServer?.getService(MESH_SERVICE_UUID)?.getCharacteristic(MESH_CHAR_UUID) ?: return
            for (i in 0 until total) {
                val start = i * 15
                val end = minOf(start + 15, payloadBytes.size)
                val chunk = ByteArray(5 + (end - start))
                chunk[0] = 0x02
                chunk[1] = (msgId shr 8).toByte()
                chunk[2] = (msgId and 0xFF).toByte()
                chunk[3] = i.toByte()
                chunk[4] = total.toByte()
                System.arraycopy(payloadBytes, start, chunk, 5, end - start)
                synchronized(meshChar) {
                    for (address in subscribers) {
                        try {
                            val device = bluetoothAdapter?.getRemoteDevice(address) ?: continue
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                gattServer?.notifyCharacteristicChanged(device, meshChar, false, chunk)
                            } else {
                                @Suppress("DEPRECATION")
                                meshChar.value = chunk
                                @Suppress("DEPRECATION")
                                gattServer?.notifyCharacteristicChanged(device, meshChar, false)
                            }
                        } catch (e: Exception) {}
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("BleMeshManager", "notifyApkSubscribersIn20ByteChunks error", e)
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val now = System.currentTimeMillis()
            notifyPeerActivity()

            val rssi = result.rssi
            _activeNodes.update { nodes ->
                val existing = nodes.find { it.id == device.address }
                if (existing != null) {
                    nodes.map { if (it.id == device.address) it.copy(signalStrength = rssi) else it }
                } else {
                    val name = device.name ?: "BLE Mesh Peer"
                    nodes + MeshNode(device.address, name, rssi)
                }
            }

            // 0. Connectionless ACAP v1 Extended Advertising frame (zero GATT handshake, Coded PHY S=8 ready)
            val acapFrameBytes = result.scanRecord?.getServiceData(ACAP_ADV_PARCEL_UUID)
            if (acapFrameBytes != null && acapFrameBytes.isNotEmpty()) {
                val tier = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
                    result.primaryPhy == BluetoothDevice.PHY_LE_CODED) {
                    com.aetherweb.app.acap.RadioTier.BLE_CODED_PHY
                } else {
                    com.aetherweb.app.acap.RadioTier.BLE_LEGACY
                }
                onConnectionlessAcapFrameReceived(device.address, acapFrameBytes, tier, rssi)
            }

            // 1. Inspect connectionless ScanResponse Wi-Fi Credential frames (0xB0 = SSID+IP, 0xB1 = Password+PIN)
            // Zero GATT connection needed — resolves Wi-Fi credentials in ~1.1s on 100% of active scanners!
            val wifiScanFrame = result.scanRecord?.getServiceData(WIFI_BEACON_PARCEL_UUID)
            if (wifiScanFrame != null && wifiScanFrame.size >= 6) {
                val frameType = wifiScanFrame[0]
                val hashByte = wifiScanFrame[1].toInt() and 0xFF
                val parts = peerConnectionlessWifiCache.getOrPut(device.address) { ConnectionlessWifiParts() }
                if (parts.hashByte != hashByte) {
                    parts.hashByte = hashByte
                    parts.ssid = null
                    parts.ip = null
                    parts.pwd = null
                    parts.pin = null
                }
                if (frameType == 0xB0.toByte()) {
                    val ipStr = "${wifiScanFrame[2].toInt() and 0xFF}.${wifiScanFrame[3].toInt() and 0xFF}.${wifiScanFrame[4].toInt() and 0xFF}.${wifiScanFrame[5].toInt() and 0xFF}"
                    val ssidStr = String(wifiScanFrame, 6, wifiScanFrame.size - 6, StandardCharsets.UTF_8).trim()
                    if (ssidStr.isNotEmpty()) {
                        parts.ip = ipStr
                        parts.ssid = ssidStr
                    }
                } else if (frameType == 0xB1.toByte() && wifiScanFrame.size >= 8) {
                    val pinStr = String(wifiScanFrame, 2, 6, StandardCharsets.US_ASCII).trim()
                    val pwdStr = String(wifiScanFrame, 8, wifiScanFrame.size - 8, StandardCharsets.UTF_8).trim()
                    parts.pin = pinStr
                    parts.pwd = pwdStr
                }
                val resolvedSsid = parts.ssid
                val resolvedPwd = parts.pwd
                if (!resolvedSsid.isNullOrBlank() && resolvedPwd != null && parts.lastEmittedHash != hashByte) {
                    parts.lastEmittedHash = hashByte
                    val hsJson = org.json.JSONObject().apply {
                        put("type", "handshake")
                        put("ssid", resolvedSsid)
                        put("pwd", resolvedPwd)
                        put("ip", parts.ip ?: "192.168.43.1")
                        if (!parts.pin.isNullOrBlank()) {
                            put("roomPin", parts.pin)
                        }
                    }.toString()
                    Log.i("BleMeshManager", "Zero-GATT Connectionless Wi-Fi Handshake assembled from ${device.address}: SSID=$resolvedSsid, IP=${parts.ip}")
                    emitDeduplicatedPacket(hsJson)
                }
            }

            // 2. Inspect 6-byte BitChat ServiceData beacon if present
            val serviceData = result.scanRecord?.getServiceData(PARCEL_UUID)
            if (serviceData != null && serviceData.isNotEmpty()) {
                if (serviceData.size == 6 && serviceData[0] == 0xBC.toByte()) {
                    val remoteChatSeq = ((serviceData[1].toInt() and 0xFF) shl 8) or (serviceData[2].toInt() and 0xFF)
                    val flags = serviceData[3].toInt() and 0xFF
                    val hasWifiBridge = (flags and 0x01) != 0
                    val remoteWifiHash = ((serviceData[4].toInt() and 0xFF) shl 8) or (serviceData[5].toInt() and 0xFF)

                    val prev = peerBeaconStates[device.address]
                    val uiVal = MeshNetworkManager.uiState.value
                    val alreadyGotViaScanResp = peerConnectionlessWifiCache[device.address]?.lastEmittedHash == (remoteWifiHash and 0xFF)
                    val needWifiRead = hasWifiBridge && !alreadyGotViaScanResp &&
                        (prev == null || prev.lastWifiHash != remoteWifiHash || (uiVal.discoveredHostSsid == null && uiVal.discoveredRoomPin == null))
                    val needChatRead = prev == null || prev.lastChatSeq != remoteChatSeq
                    val lastPushedSeq = lastPushedSeqPerPeer[device.address] ?: 0
                    val hasOutboundToPush = currentChatPayload.isNotEmpty() && lastPushedSeq != chatSequenceNumber

                    if (needWifiRead || needChatRead || hasOutboundToPush) {
                        val minGap = if (needWifiRead || needChatRead) 1500L else 2800L
                        if (now - (recentDevices[device.address] ?: 0L) >= minGap) {
                            recentDevices[device.address] = now
                            connectAndSyncPeer(
                                device = device,
                                readWifi = needWifiRead,
                                readChat = needChatRead,
                                expectedChatSeq = remoteChatSeq,
                                expectedWifiHash = remoteWifiHash
                            )
                        }
                    }
                    return
                } else {
                    // Direct connectionless service data frame
                    handleGlobalReceivedData(serviceData)
                    return
                }
            }

            // Fallback for peers advertising without 6-byte beacon
            val readCooldown = if (currentDutyCycle == BleDutyCycle.HIGH_ACTIVITY) 3500L else 7000L
            if (!recentDevices.containsKey(device.address) || (now - recentDevices[device.address]!! > readCooldown)) {
                recentDevices[device.address] = now
                connectAndSyncPeer(device, readWifi = true, readChat = true)
            }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>?) {
            results?.forEach { onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e("BleMeshManager", "BLE Scan failed with errorCode: $errorCode")
            isScanning = false
            scope.launch {
                delay(1200L)
                if (shouldScan) {
                    startSingleScanSession()
                }
            }
        }
    }

    private val lastPushedSeqPerPeer = ConcurrentHashMap<String, Int>()

    private fun sliceInto20ByteBitChatChunks(payloadBytes: ByteArray, msgId: Int): List<ByteArray> {
        if (payloadBytes.isEmpty()) return emptyList()
        val total = ((payloadBytes.size + 14) / 15).coerceAtMost(120)
        val list = ArrayList<ByteArray>(total)
        for (i in 0 until total) {
            val start = i * 15
            val end = minOf(start + 15, payloadBytes.size)
            val chunk = ByteArray(5 + (end - start))
            chunk[0] = 0x02
            chunk[1] = ((msgId shr 8) and 0xFF).toByte()
            chunk[2] = (msgId and 0xFF).toByte()
            chunk[3] = i.toByte()
            chunk[4] = total.toByte()
            System.arraycopy(payloadBytes, start, chunk, 5, end - start)
            list.add(chunk)
        }
        return list
    }

    fun handleGlobalReceivedData(data: ByteArray?) {
        if (data == null || data.isEmpty()) return

        val framed = BlePacketFramer.decodeChunk(data)
        if (framed != null) {
            handleBinaryChunkFrame(framed)
            return
        }

        val payloadString = String(data, StandardCharsets.UTF_8).trim()
        if (payloadString.isEmpty()) return

        if (payloadString.startsWith("S:")) {
            val rawSsid = payloadString.substring(2)
            if (rawSsid.startsWith("PRIVATE|")) {
                lastHandshakeSsid = rawSsid.substring(8)
                lastHandshakePwd = "PRIVATE"
            } else {
                lastHandshakeSsid = rawSsid
            }
        } else if (payloadString.startsWith("P:")) {
            lastHandshakePwd = payloadString.substring(2)
        } else if (payloadString.startsWith("I:")) {
            lastHandshakeIp = payloadString.substring(2)
            if (lastHandshakeSsid != null && lastHandshakePwd != null) {
                try {
                    val hsJson = org.json.JSONObject()
                    hsJson.put("type", "handshake")
                    hsJson.put("ssid", lastHandshakeSsid)
                    hsJson.put("pwd", lastHandshakePwd)
                    hsJson.put("ip", lastHandshakeIp)
                    emitDeduplicatedPacket(hsJson.toString())
                } catch (e: Exception) {}
            }
        } else {
            emitDeduplicatedPacket(payloadString)
        }
    }

    /**
     * Connects to a discovered BLE peer, reads the dedicated Wi-Fi Bridge characteristic
     * (if available), reads the latest BLE Chat characteristic (committing beacon state
     * ONLY after GATT_SUCCESS), and pushes any queued outbound BLE chat message in 20-byte
     * BitChat chunks so even 23-byte MTU devices exchange messages 100% reliably.
     */
    private fun connectAndSyncPeer(
        device: BluetoothDevice,
        readWifi: Boolean,
        readChat: Boolean,
        expectedChatSeq: Int = -1,
        expectedWifiHash: Int = -1
    ) {
        if (!gattGovernorSemaphore.tryAcquire()) {
            if (pendingGattQueue.size < 10 && !pendingGattQueue.contains(device)) {
                pendingGattQueue.offer(device)
            }
            return
        }

        val localSeqSnapshot = chatSequenceNumber
        val shouldPushOutbound = currentChatPayload.isNotEmpty() &&
            (lastPushedSeqPerPeer[device.address] ?: 0) != localSeqSnapshot
        val outboundChunks: List<ByteArray> = if (shouldPushOutbound) {
            sliceInto20ByteBitChatChunks(currentChatPayload, localSeqSnapshot)
        } else {
            emptyList()
        }

        activeGattCount.incrementAndGet()
        var activeGattRef: BluetoothGatt? = null
        val watchdog = scope.launch {
            delay(5000L)
            try {
                activeGattRef?.disconnect()
                activeGattRef?.close()
            } catch (e: Exception) {}
            releaseGattSlot(device.address)
        }
        gattWatchdogs[device.address] = watchdog

        val gattCallback = object : BluetoothGattCallback() {
            private var isSlotReleased = false
            private var didReadWifi = !readWifi
            private var didReadChat = !readChat
            private var writeChunkIndex = 0

            private fun safeClose(gatt: BluetoothGatt) {
                if (!isSlotReleased) {
                    isSlotReleased = true
                    try { gatt.disconnect() } catch (e: Exception) {}
                    try { gatt.close() } catch (e: Exception) {}
                    releaseGattSlot(device.address)
                }
            }

            private fun commitPeerBeaconSuccess(wifiSucceeded: Boolean, chatSucceeded: Boolean) {
                val prev = peerBeaconStates[device.address]
                val newChatSeq = if (chatSucceeded && expectedChatSeq >= 0) expectedChatSeq else (prev?.lastChatSeq ?: 0)
                val newWifiHash = if (wifiSucceeded && expectedWifiHash >= 0) expectedWifiHash else (prev?.lastWifiHash ?: 0)
                peerBeaconStates[device.address] = PeerBeaconState(
                    lastChatSeq = newChatSeq,
                    lastWifiHash = newWifiHash,
                    lastReadTimestamp = System.currentTimeMillis()
                )
            }

            @Suppress("DEPRECATION")
            private fun performNextStep(gatt: BluetoothGatt) {
                val service = gatt.getService(MESH_SERVICE_UUID)
                if (service == null) {
                    safeClose(gatt)
                    return
                }
                if (!didReadWifi) {
                    didReadWifi = true
                    val wifiChar = service.getCharacteristic(MESH_WIFI_BRIDGE_CHAR_UUID)
                    if (wifiChar != null && gatt.readCharacteristic(wifiChar)) {
                        return
                    }
                }
                if (!didReadChat) {
                    didReadChat = true
                    val chatChar = service.getCharacteristic(MESH_CHAR_UUID)
                    if (chatChar != null && gatt.readCharacteristic(chatChar)) {
                        return
                    }
                }
                if (writeChunkIndex < outboundChunks.size) {
                    val chatChar = service.getCharacteristic(MESH_CHAR_UUID)
                    if (chatChar != null) {
                        val chunk = outboundChunks[writeChunkIndex]
                        writeChunkIndex++
                        val writeStarted = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            gatt.writeCharacteristic(
                                chatChar,
                                chunk,
                                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                            ) == BluetoothStatusCodes.SUCCESS
                        } else {
                            chatChar.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                            chatChar.value = chunk
                            gatt.writeCharacteristic(chatChar)
                        }
                        if (writeStarted) {
                            if (writeChunkIndex >= outboundChunks.size) {
                                lastPushedSeqPerPeer[device.address] = localSeqSnapshot
                            }
                            return
                        }
                    }
                }
                safeClose(gatt)
            }

            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    safeClose(gatt)
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    try {
                        gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                    } catch (e: Exception) {}
                    val mtuRequested = try { gatt.requestMtu(512) } catch (e: Exception) { false }
                    if (!mtuRequested) {
                        gatt.discoverServices()
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    safeClose(gatt)
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                super.onMtuChanged(gatt, mtu, status)
                gatt.discoverServices()
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    performNextStep(gatt)
                } else {
                    safeClose(gatt)
                }
            }

            @Suppress("DEPRECATION")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int
            ) {
                if (status == BluetoothGatt.GATT_SUCCESS && value.isNotEmpty()) {
                    commitPeerBeaconSuccess(
                        wifiSucceeded = characteristic.uuid == MESH_WIFI_BRIDGE_CHAR_UUID,
                        chatSucceeded = characteristic.uuid == MESH_CHAR_UUID
                    )
                    handleGlobalReceivedData(value)
                }
                performNextStep(gatt)
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    @Suppress("DEPRECATION")
                    val bytes = characteristic.value
                    if (bytes != null && bytes.isNotEmpty()) {
                        commitPeerBeaconSuccess(
                            wifiSucceeded = characteristic.uuid == MESH_WIFI_BRIDGE_CHAR_UUID,
                            chatSucceeded = characteristic.uuid == MESH_CHAR_UUID
                        )
                        handleGlobalReceivedData(bytes)
                    }
                }
                performNextStep(gatt)
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                performNextStep(gatt)
            }
        }

        // Always initiate connectGatt on Main Looper to avoid OEM (Samsung/Xiaomi/Vivo) GATT 133 thread-affinity drops
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                activeGattRef = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                    device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
                } else {
                    device.connectGatt(context, false, gattCallback)
                }
            } catch (e: Exception) {
                releaseGattSlot(device.address)
            }
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            isAdvertising = true
            DiagnosticLogger.log("BLE", "Advertising", "Compact BitChat beacon active", EventStatus.SUCCESS)
        }
        override fun onStartFailure(errorCode: Int) {
            Log.e("BleMeshManager", "Advertising failed: $errorCode")
            isAdvertising = false
            DiagnosticLogger.log("BLE", "Advertising", "Failed with code: $errorCode", EventStatus.ERROR)
        }
    }

    @Volatile
    private var lastScanStartTimestampMs: Long = 0L

    fun startScanning() {
        if (bluetoothAdapter?.isEnabled == true && scanner != null) {
            shouldScan = true
            startGattServer()
            refreshBleAdvertisement()
            if (dutyCycleJob?.isActive == true) return

            dutyCycleJob = scope.launch {
                while (shouldScan && isActive) {
                    val mode = when {
                        emergencyMode -> BleDutyCycle.CONTINUOUS
                        System.currentTimeMillis() - lastPeerActivityTime < 30000 -> BleDutyCycle.HIGH_ACTIVITY
                        currentDutyCycle == BleDutyCycle.ECO_SAVER -> BleDutyCycle.ECO_SAVER
                        else -> currentDutyCycle
                    }

                    startSingleScanSession()

                    if (mode == BleDutyCycle.CONTINUOUS) {
                        while (shouldScan && emergencyMode && isActive) {
                            delay(1000)
                        }
                    } else {
                        delay(mode.scanWindowMs)
                        if (!shouldScan || !isActive) break
                        stopSingleScanSession()
                        delay(mode.scanRestMs)
                    }
                }
                stopSingleScanSession()
            }
        }
    }

    private fun startSingleScanSession() {
        val btAdapter = bluetoothAdapter
        val sc = scanner
        if (btAdapter?.isEnabled == true && !isScanning && sc != null) {
            val now = System.currentTimeMillis()
            // Guard against Android 7+ 5-scans-per-30-seconds kernel throttle
            if (now - lastScanStartTimestampMs < 6500L) return
            lastScanStartTimestampMs = now

            val legacyFilter = ScanFilter.Builder()
                .setServiceUuid(PARCEL_UUID)
                .build()
            val acapFilter = ScanFilter.Builder()
                .setServiceUuid(ACAP_ADV_PARCEL_UUID)
                .build()
            val isActiveWindow = emergencyMode ||
                currentDutyCycle == BleDutyCycle.HIGH_ACTIVITY ||
                (now - lastPeerActivityTime < 45_000L)
            val settingsBuilder = ScanSettings.Builder()
                .setScanMode(if (isActiveWindow) ScanSettings.SCAN_MODE_LOW_LATENCY else ScanSettings.SCAN_MODE_BALANCED)

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                settingsBuilder.setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
                settingsBuilder.setNumOfMatches(ScanSettings.MATCH_NUM_MAX_ADVERTISEMENT)
                settingsBuilder.setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                val useLongRange = emergencyMode || longRangeMode
                settingsBuilder.setLegacy(!useLongRange)
                settingsBuilder.setPhy(if (useLongRange) ScanSettings.PHY_LE_ALL_SUPPORTED else BluetoothDevice.PHY_LE_1M)
                com.aetherweb.app.acap.AcapEngine.setCodedPhySupported(
                    btAdapter.isLeCodedPhySupported && btAdapter.isLeExtendedAdvertisingSupported
                )
            }
            try {
                sc.startScan(listOf(legacyFilter, acapFilter), settingsBuilder.build(), scanCallback)
                isScanning = true
            } catch (e: Exception) {
                Log.e("BleMeshManager", "Failed to start single scan session", e)
            }
        }
    }

    private fun buildWakePendingIntent(): android.app.PendingIntent {
        val intent = android.content.Intent(BlePendingIntentReceiver.ACTION_BLE_WAKE_MATCH).apply {
            setClass(context, BlePendingIntentReceiver::class.java)
        }
        val flags = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
        } else {
            android.app.PendingIntent.FLAG_UPDATE_CURRENT
        }
        return android.app.PendingIntent.getBroadcast(context, 4201, intent, flags)
    }

    /**
     * Zero-CPU hardware-offloaded background listening (Doze-safe, ~2-4%/day target vs 15-40%/day).
     */
    fun startHardwareOffloadSleepScan() {
        val sc = scanner ?: return
        if (bluetoothAdapter?.isEnabled != true) return
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return
        try {
            stopSingleScanSession()
            val filters = listOf(
                ScanFilter.Builder().setServiceUuid(PARCEL_UUID).build(),
                ScanFilter.Builder().setServiceUuid(ACAP_ADV_PARCEL_UUID).build()
            )
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_FIRST_MATCH)
                .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
                .setLegacy(false)
                .setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
                .build()
            sc.startScan(filters, settings, buildWakePendingIntent())
            Log.i("BleMeshManager", "Hardware-offloaded PendingIntent BLE sleep scan armed")
        } catch (e: Exception) {
            Log.w("BleMeshManager", "Hardware-offload sleep scan unavailable: ${e.message}")
        }
    }

    fun stopHardwareOffloadSleepScan() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return
        try {
            scanner?.stopScan(buildWakePendingIntent())
        } catch (_: Exception) {}
    }

    /**
     * Triggered by BlePendingIntentReceiver when a real AirChat packet wakes the radio.
     * Opens a short high-responsiveness burst window, then drops back to low-power sleep.
     */
    fun triggerBurstWindow(durationMs: Long = 12_000L) {
        notifyPeerActivity()
        if (!isScanning && bluetoothAdapter?.isEnabled == true) {
            startSingleScanSession()
            scope.launch {
                delay(durationMs)
                if (com.aetherweb.app.acap.AcapEngine.sleepOffloadEnabled.value &&
                    System.currentTimeMillis() - lastPeerActivityTime >= durationMs) {
                    stopSingleScanSession()
                    startHardwareOffloadSleepScan()
                }
            }
        }
    }

    /**
     * Handles incoming connectionless ACAP v1 Extended Advertising frames (Coded PHY S=8 or 1M ExtAdv).
     */
    fun onConnectionlessAcapFrameReceived(
        deviceAddress: String,
        wireBytes: ByteArray,
        tier: com.aetherweb.app.acap.RadioTier,
        rssiDbm: Int
    ) {
        com.aetherweb.app.acap.AcapEngine.recordExtendedAdvRx()
        com.aetherweb.app.acap.AcapEngine.recordNeighborSeen(
            nodeId = deviceAddress,
            radioTier = tier,
            rssiDbm = rssiDbm,
            delivered = true
        )
        // Phase H: Intercept 27-byte Crowd-Drop Beacon slices (`0xAC 0xB1`) for opportunistic bridge relay
        if (com.aetherweb.app.beacon.CrowdBeaconRuntime.isBeaconFrame(wireBytes)) {
            val recovered = com.aetherweb.app.beacon.CrowdBeaconRuntime.onWireFrameReceived(wireBytes)
            if (recovered != null) {
                Log.i("BleMeshManager", "Crowd-Drop Beacon reassembled ${recovered.size}B from $deviceAddress")
            }
            return
        }
        val decoded = com.aetherweb.app.acap.AcapCodec.decode(wireBytes, autoDecompress = true)
        if (decoded !is com.aetherweb.app.acap.AcapDecodeResult.Ok) return
        val pkt = decoded.packet
        com.aetherweb.app.acap.AcapEngine.trickleController.recordOverheard(pkt.msgId)
        com.aetherweb.app.acap.AcapEngine.syncTrickleMetrics()

        if (pkt.isFragmented) {
            val shard = com.aetherweb.app.acap.AcapShard.fromPayloadBytes(pkt.payload) ?: return
            val res = com.aetherweb.app.acap.AcapEngine.reassembler.accept(shard)
            if (res is com.aetherweb.app.acap.AcapFecFramer.Reassembler.Result.Complete) {
                if (pkt.type == com.aetherweb.app.acap.AcapMessageType.VOICE_BURST) {
                    val burst = com.aetherweb.app.acap.VoiceBurstFramer.VoiceBurstEnvelope.fromBytes(res.bytes)
                    if (burst != null) {
                        val isNew = com.aetherweb.app.acap.VoiceBurstPlayer.onVoiceBurstReceived(
                            envelope = burst,
                            healedByFec = res.healedByFec
                        )
                        Log.i("BleMeshManager", "Received ACAP Voice Burst id=${burst.burstId} new=$isNew (${burst.durationMs}ms, ${burst.encodedBytes.size}B, healedByFec=${res.healedByFec})")
                    }
                } else {
                    val opened = com.aetherweb.app.acap.AcapPrivacy.openOrUnpad(
                        payload = res.bytes,
                        isEncrypted = pkt.isEncrypted,
                        keyBytes32 = com.aetherweb.app.acap.AcapEngine.roomPrivacyKeyBytes
                    ) ?: return
                    emitDeduplicatedPacket(String(opened, StandardCharsets.UTF_8))
                }
            }
        } else {
            if (pkt.type != com.aetherweb.app.acap.AcapMessageType.VOICE_BURST) {
                val opened = com.aetherweb.app.acap.AcapPrivacy.openOrUnpad(
                    payload = pkt.payload,
                    isEncrypted = pkt.isEncrypted,
                    keyBytes32 = com.aetherweb.app.acap.AcapEngine.roomPrivacyKeyBytes
                ) ?: return
                emitDeduplicatedPacket(String(opened, StandardCharsets.UTF_8))
            }
        }
    }

    /**
     * Broadcasts a compact ACAP v1 binary frame over connectionless Extended Advertising
     * using BLE Coded PHY (S=8) when supported (up to ~240 bytes, zero GATT handshake!).
     */
    fun broadcastAcapExtendedFrame(wireBytes: ByteArray) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return
        val adapter = bluetoothAdapter ?: return
        val adv = advertiser ?: return
        if (!adapter.isEnabled || !adapter.isLeExtendedAdvertisingSupported) return
        if (wireBytes.isEmpty() || wireBytes.size > 220) return

        try {
            val useCoded = adapter.isLeCodedPhySupported
            val phy = if (useCoded) BluetoothDevice.PHY_LE_CODED else BluetoothDevice.PHY_LE_1M
            val params = AdvertisingSetParameters.Builder()
                .setLegacyMode(false)
                .setConnectable(false)
                .setInterval(AdvertisingSetParameters.INTERVAL_LOW)
                .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)
                .setPrimaryPhy(phy)
                .setSecondaryPhy(phy)
                .build()
            val extData = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .setIncludeTxPowerLevel(false)
                .addServiceUuid(ACAP_ADV_PARCEL_UUID)
                .addServiceData(ACAP_ADV_PARCEL_UUID, wireBytes)
                .build()
            acapAdvertisingSet?.let {
                try { adv.stopAdvertisingSet(acapAdvertiseSetCallback as AdvertisingSetCallback) } catch (_: Exception) {}
            }
            adv.startAdvertisingSet(params, extData, null, null, null, acapAdvertiseSetCallback as AdvertisingSetCallback)
            com.aetherweb.app.acap.AcapEngine.recordExtendedAdvTx()
        } catch (e: Exception) {
            Log.w("BleMeshManager", "Extended Advertising ACAP frame failed: ${e.message}")
        }
    }

    /**
     * Broadcasts sliced 27-byte Crowd-Drop Beacon frames over BLE Coded PHY / Extended Advertising.
     * Any passing AirChat device reassembles them (via dual XOR parity) and uploads to Hybrid Relay.
     */
    fun broadcastCrowdBeaconSlices(payload: ByteArray, capsuleKey: ByteArray, onSent: ((Int) -> Unit)? = null) {
        scope.launch {
            val slices = try {
                com.aetherweb.app.beacon.CrowdDropBeaconCodec.encodeCapsule(payload, capsuleKey)
            } catch (_: Exception) {
                onSent?.invoke(0)
                return@launch
            }
            var count = 0
            for (slice in slices) {
                broadcastAcapExtendedFrame(slice.encode())
                com.aetherweb.app.beacon.CrowdBeaconRuntime.recordTxSlice()
                count++
                kotlinx.coroutines.delay(140L)
            }
            onSent?.invoke(count)
        }
    }

    /**
     * Encodes an 8 kHz 16-bit mono PCM walkie-talkie burst using the active low-bitrate backend
     * (AMR-NB 4.75 kbps or future Codec2 1.3 kbps), slices it into XOR-FEC Extended Advertising
     * frames, and broadcasts them paced over BLE Coded PHY (S=8) with zero GATT handshake.
     */
    fun sendPttVoiceBurst(pcm8k16Bit: ByteArray, durationMs: Int, onResult: ((Int) -> Unit)? = null) {
        scope.launch {
            val backend = com.aetherweb.app.acap.VoiceBurstFramer.activeBackend
            val encoded = backend.encodePcm8k16Bit(pcm8k16Bit)
            if (encoded == null || encoded.isEmpty()) {
                Log.w("BleMeshManager", "Voice burst encode failed using ${backend.codecLabel}")
                onResult?.invoke(0)
                return@launch
            }
            val burstId = System.nanoTime() xor MeshNetworkManager.localNodeId.hashCode().toLong()
            val codecCode: Byte = if (backend == com.aetherweb.app.acap.Codec2PlaceholderBackend) 2 else 1
            val envelope = com.aetherweb.app.acap.VoiceBurstFramer.VoiceBurstEnvelope(
                burstId = burstId,
                codecCode = codecCode,
                durationMs = durationMs,
                encodedBytes = encoded
            )
            val senderTag = com.aetherweb.app.acap.AcapPrivacy.rotatingRoutingTag(MeshNetworkManager.localNodeId)
            val frames = com.aetherweb.app.acap.VoiceBurstFramer.packetizeForCodedPhy(envelope, senderTag = senderTag, ttl = 5)
            frames.forEach { wire ->
                broadcastAcapExtendedFrame(wire)
                delay(75L) // Pace Extended Advertising sets so PHY airtime never collides
            }
            Log.i("BleMeshManager", "Transmitted PTT Voice Burst id=$burstId (${frames.size} FEC frames, ${encoded.size}B ${backend.codecLabel})")
            onResult?.invoke(frames.size)
        }
    }

    private fun stopSingleScanSession() {
        val sc = scanner
        if (isScanning && sc != null) {
            try {
                sc.stopScan(scanCallback)
            } catch (e: Exception) {}
            isScanning = false
        }
    }

    private fun startGattServer() {
        if (gattServer == null && bluetoothManager != null && bluetoothAdapter?.isEnabled == true) {
            try {
                gattServer = bluetoothManager.openGattServer(context, gattServerCallback)
                if (gattServer == null) {
                    Log.w("BleMeshManager", "Fail to get GATT Server connection (null server returned)")
                    return
                }
                val service = BluetoothGattService(MESH_SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)

                // 1. BLE Chat Characteristic (Read + Write + Notify)
                val chatCharacteristic = BluetoothGattCharacteristic(
                    MESH_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_READ or
                        BluetoothGattCharacteristic.PROPERTY_WRITE or
                        BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                        BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                    BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE
                )
                val chatCccd = BluetoothGattDescriptor(
                    CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
                chatCharacteristic.addDescriptor(chatCccd)
                service.addCharacteristic(chatCharacteristic)

                // 2. Dedicated Wi-Fi Auto-Bridge Characteristic (Read)
                val wifiBridgeCharacteristic = BluetoothGattCharacteristic(
                    MESH_WIFI_BRIDGE_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ
                )
                service.addCharacteristic(wifiBridgeCharacteristic)

                // 3. Web-BLE Characteristic (Write + Notify)
                val webChar = BluetoothGattCharacteristic(
                    MESH_WEB_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                    BluetoothGattCharacteristic.PERMISSION_WRITE
                )
                val webCccd = BluetoothGattDescriptor(
                    CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
                webChar.addDescriptor(webCccd)
                service.addCharacteristic(webChar)

                webBleSubscribed.clear()
                webBleReassembly.clear()
                apkBleSubscribed.clear()
                apkChunkReassembly.clear()
                gattServer?.addService(service)
                Log.d("BleMeshManager", "Started BitChat GATT server with separate Chat & Wi-Fi Bridge characteristics")
            } catch (e: Exception) {
                Log.w("BleMeshManager", "Fail to get GATT Server connection: ${e.message}")
                gattServer = null
            }
        }
    }

    private fun handleWebBleChunk(deviceAddress: String, chunk: ByteArray) {
        try {
            if (chunk[0] != 0x01.toByte()) return
            val msgId = ((chunk[1].toInt() and 0xFF) shl 8) or (chunk[2].toInt() and 0xFF)
            val seq = chunk[3].toInt() and 0xFF
            val total = chunk[4].toInt() and 0xFF
            if (total < 1 || total > 64 || seq >= total) return
            val payload = chunk.copyOfRange(5, chunk.size)
            val devMap = webBleReassembly.getOrPut(deviceAddress) { mutableMapOf() }
            val now = System.currentTimeMillis()
            val staleKeys = devMap.entries.filter { now - it.value.lastSeen > 30_000 }.map { it.key }
            for (k in staleKeys) devMap.remove(k)
            val msg = devMap.getOrPut(msgId) { WebBleChunks(total, arrayOfNulls(total), now) }
            if (msg.total != total) return
            msg.chunks[seq] = payload
            msg.lastSeen = now
            if (msg.chunks.all { it != null }) {
                devMap.remove(msgId)
                val json = String(
                    msg.chunks.filterNotNull().flatMap { it.asList() }.toByteArray(),
                    StandardCharsets.UTF_8
                )
                val obj = org.json.JSONObject(json)
                val text = obj.optString("t", "")
                if (text.isEmpty()) return
                val name = obj.optString("n", "Web guest").ifBlank { "Web guest" }
                try {
                    onWebBleMessage(text, name)
                } catch (e: Exception) {
                    Log.e("BleMeshManager", "onWebBleMessage failed", e)
                }
            }
        } catch (e: Exception) {
            Log.e("BleMeshManager", "Web-BLE chunk handling failed", e)
        }
    }

    fun notifyWebBleGuests(text: String, sender: String) {
        val subscribers = webBleSubscribed.toList()
        if (subscribers.isEmpty()) return
        try {
            val json = "{\"n\":" + org.json.JSONObject.quote(sender) +
                ",\"t\":" + org.json.JSONObject.quote(text) + "}"
            val bytes = json.toByteArray(StandardCharsets.UTF_8)
            val total = (bytes.size + 14) / 15
            if (total < 1 || total > 64) return
            val msgId = (System.currentTimeMillis() % 65536).toInt()
            val webChar = gattServer?.getService(MESH_SERVICE_UUID)?.getCharacteristic(MESH_WEB_CHAR_UUID)
                ?: return
            for (i in 0 until total) {
                val start = i * 15
                val end = minOf(start + 15, bytes.size)
                val chunk = ByteArray(20)
                chunk[0] = 0x01
                chunk[1] = (msgId shr 8).toByte()
                chunk[2] = (msgId and 0xFF).toByte()
                chunk[3] = i.toByte()
                chunk[4] = total.toByte()
                System.arraycopy(bytes, start, chunk, 5, end - start)
                synchronized(webChar) {
                    for (address in subscribers) {
                        try {
                            val device = bluetoothAdapter?.getRemoteDevice(address) ?: continue
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                gattServer?.notifyCharacteristicChanged(device, webChar, false, chunk)
                            } else {
                                @Suppress("DEPRECATION")
                                webChar.value = chunk
                                @Suppress("DEPRECATION")
                                gattServer?.notifyCharacteristicChanged(device, webChar, false)
                            }
                        } catch (e: Exception) {
                            Log.w("BleMeshManager", "Web-BLE notify failed for $address", e)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("BleMeshManager", "notifyWebBleGuests failed", e)
        }
    }

    fun stopScanning() {
        shouldScan = false
        dutyCycleJob?.cancel()
        dutyCycleJob = null
        stopSingleScanSession()
        stopHardwareOffloadSleepScan()
        try {
            gattServer?.clearServices()
            gattServer?.close()
            gattServer = null
        } catch (e: Exception) {}
    }

    fun stopAdvertising() {
        val adv = advertiser
        if (isAdvertising && adv != null) {
            try {
                adv.stopAdvertising(advertiseCallback)
            } catch (e: Exception) {}
            isAdvertising = false
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O && adv != null) {
            try {
                if (currentAdvertisingSet != null) {
                    adv.stopAdvertisingSet(advertiseSetCallback as AdvertisingSetCallback)
                    currentAdvertisingSet = null
                }
            } catch (_: Exception) {}
            try {
                if (acapAdvertisingSet != null) {
                    adv.stopAdvertisingSet(acapAdvertiseSetCallback as AdvertisingSetCallback)
                    acapAdvertisingSet = null
                }
            } catch (_: Exception) {}
        }
    }

    private var currentAdvertisingSet: AdvertisingSet? = null
    private val advertiseSetCallback = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
        object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(advertisingSet: AdvertisingSet?, txPower: Int, status: Int) {
                currentAdvertisingSet = advertisingSet
            }
        }
    } else null

    private var acapAdvertisingSet: AdvertisingSet? = null
    private val acapAdvertiseSetCallback = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
        object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(advertisingSet: AdvertisingSet?, txPower: Int, status: Int) {
                acapAdvertisingSet = advertisingSet
            }
        }
    } else null

    fun pulseBleChunk(chunk: String) {
        startGattServer()
        if (chunk.startsWith("S:") || chunk.startsWith("P:") || chunk.startsWith("I:")) {
            // Convert legacy chunk pulse into atomic Wi-Fi Bridge credential update
            val state = MeshNetworkManager.uiState.value
            if (state.isHotspotActive && state.hotspotSsid.isNotEmpty()) {
                val pwd = if (!state.autoShareHotspotOverBle) "PRIVATE" else state.hotspotPassword
                val ip = state.hotspotIp.ifEmpty { NetworkUtils.getLocalIpAddress() }
                updateWifiBridgeCredentials(state.hotspotSsid, pwd, ip)
            }
        } else {
            currentChatPayload = chunk.toByteArray(StandardCharsets.UTF_8)
            chatSequenceNumber = (chatSequenceNumber + 1) and 0xFFFF
            if (chatSequenceNumber == 0) chatSequenceNumber = 1
            refreshBleAdvertisement()
        }
    }

    fun broadcastPacket(payload: String) {
        val btAdapter = bluetoothAdapter
        val adv = advertiser
        if (btAdapter?.isEnabled == true && adv != null) {
            broadcastQueue.trySend(payload)
            // Connectionless ACAP v1 Extended Advertising burst (zero GATT handshake, Coded PHY S=8)
            try {
                val acapWire = com.aetherweb.app.acap.AcapEngine.encodeAndTrack(
                    messageUuid = UUID.randomUUID().toString(),
                    senderId = MeshNetworkManager.localNodeId,
                    payloadJson = payload,
                    ttl = MeshRouter.MAX_TTL_HOPS,
                    radioTier = if (isCodedPhySupported) com.aetherweb.app.acap.RadioTier.BLE_CODED_PHY else com.aetherweb.app.acap.RadioTier.BLE_LEGACY,
                    status = "DELIVERED"
                )
                if (acapWire.size <= 220) {
                    broadcastAcapExtendedFrame(acapWire)
                }
            } catch (_: Exception) {}
            // Also actively push compact packet to recently discovered BLE nodes in background
            val nodes = _activeNodes.value
            if (!payload.contains("\"sys_handshake\"") && nodes.isNotEmpty()) {
                val compactPayload = try {
                    val obj = org.json.JSONObject(payload)
                    obj.remove("signature")
                    obj.remove("publicKey")
                    obj.toString()
                } catch (e: Exception) {
                    payload
                }
                nodes.take(3).forEach { node ->
                    sendDirectDm(node.id, compactPayload)
                }
            }
        }
    }

    /**
     * BitChat-style 20-byte chunked GATT Write pipeline:
     * Slices payload into 20-byte frames (0x02 header + 15-byte chunk) so even devices
     * that reject MTU 512 and stay on default 23-byte ATT MTU receive the entire message
     * 100% intact.
     */
    fun sendDirectDm(targetDeviceAddress: String, payload: String, onComplete: ((Boolean) -> Unit)? = null) {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            onComplete?.invoke(false)
            return
        }
        val device = try {
            adapter.getRemoteDevice(targetDeviceAddress)
        } catch (e: Exception) {
            onComplete?.invoke(false)
            return
        }

        scope.launch {
            if (!gattGovernorSemaphore.tryAcquire()) {
                pendingGattQueue.offer(device)
                onComplete?.invoke(false)
                return@launch
            }

            activeGattCount.incrementAndGet()
            var activeGatt: BluetoothGatt? = null
            var isReleased = false

            fun safeRelease(success: Boolean) {
                if (!isReleased) {
                    isReleased = true
                    try { activeGatt?.disconnect() } catch (e: Exception) {}
                    try { activeGatt?.close() } catch (e: Exception) {}
                    releaseGattSlot(targetDeviceAddress)
                    onComplete?.invoke(success)
                }
            }

            val watchdog = scope.launch {
                delay(4500L)
                safeRelease(false)
            }
            gattWatchdogs[targetDeviceAddress] = watchdog

            val payloadBytes = payload.toByteArray(StandardCharsets.UTF_8)
            val totalChunks = ((payloadBytes.size + 14) / 15).coerceAtLeast(1)
            val msgId = (System.currentTimeMillis() % 65536).toInt()
            var currentChunkIdx = 0

            val dmCallback = object : BluetoothGattCallback() {
                private fun writeNext20ByteChunk(gatt: BluetoothGatt, char: BluetoothGattCharacteristic) {
                    if (currentChunkIdx >= totalChunks) {
                        safeRelease(true)
                        return
                    }
                    val start = currentChunkIdx * 15
                    val end = minOf(start + 15, payloadBytes.size)
                    val chunk = ByteArray(5 + (end - start))
                    chunk[0] = 0x02
                    chunk[1] = (msgId shr 8).toByte()
                    chunk[2] = (msgId and 0xFF).toByte()
                    chunk[3] = currentChunkIdx.toByte()
                    chunk[4] = totalChunks.toByte()
                    System.arraycopy(payloadBytes, start, chunk, 5, end - start)
                    currentChunkIdx++

                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeCharacteristic(char, chunk, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                    } else {
                        @Suppress("DEPRECATION")
                        char.value = chunk
                        char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        @Suppress("DEPRECATION")
                        gatt.writeCharacteristic(char)
                    }
                }

                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                        safeRelease(false)
                        return
                    }
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        try {
                            gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                        } catch (e: Exception) {}
                        gatt.discoverServices()
                    }
                }

                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        val service = gatt.getService(MESH_SERVICE_UUID)
                        val char = service?.getCharacteristic(MESH_CHAR_UUID)
                        if (char != null) {
                            writeNext20ByteChunk(gatt, char)
                        } else {
                            safeRelease(false)
                        }
                    } else {
                        safeRelease(false)
                    }
                }

                override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        writeNext20ByteChunk(gatt, characteristic)
                    } else {
                        safeRelease(false)
                    }
                }
            }

            activeGatt = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                device.connectGatt(context, false, dmCallback, BluetoothDevice.TRANSPORT_LE)
            } else {
                device.connectGatt(context, false, dmCallback)
            }
        }
    }
}
