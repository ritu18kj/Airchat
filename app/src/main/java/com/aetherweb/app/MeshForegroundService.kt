package com.aetherweb.app

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

object MeshNetworkManager {
    val _uiState = MutableStateFlow(MeshState())
    val uiState: StateFlow<MeshState> = _uiState.asStateFlow()

    val cryptoManager = CryptoManager()
    var localNodeId = CryptoManager.computeNodeId(cryptoManager.publicKeyBase64)
        private set
    val meshRouter = MeshRouter(localNodeId, cryptoManager)

    init {
        meshRouter.onPacketRouted = {
            _uiState.update { it.copy(packetsRoutedCount = it.packetsRoutedCount + 1) }
        }
    }

    private var identityInitialized = false

    /**
     * bitchat parity: stable identity across restarts. Swaps the ephemeral
     * keypair for the persisted one and updates the router — call once at app
     * start (idempotent). Safe to call after first access: nothing sends before
     * the service/viewmodel are up.
     */
    fun initPersistentIdentity(context: android.content.Context) {
        if (identityInitialized) return
        identityInitialized = true
        try {
            cryptoManager.loadOrCreatePersistentIdentity(context.applicationContext)
            localNodeId = CryptoManager.computeNodeId(cryptoManager.publicKeyBase64)
            meshRouter.updateLocalIdentity(localNodeId)
            android.util.Log.i("MeshNetworkManager", "Persistent mesh identity ready: $localNodeId")
        } catch (e: Exception) {
            android.util.Log.w("MeshNetworkManager", "Persistent identity init failed", e)
        }
    }
    
    var roomAesKey: javax.crypto.SecretKey? = null
    var myRsaKeyPair: java.security.KeyPair? = null

    var webSessionSalt: ByteArray = CryptoManager.generateSalt()
    var webSessionPin: String = String.format("%06d", (100000..999999).random())
    var webSessionKey: javax.crypto.SecretKey? = null
    var webSessionKeyHex: String = ""
    var webSessionSaltHex: String = ""
    var webSessionFingerprint: String = ""

    fun initializeWebSessionKeys(
        regenerate: Boolean = false,
        context: Context? = null,
        customPin: String? = null
    ) {
        if (webSessionKey == null || regenerate || !customPin.isNullOrBlank()) {
            webSessionSalt = CryptoManager.generateSalt()
            webSessionPin = when {
                !customPin.isNullOrBlank() -> customPin.trim()
                regenerate -> String.format("%06d", (100000..999999).random())
                context != null -> LifelineManager.loadOrInitSavedPin(context)
                webSessionPin.isNotBlank() -> webSessionPin
                else -> String.format("%06d", (100000..999999).random())
            }
            if (context != null) {
                LifelineManager.savePinPreference(context, webSessionPin)
            }
            val derived = CryptoManager.deriveKeyFromPin(webSessionPin, webSessionSalt)
            webSessionKey = derived
            webSessionKeyHex = CryptoManager.bytesToHex(derived.encoded)
            webSessionSaltHex = CryptoManager.bytesToHex(webSessionSalt)
            webSessionFingerprint = CryptoManager.fingerprint(derived)
            _uiState.update {
                it.copy(
                    webSessionPin = webSessionPin,
                    webSessionKeyHex = webSessionKeyHex,
                    webSessionSaltHex = webSessionSaltHex,
                    webSessionFingerprint = webSessionFingerprint,
                    isWebE2eeArmed = true
                )
            }
            android.util.Log.i("MeshNetworkManager", "E2EE WebCrypto initialized. PIN: $webSessionPin, Fingerprint: $webSessionFingerprint")
        }
    }

    fun initializeKeys(context: Context? = null) {
        if (myRsaKeyPair == null) {
            myRsaKeyPair = CryptoManager.generateRSAKeyPair()
        }
        if (roomAesKey == null) {
            roomAesKey = CryptoManager.generateAESKey()
        }
        initializeWebSessionKeys(regenerate = false, context = context)
    }

    @SuppressLint("StaticFieldLeak")
    var webServerManager: WebServerManager? = null
    @SuppressLint("StaticFieldLeak")
    var hotspotManager: HotspotManager? = null
    @SuppressLint("StaticFieldLeak")
    var bleMeshManager: BleMeshManager? = null
    @SuppressLint("StaticFieldLeak")
    var wifiSocketManager: WifiSocketManager? = null
    @SuppressLint("StaticFieldLeak")
    var highSpeedFileTransferManager: HighSpeedFileTransferManager? = null
    
    var isInitialized = false

    // Door 4 fan-out: every guest-visible message goes to WS browsers AND
    // subscribed BLE web guests. Safe to call before either manager exists
    // (both calls no-op on null). Never throws.
    fun fanOutToGuests(text: String, sender: String) {
        try { webServerManager?.broadcastMessage(text, sender) } catch (e: Exception) { }
        try { bleMeshManager?.notifyWebBleGuests(text, sender) } catch (e: Exception) { }
    }

    fun kickParticipant(idOrIp: String, displayName: String = idOrIp) {
        webServerManager?.disconnectClient(idOrIp)
        wifiSocketManager?.disconnectClient(idOrIp)
        _uiState.update { state ->
            val nextApproved = state.approvedSpectators.filter { it != idOrIp }
            val nextVoice = state.approvedVoiceGuests.filter { it != idOrIp }
            val nextNodes = state.connectedNodes.filter { it.id != idOrIp }
            state.copy(
                approvedSpectators = nextApproved,
                approvedVoiceGuests = nextVoice,
                connectedNodes = nextNodes,
                pendingSpectators = state.pendingSpectators.filter { it.ip != idOrIp },
                pendingVoiceRequests = state.pendingVoiceRequests.filter { it.ip != idOrIp },
                kickedIps = state.kickedIps + idOrIp,
                messages = state.messages + ChatMessage(
                    senderName = "System",
                    senderId = "system",
                    message = "🚫 Host removed & blocked participant: $displayName",
                    isFromMe = false
                )
            )
        }
    }

    fun handleWifiPeerDisconnected(disconnectedIp: String) {
        // Peer disconnect handled by MeshNetworkManager
    }

    fun initialize(context: Context) {
        if (isInitialized) return
        isInitialized = true
        // bitchat parity: stable identity across restarts — before anything sends
        initPersistentIdentity(context)
        meshRouter.localNodeName = android.os.Build.MODEL

        val appContext = context.applicationContext

        // Door 4: single handler for guest chat arriving over any web transport
        // (WebSocket via WebServerManager, or BLE GATT via BleMeshManager).
        // Shared by both managers so every guest message gets identical handling.
        val handleGuestChat: (String, String) -> Unit = msgLambda@ { text, sender ->

                try {
                    val packet = com.aetherweb.app.protocol.MeshPacketCodec.decode(text)
                    if (packet !is com.aetherweb.app.protocol.MeshPacket.Raw) {
                        val handled = com.aetherweb.app.protocol.MeshPacketDispatcher.dispatch(
                            packet = packet,
                            senderId = "web_client",
                            senderName = sender,
                            messageId = java.util.UUID.randomUUID().toString(),
                            timestamp = System.currentTimeMillis(),
                            isFromWeb = true,
                            context = appContext
                        )
                        if (handled) {
                            meshRouter.routeLocalMessage(text)
                            fanOutToGuests(text, sender)
                            return@msgLambda
                        }
                    }
                } catch (e: Exception) { e.printStackTrace() }

                DiagnosticLogger.log("Message Lifecycle", "Host Received", "Host phone successfully parsed the JSON payload", EventStatus.SUCCESS)
                val webMsg = ChatMessage(
                    senderName = sender,
                    senderId = "web_client",
                    message = text,
                    isFromMe = false
                )
                _uiState.update { it.copy(
                    messages = it.messages + webMsg
                ) }
                if (!_uiState.value.isBurnerRoomActive && !_uiState.value.isGhostMode) {
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            com.aetherweb.app.data.MeshChatDatabase.getDatabase(appContext).chatDao().insertMessage(
                                com.aetherweb.app.data.ChatMessageEntity(
                                    senderId = "web_client",
                                    senderName = sender,
                                    message = text,
                                    timestamp = webMsg.timestamp,
                                    isFromMe = false
                                )
                            )
                        } catch (_: Exception) {}
                    }
                }
                val isPrivateWebDm = text.startsWith("[DM to ")
                if (!isPrivateWebDm) {
                    LifelineManager.checkAndHandleGatewayCommand(appContext, text, sender, webMsg.id)
                    LifelineManager.publishToCloudBridgeIfActive(appContext, webMsg.id, "web_client", sender, text)
                }
                val webChatPacket = com.aetherweb.app.protocol.MeshPacket.Chat(
                    message = text,
                    senderName = sender,
                    senderHandle = "@web",
                    recipientId = null,
                    messageId = webMsg.id
                )
                meshRouter.routePacket(webChatPacket)
                fanOutToGuests(text, sender)
        }

        webServerManager = WebServerManager(
            context = appContext,
            onClientConnected = { ip ->
                val state = _uiState.value
                val currentCount = 1 + state.approvedSpectators.size + state.connectedNodes.size
                val isFull = state.roomCapacityLimit > 0 && currentCount >= state.roomCapacityLimit
                if (state.isRoomSealed || isFull || state.kickedIps.contains(ip)) {
                    return@WebServerManager
                }
                if (!state.approvedSpectators.contains(ip)) {
                    _uiState.update { it.copy(approvedSpectators = it.approvedSpectators + ip) }
                }
            },
            onProfileUpdated = { req ->
                _uiState.update { state ->
                    fun enrich(list: List<SpectatorRequest>) =
                        list.map { if (it.ip == req.ip) req.copy(request = it.request) else it }
                    val updatedKnown = state.knownUsers.toMutableMap()
                    if (req.name.isNotBlank()) {
                        updatedKnown["web_${req.ip}"] = req.name
                        updatedKnown[req.ip] = req.name
                    }
                    state.copy(
                        pendingSpectators = enrich(state.pendingSpectators),
                        pendingVoiceRequests = enrich(state.pendingVoiceRequests),
                        knownUsers = updatedKnown
                    )
                }
            },
            onVoiceJoinRequested = { req ->
                _uiState.update { state ->
                    val already = state.approvedVoiceGuests.contains(req.ip) ||
                        state.pendingVoiceRequests.any { it.ip == req.ip }
                    if (already) state else {
                        if (!state.isPrivateRoom) {
                            state.copy(approvedVoiceGuests = state.approvedVoiceGuests + req.ip)
                        } else {
                            state.copy(
                                pendingVoiceRequests = state.pendingVoiceRequests + req.copy(request = "voice")
                            )
                        }
                    }
                }
            },
            isApproved = { ip -> !_uiState.value.isPrivateRoom || _uiState.value.approvedSpectators.contains(ip) },
            // Voice Room Phase 3: gate for the /ws-voice SFU.
            isVoiceApproved = { ip -> !_uiState.value.isPrivateRoom || _uiState.value.approvedVoiceGuests.contains(ip) || _uiState.value.approvedSpectators.contains(ip) },
            isRoomFullOrSealed = { ip ->
                val s = _uiState.value
                val currentCount = 1 + s.approvedSpectators.size + s.connectedNodes.size
                !s.approvedSpectators.contains(ip) && (s.isRoomSealed || (s.roomCapacityLimit > 0 && currentCount >= s.roomCapacityLimit))
            },
            isKicked = { ip -> _uiState.value.kickedIps.contains(ip) },
            getChatHistory = {
                val state = _uiState.value
                val hostDisplayName = state.localUserName.ifBlank { "Host" }
                state.messages
                    .filter { it.recipientId == null && !it.message.contains("\"recipientId\":\"") && !it.message.contains("\"dmTargetId\":\"") }
                    .takeLast(100)
                    .map { msg ->
                        val name = if (msg.isFromMe || msg.senderName == "Me") "$hostDisplayName (Host)" else msg.senderName
                        Pair(name, msg.message)
                    }
            },
            onMessageReceived = { text, sender -> handleGuestChat(text, "$sender \uD83C\uDF10") },
        )

        hotspotManager = HotspotManager(appContext)
        bleMeshManager = BleMeshManager(appContext, onWebBleMessage = { text, sender -> handleGuestChat(text, "$sender \uD83D\uDD35") })
        bleMeshManager?.initAutoThrottle() // Phase 1: auto-throttle BLE when screen off / battery low
        wifiSocketManager = WifiSocketManager(appContext, localNodeId).apply {
            onClientDisconnected = { disconnectedIp ->
                handleWifiPeerDisconnected(disconnectedIp)
            }
        }
        
        initializeKeys(appContext)
        // Auto-resume 5G Cloud Bridge if user had it enabled before restart
        if (LifelineManager.wasCloudBridgeEnabled(appContext)) {
            LifelineManager.startCloudBridge(appContext, webSessionPin)
        }
        CallManager.init(appContext)
        if (highSpeedFileTransferManager == null) {
            highSpeedFileTransferManager = HighSpeedFileTransferManager(appContext).apply {
                startServer()
            }
        }
        
        wifiSocketManager?.start()
        try {
            bleMeshManager?.startScanning()
            _uiState.update { it.copy(isScanning = true, isConnected = true) }
        } catch (e: Exception) {
            android.util.Log.w("MeshForegroundService", "Initial BLE start deferred until permission grant: ${e.message}")
        }
        
        try {
            webServerManager?.startServer()
            _uiState.update { it.copy(isWebServerRunning = true) }
        } catch (e: Exception) {
            android.util.Log.e("MeshForegroundService", "Error starting web server", e)
        }
        
        InternetRelayManager.init(appContext, localNodeId, meshRouter.localPublicKey)
        
        _uiState.update { current ->
            if (current.messages.isEmpty()) {
                current.copy(
                    messages = listOf(
                        ChatMessage(
                            senderName = "System",
                            senderId = "system",
                            message = "Network Ready.",
                            isFromMe = false
                        )
                    )
                )
            } else {
                current
            }
        }
    }
}

class MeshForegroundService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val scope = CoroutineScope(Dispatchers.IO + Job())

    fun pulseWakeLock(durationMs: Long = 10_000L) {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
            wakeLock?.acquire(durationMs)
        } catch (e: Exception) {}
    }

    private fun updateWifiLockState(shouldHold: Boolean) {
        try {
            if (shouldHold) {
                if (wifiLock?.isHeld != true) {
                    wifiLock?.acquire()
                    Log.d("MeshForegroundService", "Acquired WifiLock for active high-speed networking")
                }
            } else {
                if (wifiLock?.isHeld == true) {
                    wifiLock?.release()
                    Log.d("MeshForegroundService", "Released WifiLock to conserve battery")
                }
            }
        } catch (e: Exception) {}
    }

    override fun onCreate() {
        super.onCreate()
        
        createNotificationChannel()
        val notification = NotificationCompat.Builder(this, "MeshChatServiceChannel")
            .setContentTitle("MeshChat Network Alive")
            .setContentText("Routing messages in the background...")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .build()
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(1, notification)
        }
        
        scope.launch {
            try {
                MeshNetworkManager.initialize(applicationContext)

                val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MeshChat::WakeLock")
                wakeLock?.acquire(15_000L) // 15-second initialization wake lock, then release to deep sleep

                val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wifiManager.createWifiLock(wifiMode, "MeshChat::WifiLock")

                // Upgrade 1 & 4: Initialize Family SIM Hub + Always-On Background Intercom inside Foreground Service
                FamilyHubManager.init(applicationContext)
                IntercomEngine.init(
                    applicationContext,
                    MeshNetworkManager._uiState.value.localUserName.ifBlank { Build.MODEL }
                )
                IntercomEngine.start(applicationContext)

                scope.launch {
                    IntercomEngine.state.collect { st ->
                        val keepWifiAlive = st.isRunning && st.isBackgroundAlwaysReady && st.isAutoHearEnabled
                        if (keepWifiAlive) {
                            updateWifiLockState(true)
                        }
                        updateForegroundIntercomNotification(st)
                    }
                }

                startObserving()
                // bitchat parity: BLE presence announcements (30 s cadence) + peer table
                com.aetherweb.app.PresenceManager.startAnnouncer(
                    scope = scope,
                    router = MeshNetworkManager.meshRouter,
                    nameProvider = {
                        val n = MeshNetworkManager._uiState.value.localUserName
                        if (n.isNotBlank()) n else android.os.Build.MODEL
                    }
                )
            } catch (e: Exception) {
                Log.e("MeshForegroundService", "Initialization error", e)
            }
        }
    }

    private fun updateForegroundIntercomNotification(st: IntercomState) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val title = if (st.isBackgroundAlwaysReady && st.isAutoHearEnabled) {
                "AirChat Intercom Ready • ${st.roomLabel}"
            } else {
                "AirChat Network Active"
            }
            val text = when {
                !st.activeIncomingRoom.isNullOrBlank() -> "🔊 Hearing ${st.activeIncomingRoom} live"
                st.incomingCall != null -> "📞 Incoming call from ${st.incomingCall.fromRoom}"
                st.peers.isNotEmpty() -> "${st.peers.size} room${if (st.peers.size == 1) "" else "s"} online • Auto-Hear ${if (st.isAutoHearEnabled) "ON" else "Muted"}"
                else -> "Listening for nearby floors, calls & Wi-Fi rooms"
            }
            val notification = NotificationCompat.Builder(this, "MeshChatServiceChannel")
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_phone_call)
                .setOngoing(true)
                .setSilent(true)
                .build()
            nm.notify(1, notification)
        } catch (_: Exception) {}
    }

    private var networkChangeCallback: android.net.ConnectivityManager.NetworkCallback? = null

    private fun refreshLocalIpImmediately() {
        val ip = NetworkUtils.getLocalIpAddress()
        val prevIp = com.aetherweb.app.MeshNetworkManager._uiState.value.hotspotIp
        if (ip != prevIp) {
            if (ip != "127.0.0.1" && ip.isNotEmpty()) {
                DiagnosticLogger.log("Network", "IP Assignment", "OS granted valid local IP: $ip", EventStatus.SUCCESS)
                MeshNetworkManager.webServerManager?.startServer()
                MeshNetworkManager._uiState.update { it.copy(hotspotIp = ip, isWebServerRunning = true) }
                MeshNetworkManager.wifiSocketManager?.triggerImmediateDiscovery()
            } else {
                MeshNetworkManager._uiState.update { it.copy(hotspotIp = ip) }
            }
        }
    }

    private fun startObserving() {
        val manager = MeshNetworkManager

        // Instant Event-Driven NetworkCallback so IP & Wi-Fi changes register in milliseconds
        try {
            val cm = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            val cb = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    refreshLocalIpImmediately()
                }
                override fun onLinkPropertiesChanged(network: android.net.Network, linkProperties: android.net.LinkProperties) {
                    refreshLocalIpImmediately()
                }
                override fun onLost(network: android.net.Network) {
                    refreshLocalIpImmediately()
                }
            }
            val req = android.net.NetworkRequest.Builder().build()
            cm?.registerNetworkCallback(req, cb)
            networkChangeCallback = cb
        } catch (e: Exception) {
            Log.w("MeshForegroundService", "Could not register instant IP NetworkCallback: ${e.message}")
        }
        
        scope.launch {
            var lastIp = ""
            while (true) {
                val ip = NetworkUtils.getLocalIpAddress()
                if (ip != lastIp) {
                    if (ip != "127.0.0.1" && ip.isNotEmpty()) {
                        DiagnosticLogger.log("Network", "IP Assignment", "OS granted valid local IP: $ip", EventStatus.SUCCESS)
                        // Ensure Web Server is active on this local Wi-Fi / Hotspot interface
                        MeshNetworkManager.webServerManager?.startServer()
                        MeshNetworkManager._uiState.update { it.copy(isWebServerRunning = true) }
                        MeshNetworkManager.wifiSocketManager?.triggerImmediateDiscovery()
                    } else if (ip == "127.0.0.1") {
                        DiagnosticLogger.log("Network", "IP Assignment", "No external IP, using loopback (127.0.0.1)", EventStatus.INFO)
                    }
                    lastIp = ip
                }
                com.aetherweb.app.MeshNetworkManager._uiState.value = com.aetherweb.app.MeshNetworkManager._uiState.value.copy(hotspotIp = ip)
                kotlinx.coroutines.delay(5000)
            }
        }
        
        scope.launch {
            InternetRelayManager.inboundRelayMessages.collect { envelope ->
                try {
                    val payload = envelope.optString("payload")
                    val fromMailbox = envelope.optString("fromMailbox")
                    val fromNodeId = envelope.optString("fromNodeId", fromMailbox)
                    val fromPublicKey = envelope.optString("fromPublicKey", "")

                    if (payload.startsWith("{")) {
                        val obj = org.json.JSONObject(payload)
                        val type = obj.optString("type")
                        if (type == "delivery_ack") {
                            val ackMsgId = obj.optString("originalMsgId")
                            com.aetherweb.app.MeshNetworkManager._uiState.update { state ->
                                state.copy(
                                    messages = state.messages.map { msg ->
                                        if (msg.id == ackMsgId) msg.copy(deliveryStatus = DeliveryStatus.DELIVERED) else msg
                                    }
                                )
                            }
                            return@collect
                        }
                    }

                    val networkMessage = com.aetherweb.app.MeshRouter.NetworkMessage(
                        messageId = envelope.optString("msgId", java.util.UUID.randomUUID().toString()),
                        senderId = fromNodeId,
                        senderName = envelope.optString("fromName", "Remote Node"),
                        ttl = 1,
                        payload = payload,
                        timestamp = envelope.optLong("timestamp", System.currentTimeMillis()),
                        signature = "",
                        publicKey = fromPublicKey
                    )
                    manager.meshRouter.processIncomingPacket(networkMessage)
                } catch (e: Exception) {
                    Log.e("MeshForegroundService", "Error handling inbound relay envelope", e)
                }
            }
        }
        
        scope.launch {
            manager.meshRouter.incomingMessages.collect { networkMessage ->
                // Drop loopback messages sent by ourselves (already added optimistically to UI and DB)
                if (networkMessage.senderId == manager.localNodeId || 
                    networkMessage.senderId == com.aetherweb.app.MeshNetworkManager.localNodeId) {
                    return@collect
                }

                DiagnosticLogger.logMeshToWebHop(networkMessage.messageId, networkMessage.senderId, networkMessage.payload)
                // bitchat parity: presence announces update the peer table — never shown as chat
                if (com.aetherweb.app.PresenceManager.handleIncomingAnnounce(networkMessage.payload, networkMessage.senderId)) {
                    return@collect
                }
                // Uber-style 6-Digit Room PIN Gate control packet
                if (networkMessage.payload.contains("\"type\":\"sys_pin_gate\"")) {
                    try {
                        val obj = org.json.JSONObject(networkMessage.payload)
                        if (obj.optString("type") == "sys_pin_gate") {
                            val pinReq = obj.optBoolean("pinRequired", false)
                            val rPin = obj.optString("roomPin", "")
                            com.aetherweb.app.MeshNetworkManager._uiState.update { state ->
                                if (state.isHotspotActive) state
                                else state.copy(
                                    isClientPinLocked = pinReq,
                                    remoteRoomPin = rPin
                                )
                            }
                            MeshNetworkManager.fanOutToGuests(networkMessage.payload, "System")
                            return@collect
                        }
                    } catch (_: Exception) {}
                }

                var handledSpecial = false
                var isPrivateApkDm = false
                try {
                    val packet = com.aetherweb.app.protocol.MeshPacketCodec.decode(networkMessage.payload)
                    if (packet is com.aetherweb.app.protocol.MeshPacket.Chat) {
                        val recId = packet.recipientId
                        if (recId != null && !recId.startsWith("web_")) {
                            isPrivateApkDm = true
                        } else if (recId == null) {
                            val peerDisplay = packet.senderName.ifBlank { networkMessage.senderName.ifBlank { "Peer_${networkMessage.senderId.take(4)}" } }
                            LifelineManager.checkAndHandleGatewayCommand(
                                applicationContext,
                                packet.message,
                                peerDisplay,
                                networkMessage.messageId
                            )
                            LifelineManager.publishToCloudBridgeIfActive(
                                applicationContext,
                                networkMessage.messageId,
                                networkMessage.senderId,
                                peerDisplay,
                                packet.message
                            )
                        }
                    }
                    handledSpecial = com.aetherweb.app.protocol.MeshPacketDispatcher.dispatch(
                        packet = packet,
                        senderId = networkMessage.senderId,
                        senderName = networkMessage.senderName,
                        messageId = networkMessage.messageId,
                        timestamp = networkMessage.timestamp,
                        isFromWeb = false,
                        context = applicationContext
                    )
                } catch (e: Exception) {
                    e.printStackTrace()
                }

                if (!isPrivateApkDm) {
                    MeshNetworkManager.fanOutToGuests(
                        networkMessage.payload,
                        if (networkMessage.senderName.isNotBlank()) networkMessage.senderName else "Peer_${networkMessage.senderId.take(4)}"
                    )
                }

                if (!handledSpecial) {
                    val peerDisplay = if (networkMessage.senderName.isNotBlank()) networkMessage.senderName else "Peer_${networkMessage.senderId.take(4)}"
                    LifelineManager.checkAndHandleGatewayCommand(
                        applicationContext,
                        networkMessage.payload,
                        peerDisplay,
                        networkMessage.messageId
                    )
                    LifelineManager.publishToCloudBridgeIfActive(
                        applicationContext,
                        networkMessage.messageId,
                        networkMessage.senderId,
                        peerDisplay,
                        networkMessage.payload
                    )
                    val newChatMessage = ChatMessage(
                        id = networkMessage.messageId,
                        senderName = peerDisplay,
                        senderId = networkMessage.senderId,
                        message = networkMessage.payload,
                        isFromMe = false,
                        timestamp = networkMessage.timestamp
                    )
                    var wasInserted = false
                    com.aetherweb.app.MeshNetworkManager._uiState.update { current ->
                        val already = current.messages.any { 
                            it.id == newChatMessage.id || 
                            (it.senderId == newChatMessage.senderId && it.message == newChatMessage.message && kotlin.math.abs(it.timestamp - newChatMessage.timestamp) < 4000)
                        }
                        if (already) {
                            current
                        } else {
                            wasInserted = true
                            current.copy(messages = current.messages + newChatMessage)
                        }
                    }
                    if (!wasInserted) return@collect
                    val isGhostMode = com.aetherweb.app.MeshNetworkManager._uiState.value.isGhostMode
                    if (!isGhostMode) {
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            try {
                                com.aetherweb.app.data.MeshChatDatabase.getDatabase(applicationContext).chatDao().insertMessage(
                                    com.aetherweb.app.data.ChatMessageEntity(
                                        senderId = newChatMessage.senderId,
                                        senderName = newChatMessage.senderName,
                                        message = newChatMessage.message,
                                        timestamp = newChatMessage.timestamp,
                                        isFromMe = false
                                    )
                                )
                            } catch (e: Exception) {
                                e.printStackTrace()
                            }
                        }
                        if (!MainActivity.isAppInForeground) {
                            NotificationHelper.showMessageNotification(
                                context = applicationContext,
                                senderName = newChatMessage.senderName,
                                message = newChatMessage.message,
                                senderId = newChatMessage.senderId,
                                isGroup = true,
                                groupTitle = "Mesh & WebChat",
                                isFromWeb = false
                            )
                        }
                    }
                }
                DiagnosticLogger.logMeshToWebHop(networkMessage.messageId, networkMessage.senderId, networkMessage.payload)
            }
        }

        scope.launch {
            manager.meshRouter.outboundBroadcasts.collect { networkMessage ->
                try {
                    pulseWakeLock(8_000L) // Keep CPU awake during packet dispatch
                    val hasWifi = manager.wifiSocketManager?.hasActiveConnections() == true || MeshNetworkManager._uiState.value.isHotspotActive
                    updateWifiLockState(hasWifi)

                    val jsonObj = org.json.JSONObject().apply {
                        put("messageId", networkMessage.messageId)
                        put("senderId", networkMessage.senderId)
                        put("senderName", networkMessage.senderName)
                        put("ttl", networkMessage.ttl)
                        put("payload", networkMessage.payload)
                        put("timestamp", networkMessage.timestamp)
                        put("nonce", networkMessage.nonce)
                        put("signature", networkMessage.signature)
                        put("publicKey", networkMessage.publicKey)
                    }
                    val json = jsonObj.toString()
                    val safePayloadPreview = if (networkMessage.payload.length > 80) networkMessage.payload.take(80) + "..." else networkMessage.payload
                    
                    val originSource = if (networkMessage.senderId == manager.localNodeId) "Local App -> Mesh" else "Web/Other -> Mesh"

                    if (manager.wifiSocketManager?.hasActiveConnections() == true) {
                        DiagnosticLogger.logHop(originSource, networkMessage.messageId, "Interface: Wi-Fi TCP, Payload: $safePayloadPreview")
                        DiagnosticLogger.log("Message Lifecycle", "Wi-Fi Broadcast", "Attempting to send to all connected TCP sockets", EventStatus.PENDING)
                        manager.wifiSocketManager?.broadcastPacket(json)
                        DiagnosticLogger.log("Message Lifecycle", "Wi-Fi Broadcast", "Successfully broadcast to TCP sockets", EventStatus.SUCCESS)
                    } else {
                        DiagnosticLogger.log("Message Lifecycle", "Wi-Fi Broadcast", "No active TCP connections to broadcast to", EventStatus.INFO)
                    }

                    // FULL APK-TO-APK CLOUD BRIDGE RELAY:
                    // Forward structured MeshPackets (Games, Polls, Canvas, Clipboard, DMs, Presence, Calls)
                    // over the 6-digit PIN Cloud Bridge when active so Laptop Emulator APK ↔ Phone APK have 100% parity!
                    if (LifelineManager.isCloudBridgeActive && networkMessage.senderId == manager.localNodeId) {
                        val senderLabel = networkMessage.senderName.ifBlank {
                            MeshNetworkManager._uiState.value.localUserName.ifBlank { android.os.Build.MODEL }
                        }
                        LifelineManager.publishMeshPacketToCloudBridge(
                            context = applicationContext,
                            msgId = networkMessage.messageId,
                            senderId = networkMessage.senderId,
                            senderName = senderLabel,
                            rawMeshPayload = networkMessage.payload
                        )
                    }

                    // SMART ROUTING LOGIC
                    val isHighBandwidth = networkMessage.payload.contains("\"type\":\"call_offer\"") || 
                                          networkMessage.payload.contains("\"type\":\"call_answer\"") || 
                                          networkMessage.payload.contains("\"type\":\"call_audio\"") ||
                                          networkMessage.payload.contains("\"type\":\"shared_media\"") ||
                                          networkMessage.payload.length > 1024

                    if (isHighBandwidth && manager.wifiSocketManager?.hasActiveConnections() == true) {
                        DiagnosticLogger.log("Message Lifecycle", "Smart Routing", "High-bandwidth packet detected. Bypassing BLE to prevent congestion. Using Wi-Fi exclusively.", EventStatus.INFO)
                    } else {
                        scope.launch {
                            DiagnosticLogger.logHop(originSource, networkMessage.messageId, "Interface: BLE Mesh, Payload: $safePayloadPreview")
                            DiagnosticLogger.log("Message Lifecycle", "BLE Broadcast", "Attempting to send to nearby Bluetooth nodes", EventStatus.PENDING)
                            manager.bleMeshManager?.broadcastPacket(json)
                            DiagnosticLogger.log("Message Lifecycle", "BLE Broadcast", "Successfully broadcast via BLE GATT", EventStatus.SUCCESS)
                            kotlinx.coroutines.delay(2500)
                        }
                    }
                } catch(e: Exception) {
                    Log.e("MeshForeground", "Error broadcasting outbound packet", e)
                    DiagnosticLogger.log("Message Lifecycle", "Broadcast Error", "Error broadcasting outbound packet: ${e.message}", EventStatus.ERROR)
                }
            }
        }
        scope.launch {
            var currentBleNodes = emptyList<MeshNode>()
            var currentWifiNodes = emptyMap<String, String>()
            var currentCloudNodes = emptyList<MeshNode>()

            fun updateCombinedNodes() {
                val wifiNodes = currentWifiNodes.map { (ip, name) -> 
                    MeshNode(id = ip, name = name, signalStrength = 100) 
                }
                val combined = (currentBleNodes + wifiNodes + currentCloudNodes).distinctBy { it.id }
                val isWifi = currentWifiNodes.isNotEmpty()
                com.aetherweb.app.MeshNetworkManager._uiState.value = com.aetherweb.app.MeshNetworkManager._uiState.value.copy(
                    connectedNodes = combined,
                    isWifiConnected = isWifi,
                    isConnected = combined.isNotEmpty() || com.aetherweb.app.MeshNetworkManager._uiState.value.isScanning
                )
                // Battery Optimization: If Wi-Fi is connected, adapt BLE duty cycle to ECO_SAVER (10% duty cycle)
                if (isWifi) {
                    manager.bleMeshManager?.setDutyCycleMode(com.aetherweb.app.BleMeshManager.BleDutyCycle.ECO_SAVER)
                } else if (!com.aetherweb.app.MeshNetworkManager._uiState.value.isEmergencyMode) {
                    manager.bleMeshManager?.setDutyCycleMode(com.aetherweb.app.BleMeshManager.BleDutyCycle.BALANCED)
                }
            }

            // Storage Footprint: Enforce 100MB threshold with periodic automatic background pruner sweeps
            scope.launch {
                while (isActive) {
                    try {
                        val result = com.aetherweb.app.MeshStorageManager.pruneCacheSweep(applicationContext)
                        val summary = "Cache: ${com.aetherweb.app.MeshStorageManager.formatFileSize(result.currentCacheSizeBytes)} / 100 MB (${result.currentFileCount} files)"
                        com.aetherweb.app.MeshNetworkManager._uiState.update { 
                            it.copy(
                                cacheSizeBytes = result.currentCacheSizeBytes,
                                cacheFileCount = result.currentFileCount,
                                lastStorageSweepSummary = summary
                            )
                        }
                    } catch (e: Exception) {
                        Log.e("MeshForegroundService", "Cache sweep failed", e)
                    }
                    kotlinx.coroutines.delay(15 * 60 * 1000L) // Automatic sweep every 15 minutes
                }
            }

            scope.launch {
                manager.bleMeshManager?.activeNodes?.collect { nodes ->
                    currentBleNodes = nodes
                    updateCombinedNodes()
                }
            }
            
            scope.launch {
                manager.wifiSocketManager?.activeWifiNodes?.collect { nodesMap ->
                    currentWifiNodes = nodesMap
                    updateCombinedNodes()
                }
            }

            scope.launch {
                LifelineManager.cloudConnectedNodes.collect { cloudNodes ->
                    currentCloudNodes = cloudNodes
                    updateCombinedNodes()
                }
            }
        }


        scope.launch {
            manager.hotspotManager?.hotspotState?.collect { hotspotInfo ->
                com.aetherweb.app.MeshNetworkManager._uiState.value = com.aetherweb.app.MeshNetworkManager._uiState.value.copy(
                    isHotspotActive = hotspotInfo.isActive,
                    hotspotSsid = hotspotInfo.ssid,
                    hotspotPassword = hotspotInfo.password,
                    hotspotError = hotspotInfo.error
 )
                if (hotspotInfo.isActive) {
                    scope.launch {
                        // Immediately publish BLE Wi-Fi credentials with initial best-effort IP so nearby phones see SSID+Password in <0.5s
                        val initialState = com.aetherweb.app.MeshNetworkManager.uiState.value
                        val initialPwd = if (!initialState.autoShareHotspotOverBle) "PRIVATE" else hotspotInfo.password
                        val initialPin = initialState.webSessionPin.ifBlank { "482910" }
                        val fastIp = NetworkUtils.getHotspotIp() ?: NetworkUtils.getLocalIpAddress().takeIf { it != "127.0.0.1" } ?: "192.168.43.1"
                        manager.bleMeshManager?.updateWifiBridgeCredentials(hotspotInfo.ssid, initialPwd, fastIp, initialPin)

                        // Wait up to 6 seconds (at 350ms intervals) for the kernel SoftAP interface (ap0/swlan0/wlan1) to assign its exact IPv4 address
                        var newIp = NetworkUtils.getHotspotIp() ?: ""
                        var retries = 0
                        while ((newIp.isBlank() || newIp == "127.0.0.1") && retries < 16) {
                            kotlinx.coroutines.delay(350)
                            newIp = NetworkUtils.getHotspotIp() ?: ""
                            retries++
                        }
                        if (newIp.isBlank() || newIp == "127.0.0.1") {
                            newIp = NetworkUtils.getLocalIpAddress()
                        }
                        com.aetherweb.app.MeshNetworkManager._uiState.value = com.aetherweb.app.MeshNetworkManager._uiState.value.copy(hotspotIp = newIp)
                        com.aetherweb.app.LocalDnsServer.start(newIp)
                        if (newIp != "127.0.0.1") {
                            // Phase 3: Initialize local cluster topology
                            WifiClusterBridgeManager.initializeLocalCluster(manager.localNodeId, newIp)

                            val currentState = com.aetherweb.app.MeshNetworkManager.uiState.value
                            val pwd = if (!currentState.autoShareHotspotOverBle) "PRIVATE" else hotspotInfo.password
                            val pin = currentState.webSessionPin.ifBlank { "482910" }
                            manager.bleMeshManager?.updateWifiBridgeCredentials(hotspotInfo.ssid, pwd, newIp, pin)
                            val hs = JSONObject()
                            hs.put("type", "sys_handshake")
                            hs.put("ssid", hotspotInfo.ssid)
                            hs.put("pwd", pwd)
                            hs.put("ip", newIp)
                            hs.put("roomPin", pin)
                            hs.put("isPrivate", currentState.isPrivateRoom)
                            // Broadcast unencrypted so discovering devices without room keys can read it
                            com.aetherweb.app.MeshNetworkManager.meshRouter.routeLocalMessage(hs.toString(), encrypt = false)
                        }
                        
                        com.aetherweb.app.MeshNetworkManager.webServerManager?.stopServer()
                        kotlinx.coroutines.delay(1000)
                        com.aetherweb.app.MeshNetworkManager.webServerManager?.startServer()
                        com.aetherweb.app.MeshNetworkManager._uiState.update { it.copy(
                            messages = it.messages + ChatMessage(
                                senderName = "System",
                                senderId = "system",
                                message = "Local Hook Active. Web Server is running on " + newIp + ". Tell others to scan QR code to connect.",
                                isFromMe = false
                            ),
                            isWebServerRunning = true
                        ) }
                    }
                } else {
                    // Hotspot stopped. If device is still connected to a local Wi-Fi network, keep web server active for laptop access
                    val wifiIp = NetworkUtils.getWifiIp()
                    if (wifiIp != null && wifiIp.isNotEmpty()) {
                        com.aetherweb.app.MeshNetworkManager._uiState.update { it.copy(hotspotIp = wifiIp, isWebServerRunning = true) }
                        com.aetherweb.app.MeshNetworkManager.webServerManager?.startServer()
                    } else {
                        com.aetherweb.app.MeshNetworkManager._uiState.update { it.copy(isWebServerRunning = false) }
                    }
                }
            }
        }

        // #3 Parallel 5G Cellular Keep-Alive: keep 5G active alongside Local Wi-Fi without bindProcessToNetwork
        LifelineManager.ensureCellularKeepAlive(applicationContext)

        scope.launch {
            manager.bleMeshManager?.incomingPackets?.collect { json ->
                processIncomingJson(json)
            }
        }
        scope.launch {
            manager.wifiSocketManager?.incomingPackets?.collect { json ->
                processIncomingJson(json)
            }
        }

        // Phase 3: Periodic Cluster Topology Synchronization (every 20s)
        scope.launch {
            while (isActive) {
                try {
                    val currentState = MeshNetworkManager.uiState.value
                    val currentIp = currentState.hotspotIp.ifEmpty { NetworkUtils.getLocalIpAddress() }
                    if (currentIp != "127.0.0.1") {
                        val activePeers = manager.wifiSocketManager?.activeConnections?.size ?: 0
                        val beaconJson = WifiClusterBridgeManager.createClusterBeacon(
                            localNodeId = manager.localNodeId,
                            currentIp = currentIp,
                            isHost = currentState.isHotspotActive,
                            peerCount = activePeers
                        )
                        // Broadcast over UDP & Wi-Fi sockets
                        manager.wifiSocketManager?.broadcastPacket(beaconJson)
                    }
                } catch (e: Exception) {}
                kotlinx.coroutines.delay(20000L)
            }
        }

        // Periodic Hotspot & 5G Proximity BLE Credentials Beacon (every 15s)
        scope.launch {
            while (isActive) {
                try {
                    val currentState = MeshNetworkManager.uiState.value
                    val pin = currentState.webSessionPin.ifBlank { "482910" }
                    if (currentState.isHotspotActive && 
                        currentState.autoShareHotspotOverBle && 
                        currentState.hotspotSsid.isNotEmpty()) {
                        
                        val ip = currentState.hotspotIp.ifEmpty { NetworkUtils.getLocalIpAddress() }
                        val pwd = if (!currentState.autoShareHotspotOverBle) "PRIVATE" else currentState.hotspotPassword
                        manager.bleMeshManager?.updateWifiBridgeCredentials(currentState.hotspotSsid, pwd, ip, pin)
                        
                        val hs = JSONObject().apply {
                            put("type", "sys_handshake")
                            put("ssid", currentState.hotspotSsid)
                            put("pwd", pwd)
                            put("ip", ip)
                            put("roomPin", pin)
                            put("isPrivate", currentState.isPrivateRoom)
                        }
                        // Broadcast unencrypted so discovering devices without room keys can read it
                        MeshNetworkManager.meshRouter.routeLocalMessage(hs.toString(), encrypt = false)
                    } else if (currentState.autoShareHotspotOverBle) {
                        // #2 BLE Physical Radar + 5G Instant Room: advertise 6-digit roomPin over BLE even when Hotspot is OFF
                        manager.bleMeshManager?.updateWifiBridgeCredentials("5G_PROXIMITY", "", "", pin)
                    }
                } catch (e: Exception) {}
                kotlinx.coroutines.delay(15000L)
            }
        }
    }

    private var lastRawBleSsid: String? = null
    private var lastRawBlePwd: String? = null
    private var lastRawBleIp: String? = null

    private fun handleRawBleHandshakeChunk(chunk: String) {
        if (chunk.startsWith("S:")) {
            val raw = chunk.substring(2)
            if (raw.startsWith("PRIVATE|")) {
                lastRawBleSsid = raw.substring(8)
                lastRawBlePwd = "PRIVATE"
            } else {
                lastRawBleSsid = raw
            }
        } else if (chunk.startsWith("P:")) {
            lastRawBlePwd = chunk.substring(2)
        } else if (chunk.startsWith("I:")) {
            lastRawBleIp = chunk.substring(2)
            val ssid = lastRawBleSsid
            val pwd = lastRawBlePwd
            val ip = lastRawBleIp ?: "192.168.49.1"
            if (ssid != null && pwd != null) {
                val hs = JSONObject().apply {
                    put("type", "handshake")
                    put("ssid", ssid)
                    put("pwd", pwd)
                    put("ip", ip)
                }
                processIncomingJson(hs.toString())
            }
        }
    }

    private fun processIncomingJson(json: String) {
        pulseWakeLock(8_000L) // Ensure CPU completes processing and routing before sleeping
        if (json.startsWith("S:") || json.startsWith("P:") || json.startsWith("I:")) {
            handleRawBleHandshakeChunk(json)
            return
        }
        if (json.startsWith("SYS_WIFI_PEER_JOINED:")) {
            val ip = json.removePrefix("SYS_WIFI_PEER_JOINED:")
            // We are the host, let's sync state to this new peer
            val currentState = MeshNetworkManager._uiState.value
            if (currentState.isHotspotActive) {
                // Send Public Lounge chat history only (last 50 public messages — 1-on-1 DMs are strictly private)
                val recentMessages = currentState.messages
                    .filter { it.recipientId == null && !it.message.contains("\"recipientId\":\"") && !it.message.contains("\"dmTargetId\":\"") }
                    .takeLast(50)
                val syncObj = JSONObject().apply {
                    put("type", "sys_state_sync")
                    val msgArray = org.json.JSONArray()
                    recentMessages.forEach { msg ->
                        val mObj = JSONObject().apply {
                            put("id", msg.id)
                            put("senderId", msg.senderId)
                            put("senderName", msg.senderName)
                            put("message", msg.message)
                            put("timestamp", msg.timestamp)
                        }
                        msgArray.put(mObj)
                    }
                    put("messages", msgArray)
                    
                    // Add known users
                    val usersObj = JSONObject()
                    currentState.knownUsers.forEach { (k, v) -> usersObj.put(k, v) }
                    put("users", usersObj)
                }
                
                MeshNetworkManager.meshRouter.routeLocalMessage(syncObj.toString())
                MeshNetworkManager.meshRouter.routeLocalMessage("{\"type\":\"sys_sync_request\"}")

                // Sync Uber-style 6-Digit PIN Gate status to newly connected Wi-Fi APK peer
                val pinGateObj = JSONObject().apply {
                    put("type", "sys_pin_gate")
                    put("pinRequired", currentState.isPrivateRoom)
                    put("roomPin", currentState.webSessionPin)
                }
                MeshNetworkManager.meshRouter.routeLocalMessage(pinGateObj.toString(), encrypt = false)
            }
            return
        } else if (json == "SYS_ROOM_CLOSED") {
            MeshNetworkManager._uiState.update { 
                it.copy(
                    isEmergencyMode = false,
                    messages = it.messages + ChatMessage(id = java.util.UUID.randomUUID().toString(), senderId = "System", senderName = "System", message = "The Host has closed the room. Disconnected.", timestamp = System.currentTimeMillis(), isFromMe = false)
                )
            }
            return
        } else if (json.startsWith("SYS_TRIGGER_SECONDARY_CLUSTER:")) {
            // Phase 3: Autonomous Cluster-of-Clusters Topology
            // If primary cluster saturated and this node is not hosting, trigger secondary cluster
            val currentState = MeshNetworkManager._uiState.value
            if (!currentState.isHotspotActive && !currentState.isWifiConnected) {
                Log.i("MeshService", "Triggering secondary cluster expansion (Cluster Beta)")
                DiagnosticLogger.log("Cluster Expansion", "Autonomous Hotspot", "Starting secondary hotspot to bridge saturated cluster", EventStatus.SUCCESS)
                MeshNetworkManager.hotspotManager?.startHotspot()
            }
            return
        }

        try {
            val obj = JSONObject(json)
            if (obj.has("type") && obj.getString("type") == "cluster_forward") {
                val targetNodeId = obj.getString("targetNodeId")
                val payload = obj.getString("payload")
                // If we are a bridge node and have a fast route to targetNodeId, forward immediately over Wi-Fi
                if (WifiClusterBridgeManager.hasFastWifiRoute(targetNodeId)) {
                    val fastIp = WifiClusterBridgeManager.getFastRouteIp(targetNodeId)
                    if (fastIp != null) {
                        MeshNetworkManager.wifiSocketManager?.broadcastPacket(payload)
                        Log.i("MeshService", "Bridge relay forwarded packet to target node $targetNodeId at $fastIp")
                    }
                }
                return
            }
            if (obj.has("type") && obj.getString("type") == "handshake") {
                val ssid = obj.optString("ssid", "")
                val pwd = obj.optString("pwd", "")
                val ip = obj.optString("ip", "192.168.49.1")
                val roomPin = obj.optString("roomPin", "").trim()
                val currentState = MeshNetworkManager._uiState.value
                val validPin = roomPin.takeIf { it.isNotBlank() && it != currentState.webSessionPin }

                if (currentState.autoJoinBeaconEnabled && ip.isNotBlank() && ip != "127.0.0.1" && ip != NetworkUtils.getLocalIpAddress()) {
                    MeshNetworkManager.wifiSocketManager?.connectToPeer(ip)
                }

                if (ssid == "5G_PROXIMITY" || ssid.isBlank()) {
                    if (validPin != null) {
                        MeshNetworkManager._uiState.value = currentState.copy(
                            discoveredRoomPin = validPin
                        )
                    }
                    return
                }

                MeshNetworkManager._uiState.value = currentState.copy(
                    discoveredHostSsid = ssid,
                    discoveredHostPwd = pwd,
                    discoveredHostIp = ip,
                    discoveredRoomPin = validPin ?: currentState.discoveredRoomPin
                )
                
                // BitChat-style BLE pulse beacon: Auto-join rooms without scanning QR if auto-join is enabled & room is public
                if (currentState.autoJoinBeaconEnabled && 
                    !currentState.isHotspotActive && 
                    !currentState.isWifiConnected && 
                    pwd != "PRIVATE") {
                    Log.i("MeshService", "BitChat pulse beacon received for $ssid - auto-joining...")
                    DiagnosticLogger.log("BLE Pulse Beacon", "Auto-Join", "Auto-joining mesh room $ssid without QR scan", EventStatus.SUCCESS)
                    MeshNetworkManager.hotspotManager?.connectToHotspot(ssid, pwd, ip)
                }
                return
            }
            val msg = MeshRouter.NetworkMessage(
                messageId = obj.getString("messageId"),
                senderId = obj.getString("senderId"),
                senderName = obj.optString("senderName", ""),
                ttl = obj.getInt("ttl"),
                payload = obj.getString("payload"),
                timestamp = obj.getLong("timestamp"),
                nonce = obj.optLong("nonce", 0L),
                signature = obj.optString("signature", ""),
                publicKey = obj.optString("publicKey", "")
            )
            MeshNetworkManager.meshRouter.processIncomingPacket(msg)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun handleWifiPeerDisconnected(disconnectedIp: String) {
        // Peer disconnect handled cleanly by WifiSocketManager
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "MeshChatServiceChannel",
                "MeshChat Background Service",
                NotificationManager.IMPORTANCE_LOW
 )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "PULSE_BLE_CHUNK" -> {
                val chunk = intent.getStringExtra("chunk")
                if (chunk != null) {
                    MeshNetworkManager.bleMeshManager?.pulseBleChunk(chunk)
                }
            }
            "ACTION_REFRESH_TRANSPORTS" -> {
                scope.launch {
                    try {
                        MeshNetworkManager.initialize(applicationContext)
                        MeshNetworkManager.bleMeshManager?.startScanning()
                        val pin = MeshNetworkManager.uiState.value.webSessionPin.ifBlank {
                            LifelineManager.loadOrInitSavedPin(applicationContext)
                        }
                        MeshNetworkManager.bleMeshManager?.updateWifiBridgeCredentials("5G_PROXIMITY", "", "", pin)
                        MeshNetworkManager.wifiSocketManager?.triggerImmediateDiscovery()
                        refreshLocalIpImmediately()
                        MeshNetworkManager._uiState.update { it.copy(isScanning = true, isConnected = true) }
                        Log.i("MeshForegroundService", "Transports refreshed immediately after permission grant")
                    } catch (e: Exception) {
                        Log.w("MeshForegroundService", "Transport refresh error: ${e.message}")
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        try {
            val cm = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            networkChangeCallback?.let { cm?.unregisterNetworkCallback(it) }
        } catch (e: Exception) {}
        networkChangeCallback = null
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (e: Exception) {}
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (e: Exception) {}
        wakeLock = null
        wifiLock = null
        // bitchat parity: best-effort LEAVE announce so peer tables prune promptly
        try {
            val n = MeshNetworkManager._uiState.value.localUserName
            com.aetherweb.app.PresenceManager.sendLeave(
                MeshNetworkManager.meshRouter,
                n.ifBlank { android.os.Build.MODEL }
            )
        } catch (e: Exception) {}
        com.aetherweb.app.PresenceManager.stopAnnouncer()
        scope.cancel()
        IntercomEngine.stop()
        MeshNetworkManager.hotspotManager?.stopHotspot()
        com.aetherweb.app.LocalDnsServer.stop()
        MeshNetworkManager.webServerManager?.stopServer()
        MeshNetworkManager.bleMeshManager?.stopScanning()
        MeshNetworkManager.bleMeshManager?.stopAdvertising()
        MeshNetworkManager.bleMeshManager?.releaseAutoThrottle()
        MeshNetworkManager.wifiSocketManager?.stop()
        super.onDestroy()
    }
}
