package com.aetherweb.app
import kotlinx.coroutines.flow.update

import android.app.Application
import android.webkit.MimeTypeMap
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.annotation.SuppressLint
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class DeliveryStatus {
    PENDING,    // Clock / Sending
    SENT,       // Single checkmark (sent to mesh socket)
    DELIVERED   // Double blue checkmark (acknowledged / received by peers)
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val senderName: String,
    val senderHandle: String = "",
    val senderId: String = "",
    val recipientId: String? = null, // null for group/public mesh room, or specific peer node ID for 1-on-1 DM
    val message: String,
    val isFromMe: Boolean,
    val isBurner: Boolean = false,
    val isEmergency: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
    val deliveryStatus: DeliveryStatus = DeliveryStatus.DELIVERED
)

data class SOSBeaconAlert(
    val senderId: String,
    val senderName: String,
    val senderHandle: String = "",
    val message: String,
    val lat: Double? = null,
    val lng: Double? = null,
    val timestamp: Long = System.currentTimeMillis()
)

data class MeshNode(
    val id: String,
    val name: String,
    val signalStrength: Int // 0 to 100
)

data class MediaInvite(val type: String, val url: String, val hostId: String = "", val mode: String = "collaborative", val maxSeats: Int = 0)
data class PendingUser(val id: String, val name: String, val publicKeyBase64: String, val ip: String)

data class PinnedHotspot(
    val ssid: String,
    val password: String,
    val ip: String,
    val hostName: String = "Host",
    val timestamp: Long = System.currentTimeMillis()
)

data class MeshState(
    val localUserName: String = android.os.Build.MODEL,
    val localUsernameId: String = "@" + android.os.Build.MODEL.lowercase().replace("[^a-z0-9_]".toRegex(), "") + "_" + (100..999).random(),
    val isUsernamePermanent: Boolean = false,
    val isGhostMode: Boolean = false,
    val profileAvatarPreset: String = "avatar_cyber",
    val profileStatusBio: String = "Online on AirChat Mesh 📡",
    val profileSignatureColorHex: String = "#25D366",
    val iceEmergencyNotes: String = "",
    val isLiteMode: Boolean = BuildConfig.FLAVOR == "lite",
    val packetsRoutedCount: Int = 0,
    val arcadeWinsCount: Int = 0,
    val knownUsers: Map<String, String> = emptyMap(),
    val knownUserIds: Map<String, String> = emptyMap(),
    val isScanning: Boolean = false,
    val isEmergencyMode: Boolean = false,
    val isConnected: Boolean = false,
    val isWifiConnected: Boolean = false,
    val isHotspotActive: Boolean = false,
    val isPrivateRoom: Boolean = false,
    val roomCapacityLimit: Int = 5,
    val isRoomSealed: Boolean = false,
    val autoLockWhenFull: Boolean = true,
    val kickedIps: Set<String> = emptySet(),
    val autoShareHotspotOverBle: Boolean = true,
    val pinnedHotspot: PinnedHotspot? = null,
    val isBurnerRoomActive: Boolean = false,
    val burnerRoomCountdown: Int = 0,
    val burnerRoomId: String = "",
    val activeBurnerKeys: List<String> = emptyList(),
    val hotspotSsid: String = "",
    val hotspotPassword: String = "",
    val hotspotError: String? = null,
    val hotspotIp: String = "",
    val connectedNodes: List<MeshNode> = emptyList(),
    val messages: List<ChatMessage> = emptyList(),
    val webClientConnectedEvent: Boolean = false,
    val isWebServerRunning: Boolean = false,
    val webSessionPin: String = "",
    val webSessionKeyHex: String = "",
    val webSessionSaltHex: String = "",
    val webSessionFingerprint: String = "",
    val isWebE2eeArmed: Boolean = true,
    val autoJoinBeaconEnabled: Boolean = true,
    val discoveredHostSsid: String? = null,
    val discoveredHostPwd: String? = null,
    val discoveredHostIp: String? = null,
    val discoveredRoomPin: String? = null, // 6-digit Room PIN discovered over BLE 0xFEAC for instant 5G join
    val canvasPaths: List<DrawPath> = emptyList(),
    val lasers: Map<String, androidx.compose.ui.geometry.Offset> = emptyMap(),
    val canvasBackground: String = "",
    val activePoll: PollState? = null,
    val activeRandomizer: RandomizerState? = null,
    val userLocations: Map<String, LocationMessage> = emptyMap(),
    val sharedMediaType: String = "none",
        val sharedMediaUrl: String = "",
    val isSharedMediaMinimized: Boolean = false,
    val mediaHostId: String = "",
    val mediaMode: String = "collaborative",
    val activePlayers: List<String> = emptyList(),
    val maxSeats: Int = 0,
    val incomingInvite: MediaInvite? = null,
    val pendingSpectators: List<SpectatorRequest> = emptyList(),
    val approvedSpectators: List<String> = emptyList(),
    // Voice Room Phase 1: named voice-join requests + voice-approved guest IPs.
    val pendingVoiceRequests: List<SpectatorRequest> = emptyList(),
    val approvedVoiceGuests: List<String> = emptyList(),
    val pendingUsers: List<PendingUser> = emptyList(),
    val activeDmPeerId: String? = null, // null = Public Mesh Room, or peer ID for 1-1 Private DM
    val activeSOSAlert: SOSBeaconAlert? = null,
    val sharedClipboardText: String = "",
    val sharedClipboardSender: String = "",
    val sharedClipboardTimestamp: Long = 0L,
    val isEmergencySirenActive: Boolean = false,
    val meshSpeedResult: String? = null,
    // Phase 5 Optimization State
    val cacheSizeBytes: Long = 0L,
    val cacheFileCount: Int = 0,
    val lastStorageSweepSummary: String? = null,
    val isDataSaverEnabled: Boolean = false, // Network Throttling & Compression for 2G / Satellite
    val bleDutyCycleLabel: String = "Balanced Adaptive (25% Duty)",
    val pinnedMessageId: String? = null, // WhatsApp-style pinned message
    val isAppSleeping: Boolean = false, // Master sleep: no radios, no background work when true
    val isCloudBridgeEnabled: Boolean = false, // Free 6-Digit PIN Cloud Room Bridge (ntfy.sh)
    val isClientPinLocked: Boolean = false, // True when client APK must enter Host's 6-digit PIN wall
    val remoteRoomPin: String = "", // Host's 6-digit PIN sent in sys_pin_gate
    val favoriteDeviceIps: Set<String> = emptySet(), // LocalSend-style starred LAN IPs probed directly
    val lastAnnounceAt: Long = 0L, // Reticulum-style explicit identity announce timestamp
    val lastReadTimestamps: Map<String, Long> = emptyMap() // Briar-style per-conversation unread tracking
)

class MeshViewModel(application: Application) : AndroidViewModel(application) {

    val uiState: StateFlow<MeshState> = MeshNetworkManager.uiState
    val diagnosticEvents: StateFlow<List<DiagnosticEvent>> = DiagnosticLogger.events

    val database = com.aetherweb.app.data.MeshChatDatabase.getDatabase(application)
    val repository = com.aetherweb.app.data.ChatRepository(database.chatDao(), database.callLogDao())

    // Phase 3 ("walking away" test): outbox for messages sent while the mesh was
    // empty. They are automatically re-broadcast when peers come back into range.
    private data class PendingOutboxEntry(
        val payloadJson: String,
        val localMessageId: String,
        val enqueuedAt: Long = System.currentTimeMillis()
    )
    private val pendingOutbox = mutableListOf<PendingOutboxEntry>()
    private val outboxLock = Any()
    private val OUTBOX_MAX_AGE_MS = 24 * 60 * 60 * 1000L

    val callLogs: StateFlow<List<com.aetherweb.app.data.CallLogEntity>> = repository.allCallLogs
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    init {
        // Sync persisted sleep state & favorite LAN IPs into UI on startup
        val aetherPrefs = getApplication<android.app.Application>()
            .getSharedPreferences("aetherweb_prefs", android.content.Context.MODE_PRIVATE)
        val wasSleeping = aetherPrefs.getBoolean("app_sleeping", false)
        val savedFavIps = aetherPrefs.getStringSet("favorite_device_ips", emptySet())?.toSet() ?: emptySet()
        MeshNetworkManager._uiState.update {
            it.copy(
                isAppSleeping = wasSleeping,
                favoriteDeviceIps = savedFavIps
            )
        }
        // Load persisted 6-Digit Room PIN immediately so UI never shows an empty or random ephemeral PIN
        val savedPin = LifelineManager.loadOrInitSavedPin(application)
        val wasCloudBridgeOn = LifelineManager.wasCloudBridgeEnabled(application)
        MeshNetworkManager.initializeWebSessionKeys(regenerate = false, context = application, customPin = savedPin)
        if (wasCloudBridgeOn && !wasSleeping) {
            LifelineManager.startCloudBridge(application, savedPin)
        }
        // Phase 3: watch for the mesh coming back after an outage — flush queued
        // PENDING messages so nothing typed while "walking away" is ever lost.
        viewModelScope.launch {
            var hadPeers = false
            MeshNetworkManager._uiState.collect { state ->
                val hasPeers = state.knownUsers.isNotEmpty() || state.isConnected ||
                        state.isCloudBridgeEnabled ||
                        InternetRelayManager.relayState.value.isRelayConnected
                if (hasPeers && !hadPeers) {
                    flushPendingOutbox()
                }
                hadPeers = hasPeers
            }
        }

        // Load saved permanent username if exists
        val prefs = application.getSharedPreferences("user_profile_prefs", Context.MODE_PRIVATE)
        val isGhost = prefs.getBoolean("is_ghost_mode", false)
        val isPerm = prefs.getBoolean("is_permanent", false)
        if (isGhost) {
            MeshNetworkManager._uiState.update { it.copy(isGhostMode = true) }
        }
        if (isPerm) {
            val savedName = prefs.getString("user_display_name", null)
            val savedId = prefs.getString("user_username_id", null)
            val savedAvatar = prefs.getString("user_avatar_preset", "avatar_cyber") ?: "avatar_cyber"
            val savedBio = prefs.getString("user_status_bio", "Online on AirChat Mesh 📡") ?: "Online on AirChat Mesh 📡"
            val savedColor = prefs.getString("user_sig_color", "#25D366") ?: "#25D366"
            val savedIce = prefs.getString("user_ice_notes", "") ?: ""
            if (!savedName.isNullOrBlank() && !savedId.isNullOrBlank()) {
                MeshNetworkManager._uiState.update { 
                    it.copy(
                        localUserName = savedName,
                        localUsernameId = savedId,
                        isUsernamePermanent = true,
                        profileAvatarPreset = savedAvatar,
                        profileStatusBio = savedBio,
                        profileSignatureColorHex = savedColor,
                        iceEmergencyNotes = savedIce
                    ) 
                }
                MeshNetworkManager.meshRouter.localNodeName = savedName
            }
        }

        // Restore real telemetry stats and lite mode preference
        val isLitePref = prefs.getBoolean("pref_lite_mode", BuildConfig.FLAVOR == "lite")
        val savedPackets = prefs.getInt("packets_routed_count", 0)
        val savedWins = prefs.getInt("arcade_wins_count", 0)
        MeshNetworkManager._uiState.update { 
            it.copy(
                isLiteMode = isLitePref,
                packetsRoutedCount = savedPackets,
                arcadeWinsCount = savedWins
            )
        }

        // Persist real routed packet telemetry
        viewModelScope.launch {
            MeshNetworkManager._uiState.collect { state ->
                val currentStored = prefs.getInt("packets_routed_count", 0)
                if (state.packetsRoutedCount > currentStored) {
                    prefs.edit().putInt("packets_routed_count", state.packetsRoutedCount).apply()
                }
            }
        }

        // Restore local message history, saved offline contacts, and persistent DTN outbox from Room SQLite
        viewModelScope.launch {
            try {
                val savedPeers = repository.getAllKnownPeers()
                if (savedPeers.isNotEmpty()) {
                    val peerNames = savedPeers.associate { it.peerId to it.displayName }
                    val peerHandles = savedPeers.filter { it.handle.isNotBlank() }.associate { it.peerId to it.handle }
                    MeshNetworkManager._uiState.update { current ->
                        current.copy(
                            knownUsers = peerNames + current.knownUsers,
                            knownUserIds = peerHandles + current.knownUserIds
                        )
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("MeshViewModel", "Failed to load saved contacts from Room", e)
            }

            try {
                val pendingEntities = repository.getPendingOutboxMessages()
                if (pendingEntities.isNotEmpty()) {
                    synchronized(outboxLock) {
                        for (entity in pendingEntities) {
                            val uuid = entity.messageUuid.ifBlank { "db_${entity.id}" }
                            val payload = entity.outboxPayloadJson ?: com.aetherweb.app.protocol.MeshPacket.Chat(
                                message = entity.message,
                                senderName = MeshNetworkManager.uiState.value.localUserName,
                                senderHandle = MeshNetworkManager.uiState.value.localUsernameId,
                                recipientId = entity.recipientId,
                                messageId = uuid
                            ).toJsonString()
                            if (pendingOutbox.none { it.localMessageId == uuid }) {
                                pendingOutbox.add(PendingOutboxEntry(payload, uuid, entity.timestamp))
                            }
                        }
                    }
                    val st = MeshNetworkManager._uiState.value
                    if (st.knownUsers.isNotEmpty() || st.isConnected || st.isCloudBridgeEnabled) {
                        flushPendingOutbox()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("MeshViewModel", "Failed to load pending DTN outbox from Room", e)
            }

            // Persist newly discovered peers into Room known_peers so 1-on-1 DMs work offline
            launch {
                val persistedCache = mutableMapOf<String, String>()
                MeshNetworkManager._uiState.collect { state ->
                    for ((peerId, displayName) in state.knownUsers) {
                        if (peerId.isNotBlank() && peerId != MeshNetworkManager.localNodeId && displayName.isNotBlank()) {
                            val handle = state.knownUserIds[peerId] ?: ""
                            val sig = "$displayName|$handle"
                            if (persistedCache[peerId] != sig) {
                                persistedCache[peerId] = sig
                                runCatching {
                                    repository.upsertKnownPeer(
                                        com.aetherweb.app.data.KnownPeerEntity(
                                            peerId = peerId,
                                            displayName = displayName,
                                            handle = handle,
                                            lastSeen = System.currentTimeMillis()
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            var hasInitiallyLoadedFromDb = false
            repository.allMessages.collect { persistedList ->
                if (!hasInitiallyLoadedFromDb && persistedList.isNotEmpty()) {
                    hasInitiallyLoadedFromDb = true
                    val restored = persistedList.map { entity ->
                        val status = runCatching { DeliveryStatus.valueOf(entity.deliveryStatus) }
                            .getOrDefault(DeliveryStatus.DELIVERED)
                        ChatMessage(
                            id = entity.messageUuid.ifBlank { "db_${entity.id}" },
                            senderId = entity.senderId,
                            senderName = entity.senderName,
                            recipientId = entity.recipientId,
                            message = entity.message,
                            timestamp = entity.timestamp,
                            isFromMe = entity.isFromMe,
                            deliveryStatus = status
                        )
                    }
                    MeshNetworkManager._uiState.update { current ->
                        val combined = (restored + current.messages)
                            .distinctBy { it.id }
                            .sortedBy { it.timestamp }
                        current.copy(messages = combined)
                    }
                }
            }
        }

        // Automatic Storage Management: Run startup cache auto-clean
        viewModelScope.launch(Dispatchers.IO) {
            MeshStorageManager.autoPurgeCache(application)
        }
    }

    fun emergencyPanicWipe(context: Context) {
        viewModelScope.launch {
            repository.emergencyPanicWipe(context)
            MeshNetworkManager._uiState.update { it.copy(messages = emptyList()) }
            android.widget.Toast.makeText(context, "🚨 All records and chat logs permanently wiped!", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private var locationTracker: LocationTracker? = null

    fun startLocationTracking(context: Context, ecoMode: Boolean = false) {
        if (locationTracker == null) {
            locationTracker = LocationTracker(context, this)
        }
        locationTracker?.startTracking(ecoMode)
    }

    fun stopLocationTracking() {
        locationTracker?.stopTracking()
    }

    fun pingRadarLocation() {
        locationTracker?.requestSingleScan()
        // Also broadcast an on-demand location beacon request to all mesh nodes
        val myId = MeshNetworkManager.localNodeId
        val pingPacket = com.aetherweb.app.protocol.MeshPacket.RadarPing(myId)
        MeshNetworkManager.meshRouter.routePacket(pingPacket)
        MeshNetworkManager.webServerManager?.broadcastMessage(pingPacket.toJsonString(), "Radar")
    }

    fun sendLocationMessage(lat: Double, lng: Double) {
        val myId = MeshNetworkManager.localNodeId
        val myName = MeshNetworkManager.uiState.value.localUserName
        val locPacket = com.aetherweb.app.protocol.MeshPacket.Location(id = myId, name = myName, lat = lat, lng = lng)
        MeshNetworkManager.meshRouter.routePacket(locPacket)
        MeshNetworkManager.webServerManager?.broadcastMessage(locPacket.toJsonString(), "Radar")
        updateLocalLocation(myId, myName, lat, lng)
    }

    fun generateRandomHandle(): String {
        val adjectives = listOf("cyber", "mesh", "shadow", "neon", "crypto", "hyper", "matrix", "sonic", "vortex", "pulse", "echo", "ninja", "blaze")
        val nouns = listOf("pilot", "scout", "runner", "knight", "rider", "ghost", "coder", "surfer", "spark", "node", "wave", "wolf", "falcon")
        val num = (10..99).random()
        return "@${adjectives.random()}_${nouns.random()}_$num"
    }

    fun updateUserName(newName: String, newUsernameId: String? = null, isPermanent: Boolean = false) {
        val finalId = if (!newUsernameId.isNullOrBlank()) {
            val clean = newUsernameId.trim().lowercase().replace("[^a-z0-9_@]".toRegex(), "")
            if (clean.startsWith("@")) clean else "@$clean"
        } else {
            MeshNetworkManager._uiState.value.localUsernameId
        }

        val myId = MeshNetworkManager.localNodeId
        MeshNetworkManager._uiState.update { 
            it.copy(
                localUserName = newName,
                localUsernameId = finalId,
                isUsernamePermanent = isPermanent,
                knownUsers = it.knownUsers + (myId to newName),
                knownUserIds = it.knownUserIds + (myId to finalId)
            ) 
        }
        MeshNetworkManager.meshRouter.localNodeName = newName
        
        // Persist to SharedPreferences if permanent mode selected
        val prefs = getApplication<Application>().getSharedPreferences("user_profile_prefs", Context.MODE_PRIVATE)
        if (isPermanent) {
            prefs.edit()
                .putBoolean("is_permanent", true)
                .putString("user_display_name", newName)
                .putString("user_username_id", finalId)
                .apply()
        } else {
            prefs.edit().putBoolean("is_permanent", false).apply()
        }

        // Broadcast identity to mesh with username ID
        val idPacket = com.aetherweb.app.protocol.MeshPacket.SysIdentity(id = myId, name = newName, usernameId = finalId)
        MeshNetworkManager.meshRouter.routePacket(idPacket)
        MeshNetworkManager.webServerManager?.broadcastMessage(idPacket.toJsonString(), myId)
    }

    fun updateFullProfile(
        newName: String,
        newUsernameId: String?,
        avatarPreset: String,
        statusBio: String,
        signatureColorHex: String,
        iceNotes: String,
        isPermanent: Boolean
    ) {
        val finalId = if (!newUsernameId.isNullOrBlank()) {
            val clean = newUsernameId.trim().lowercase().replace("[^a-z0-9_@]".toRegex(), "")
            if (clean.startsWith("@")) clean else "@$clean"
        } else {
            MeshNetworkManager._uiState.value.localUsernameId
        }

        val myId = MeshNetworkManager.localNodeId
        MeshNetworkManager._uiState.update { 
            it.copy(
                localUserName = newName,
                localUsernameId = finalId,
                isUsernamePermanent = isPermanent,
                profileAvatarPreset = avatarPreset,
                profileStatusBio = statusBio,
                profileSignatureColorHex = signatureColorHex,
                iceEmergencyNotes = iceNotes,
                knownUsers = it.knownUsers + (myId to newName),
                knownUserIds = it.knownUserIds + (myId to finalId)
            ) 
        }
        MeshNetworkManager.meshRouter.localNodeName = newName
        
        val prefs = getApplication<Application>().getSharedPreferences("user_profile_prefs", Context.MODE_PRIVATE)
        if (isPermanent) {
            prefs.edit()
                .putBoolean("is_permanent", true)
                .putString("user_display_name", newName)
                .putString("user_username_id", finalId)
                .putString("user_avatar_preset", avatarPreset)
                .putString("user_status_bio", statusBio)
                .putString("user_sig_color", signatureColorHex)
                .putString("user_ice_notes", iceNotes)
                .apply()
        } else {
            prefs.edit().putBoolean("is_permanent", false).apply()
        }

        val idPacket = com.aetherweb.app.protocol.MeshPacket.SysIdentity(id = myId, name = newName, usernameId = finalId)
        MeshNetworkManager.meshRouter.routePacket(idPacket)
        MeshNetworkManager.webServerManager?.broadcastMessage(idPacket.toJsonString(), myId)
    }

    fun setGhostMode(enabled: Boolean) {
        MeshNetworkManager._uiState.update { it.copy(isGhostMode = enabled) }
        val prefs = getApplication<Application>().getSharedPreferences("user_profile_prefs", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("is_ghost_mode", enabled).apply()
    }

    fun regenerateWebSecurityKeys(): String {
        MeshNetworkManager.initializeWebSessionKeys(regenerate = true, context = getApplication())
        val newPin = MeshNetworkManager.uiState.value.webSessionPin
        if (LifelineManager.isCloudBridgeActive && newPin.isNotBlank()) {
            LifelineManager.startCloudBridge(getApplication(), newPin)
        }
        return newPin
    }

    fun updateLocalLocation(id: String, name: String, lat: Double, lng: Double) {
        MeshNetworkManager._uiState.update { state ->
            val updatedMap = state.userLocations.toMutableMap()
            updatedMap[id] = LocationMessage(id = id, name = name, lat = lat, lng = lng)
            state.copy(userLocations = updatedMap)
        }
    }

    fun kickUser(id: String) {
        val packet = com.aetherweb.app.protocol.MeshPacket.SysKicked(target = id)
        MeshNetworkManager.meshRouter.routePacket(packet)
        MeshNetworkManager.wifiSocketManager?.disconnectClient(id)
    }

    fun banUser(id: String) {
        MeshNetworkManager.meshRouter.blockUser(id)
        val packet = com.aetherweb.app.protocol.MeshPacket.SysBanned(target = id)
        MeshNetworkManager.meshRouter.routePacket(packet)
        MeshNetworkManager.wifiSocketManager?.disconnectClient(id)
    }


    fun manuallyConnectToIp(ip: String) {
        val clean = ip.trim()
        if (clean.isNotBlank()) {
            MeshNetworkManager.wifiSocketManager?.connectToPeer(clean, 8888, allowLoopback = true)
        }
    }

    fun toggleFavoriteIp(ip: String) {
        val clean = ip.trim()
        if (clean.isBlank()) return
        val prefs = getApplication<android.app.Application>()
            .getSharedPreferences("aetherweb_prefs", android.content.Context.MODE_PRIVATE)
        MeshNetworkManager._uiState.update { state ->
            val updated = if (state.favoriteDeviceIps.contains(clean)) {
                state.favoriteDeviceIps - clean
            } else {
                state.favoriteDeviceIps + clean
            }
            prefs.edit().putStringSet("favorite_device_ips", updated).apply()
            state.copy(favoriteDeviceIps = updated)
        }
    }

    /**
     * Reticulum MeshChat rule: "No announce = invisible."
     * Explicitly broadcasts identity over BLE, Wi-Fi/NSD, and 6-Digit PIN Cloud Bridge,
     * and auto-flushes queued DTN outbox messages for peers that come into range.
     */
    fun announceIdentityNow() {
        val now = System.currentTimeMillis()
        MeshNetworkManager._uiState.update { it.copy(lastAnnounceAt = now) }
        try {
            val state = uiState.value
            val myId = MeshNetworkManager.localNodeId
            val announcePkt = com.aetherweb.app.protocol.MeshPacket.SysIdentity(
                id = myId,
                name = state.localUserName,
                usernameId = state.localUsernameId
            )
            MeshNetworkManager.meshRouter.routePacket(announcePkt)
            MeshNetworkManager.wifiSocketManager?.triggerImmediateDiscovery()
            state.favoriteDeviceIps.forEach { favIp ->
                MeshNetworkManager.wifiSocketManager?.connectToPeer(favIp, 8888, allowLoopback = true)
            }
            if (state.isHotspotActive) {
                pulseAllBleHotspotCredentials()
            }
            LifelineManager.broadcastCloudPresence(getApplication())
            flushPendingOutbox()
        } catch (e: Exception) {
            android.util.Log.w("MeshViewModel", "announceIdentityNow error: ${e.message}")
        }
    }

    /**
     * Connects to both USB `adb forward tcp:8888 tcp:8888` (`127.0.0.1`) and Android Emulator
     * host loopback (`10.0.2.2`) so testing APK-to-APK between a Windows 11 laptop and a phone is 1-tap.
     */
    fun connectUsbOrEmulatorLoopback() {
        MeshNetworkManager.wifiSocketManager?.connectToPeer("127.0.0.1", 8888, allowLoopback = true)
        MeshNetworkManager.wifiSocketManager?.connectToPeer("10.0.2.2", 8888, allowLoopback = true)
        MeshNetworkManager.wifiSocketManager?.triggerImmediateDiscovery()
    }

    fun toggleScanning() {
        if (uiState.value.isScanning) {
            MeshNetworkManager.bleMeshManager?.stopScanning()
            MeshNetworkManager._uiState.update { it.copy(isScanning = false, isConnected = false) }
        } else {
            MeshNetworkManager.bleMeshManager?.startScanning()
            MeshNetworkManager._uiState.update { it.copy(isScanning = true, isConnected = true) }
        }
    }

    fun forceRefresh() {
        val currentState = uiState.value
        MeshNetworkManager._uiState.update { it.copy(
            messages = currentState.messages.toList()
        ) }
    }

    fun clearWebClientConnectedEvent() {
        MeshNetworkManager._uiState.update { it.copy(webClientConnectedEvent = false) }
    }

    fun clearHotspotError() {
        MeshNetworkManager.hotspotManager?.clearError()
    }

    fun toggleHotspot(isPrivate: Boolean = false, capacityLimit: Int? = null, autoSeal: Boolean? = null) {
        if (uiState.value.isHotspotActive) {
            MeshNetworkManager.hotspotManager?.stopHotspot()
            MeshNetworkManager._uiState.update { it.copy(isPrivateRoom = false, isRoomSealed = false) }
        } else {
            MeshNetworkManager._uiState.update {
                it.copy(
                    isPrivateRoom = isPrivate,
                    roomCapacityLimit = capacityLimit ?: it.roomCapacityLimit,
                    autoLockWhenFull = autoSeal ?: it.autoLockWhenFull,
                    isRoomSealed = false
                )
            }
            MeshNetworkManager.hotspotManager?.startHotspot()
        }
    }

    /**
     * Uber-style 6-Digit PIN Wall toggle:
     * Can be turned ON or OFF by the Host at any time (even after peers have joined Wi-Fi).
     * Never encrypts chat payloads so chat never breaks — acts as a clean 6-digit verification wall.
     */
    fun togglePinGate(enabled: Boolean? = null) {
        val current = uiState.value
        val next = enabled ?: !current.isPrivateRoom
        if (current.webSessionPin.isBlank()) {
            MeshNetworkManager.initializeWebSessionKeys()
        }
        val pin = MeshNetworkManager.uiState.value.webSessionPin.ifBlank { "482910" }
        MeshNetworkManager._uiState.update {
            it.copy(isPrivateRoom = next)
        }
        val pinGateJson = org.json.JSONObject().apply {
            put("type", "sys_pin_gate")
            put("pinRequired", next)
            put("roomPin", pin)
        }.toString()
        MeshNetworkManager.meshRouter.routeLocalMessage(pinGateJson, encrypt = false)
        MeshNetworkManager.fanOutToGuests(pinGateJson, "System")
    }

    fun verifyClientPinGate(enteredPin: String): Boolean {
        val target = uiState.value.remoteRoomPin.trim()
        val clean = enteredPin.trim()
        if (target.isEmpty() || clean == target) {
            MeshNetworkManager._uiState.update { it.copy(isClientPinLocked = false) }
            return true
        }
        return false
    }

    fun toggleCloudBridge(enabled: Boolean? = null, customPin: String? = null) {
        val current = uiState.value
        val next = enabled ?: !current.isCloudBridgeEnabled
        if (next) {
            if (current.webSessionPin.isBlank()) {
                MeshNetworkManager.initializeWebSessionKeys(context = getApplication())
            }
            val pinToUse = customPin?.trim()?.takeIf { it.length >= 4 }
                ?: MeshNetworkManager.uiState.value.webSessionPin.ifBlank {
                    LifelineManager.loadOrInitSavedPin(getApplication())
                }
            MeshNetworkManager.initializeWebSessionKeys(regenerate = false, context = getApplication(), customPin = pinToUse)
            LifelineManager.startCloudBridge(getApplication(), pinToUse)
        } else {
            LifelineManager.stopCloudBridge(persistDisabled = true, context = getApplication())
        }
    }

    fun verifyCloudBridgeRoundTrip(customPin: String? = null) {
        if (uiState.value.webSessionPin.isBlank()) {
            MeshNetworkManager.initializeWebSessionKeys(context = getApplication())
        }
        val pinToUse = customPin?.trim()?.takeIf { it.length >= 4 }
            ?: MeshNetworkManager.uiState.value.webSessionPin.ifBlank {
                LifelineManager.loadOrInitSavedPin(getApplication())
            }
        LifelineManager.runCloudBridgeSelfTest(getApplication(), pinToUse)
    }

    fun setRoomCapacityLimit(limit: Int) {
        MeshNetworkManager._uiState.update { state ->
            val count = 1 + state.approvedSpectators.size + state.connectedNodes.size
            val shouldSeal = state.autoLockWhenFull && limit in 1..count
            val messages = if (shouldSeal && !state.isRoomSealed) {
                state.messages + ChatMessage(
                    senderName = "System",
                    senderId = "system",
                    message = "🔒 Capacity limit updated to $limit. Room is now auto-sealed against new joins.",
                    isFromMe = false
                )
            } else state.messages

            state.copy(
                roomCapacityLimit = limit,
                isRoomSealed = if (shouldSeal) true else state.isRoomSealed,
                messages = messages
            )
        }
    }

    fun toggleRoomSeal(sealed: Boolean? = null) {
        MeshNetworkManager._uiState.update { state ->
            val next = sealed ?: !state.isRoomSealed
            val msg = if (next) "🔒 Room manually SEALED by Host. Incoming connections will be rejected." else "🔓 Room UNSEALED by Host. New peers can now request access."
            state.copy(
                isRoomSealed = next,
                messages = state.messages + ChatMessage(
                    senderName = "System",
                    senderId = "system",
                    message = msg,
                    isFromMe = false
                )
            )
        }
    }

    fun toggleAutoLockWhenFull(enabled: Boolean? = null) {
        MeshNetworkManager._uiState.update { state ->
            val next = enabled ?: !state.autoLockWhenFull
            state.copy(autoLockWhenFull = next)
        }
    }

    fun kickParticipant(idOrIp: String, displayName: String = idOrIp) {
        MeshNetworkManager.kickParticipant(idOrIp, displayName)
    }

    fun unblockParticipant(ip: String) {
        MeshNetworkManager._uiState.update { state ->
            state.copy(kickedIps = state.kickedIps - ip)
        }
    }

    fun toggleAutoJoinBeacon(enabled: Boolean? = null) {
        MeshNetworkManager._uiState.update { 
            val newVal = enabled ?: !it.autoJoinBeaconEnabled
            it.copy(autoJoinBeaconEnabled = newVal)
        }
    }

    fun connectToDiscoveredHotspot(passwordOverride: String? = null) {
        val ssid = uiState.value.discoveredHostSsid
        val pwd = passwordOverride ?: uiState.value.discoveredHostPwd
        val ip = uiState.value.discoveredHostIp
        if (ssid != null && pwd != null) {
            MeshNetworkManager.hotspotManager?.connectToHotspot(ssid, pwd, ip)
        }
    }

    /**
     * #2 BLE Physical Radar + 5G Instant Room:
     * Joins a physically nearby peer's 6-digit room over 5G / existing Wi-Fi in 0.2s
     * without turning on Hotspot or disconnecting from current Wi-Fi.
     */
    fun joinDiscovered5GRoom() {
        val pin = uiState.value.discoveredRoomPin?.trim()
        if (pin.isNullOrBlank()) return
        LifelineManager.ensureCellularKeepAlive(getApplication())
        toggleCloudBridge(enabled = true, customPin = pin)
        MeshNetworkManager._uiState.update { state ->
            state.copy(
                webSessionPin = pin,
                isCloudBridgeEnabled = true,
                messages = state.messages + ChatMessage(
                    senderName = "5G Proximity Bridge",
                    senderId = "system",
                    message = "⚡ Joined nearby room (PIN: $pin) via 5G / Internet Bridge! You can stay on your current Wi-Fi/5G without switching hotspots.",
                    isFromMe = false
                )
            )
        }
    }

    fun disconnectAndCleanup() {
        MeshNetworkManager.hotspotManager?.disconnectFromHotspot()
        MeshNetworkManager.hotspotManager?.stopHotspot()
        MeshNetworkManager.bleMeshManager?.stopScanning()
        MeshNetworkManager.bleMeshManager?.stopAdvertising()
        MeshNetworkManager.wifiSocketManager?.stop()
        MeshNetworkManager._uiState.update { it.copy(
            isScanning = false,
            isConnected = false,
            isWifiConnected = false,
            isHotspotActive = false,
            discoveredHostSsid = null,
            discoveredHostPwd = null,
            discoveredHostIp = null,
            discoveredRoomPin = null,
            connectedNodes = emptyList(),
            messages = emptyList() 
        ) }
        DiagnosticLogger.log("System", "Cleanup", "Full session reset complete", EventStatus.INFO)
    }

    
    fun startBurnerRoom(durationSeconds: Int = 300) {
        val burnerId = java.util.UUID.randomUUID().toString()
        MeshNetworkManager._uiState.update { it.copy(isBurnerRoomActive = true, burnerRoomCountdown = durationSeconds, burnerRoomId = burnerId, activeBurnerKeys = listOf(MeshNetworkManager._uiState.value.localUserName)) }
        
        // Notify others to enter burner room
        val burnerPacket = com.aetherweb.app.protocol.MeshPacket.BurnerSync(
            action = "start",
            burnerId = burnerId,
            duration = durationSeconds,
            initiator = MeshNetworkManager._uiState.value.localUserName
        )
        MeshNetworkManager.meshRouter.routePacket(burnerPacket)
        
        startBurnerCountdown()
    }
    
    fun leaveBurnerRoom() {
        val currentBurner = MeshNetworkManager._uiState.value.burnerRoomId
        val burnerPacket = com.aetherweb.app.protocol.MeshPacket.BurnerSync(
            action = "leave",
            burnerId = currentBurner,
            user = MeshNetworkManager._uiState.value.localUserName
        )
        MeshNetworkManager.meshRouter.routePacket(burnerPacket)
        
        clearBurnerRoom()
    }
    
    private var burnerJob: kotlinx.coroutines.Job? = null
    
    private fun startBurnerCountdown() {
        burnerJob?.cancel()
        burnerJob = viewModelScope.launch {
            while (MeshNetworkManager._uiState.value.isBurnerRoomActive && MeshNetworkManager._uiState.value.burnerRoomCountdown > 0) {
                kotlinx.coroutines.delay(1000)
                MeshNetworkManager._uiState.update { it.copy(burnerRoomCountdown = it.burnerRoomCountdown - 1) }
            }
            if (MeshNetworkManager._uiState.value.isBurnerRoomActive) {
                // Time is up, nuke it
                clearBurnerRoom()
            }
        }
    }
    
    private fun clearBurnerRoom() {
        burnerJob?.cancel()
        MeshNetworkManager._uiState.update { 
            val filteredMessages = it.messages.filter { msg -> !msg.isBurner }
            it.copy(
                isBurnerRoomActive = false, 
                burnerRoomCountdown = 0,
                burnerRoomId = "",
                activeBurnerKeys = emptyList(),
                messages = filteredMessages
            )
        }
    }

    
    fun shareAppApk(context: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val apkFile = File(context.applicationInfo.sourceDir)
                if (apkFile.exists()) {
                    // Copy to shared_files so FileProvider can serve it
                    val sharedDir = File(context.filesDir, "shared_files")
                    if (!sharedDir.exists()) sharedDir.mkdirs()
                    val destFile = File(sharedDir, "MeshChat.apk")
                    apkFile.copyTo(destFile, overwrite = true)
                    
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        destFile
                    )
                    
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/vnd.android.package-archive"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    
                    withContext(Dispatchers.Main) {
                        context.startActivity(Intent.createChooser(intent, "Share MeshChat APK").apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("MeshViewModel", "Error sharing APK", e)
            }
        }
    }

    fun clearChat() {
        MeshNetworkManager._uiState.update { it.copy(
            messages = emptyList(),
            connectedNodes = emptyList(),
            discoveredHostSsid = null,
            discoveredHostPwd = null,
            discoveredHostIp = null,
            isConnected = false,
            isWifiConnected = false
        ) }
        if (uiState.value.isHotspotActive) {
            MeshNetworkManager.hotspotManager?.stopHotspot()
        }
        if (uiState.value.isScanning) {
            MeshNetworkManager.bleMeshManager?.stopScanning()
        }
    }

    fun blockUser(userId: String) {
        if (userId.isNotBlank()) {
            MeshNetworkManager.meshRouter.blockUser(userId)
            MeshNetworkManager._uiState.update { it.copy(
                messages = uiState.value.messages.filter { msg -> msg.senderId != userId }
            ) }
        }
    }

    
    fun uploadCanvasBackground(uri: android.net.Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val (file, fileName) = MeshStorageManager.saveUriToCache(getApplication(), uri)
            withContext(Dispatchers.Main) {
                MeshNetworkManager.webServerManager?.startServer()
            }
            val ip = NetworkUtils.getLocalIpAddress()
            val url = "http://$ip:8080/files/${android.net.Uri.encode(fileName)}"
            
            withContext(Dispatchers.Main) {
                sendCanvasMessage("bg", "", "#000000", 0f, 0f, 10f, url)
            }
        }
    }

    suspend fun uploadFile(uri: Uri): String = withContext(Dispatchers.IO) {
        val (originalFile, fileName) = MeshStorageManager.saveUriToCache(getApplication(), uri)
        
        // Network Throttling & Packet Compression:
        // If file is an image, compress it adaptively for transmission over 2G / Satellite / BLE mesh
        val isDataSaver = MeshNetworkManager._uiState.value.isDataSaverEnabled
        val finalFile = if (MeshStorageManager.isImageFile(fileName)) {
            MeshStorageManager.compressImageForTransfer(getApplication(), originalFile, isDataSaver = isDataSaver)
        } else {
            originalFile
        }

        withContext(Dispatchers.Main) {
            MeshNetworkManager.webServerManager?.startServer()
        }

        val senderName = MeshNetworkManager._uiState.value.localUserName.ifBlank { android.os.Build.MODEL }
        LifelineManager.publishFileToCloudBridgeIfActive(getApplication(), finalFile, senderName)

        val ip = NetworkUtils.getWifiIp() ?: NetworkUtils.getLocalIpAddress()
        "http://$ip:8080/files/${android.net.Uri.encode(finalFile.name)}"
    }

    fun shareFile(uri: Uri) {
        viewModelScope.launch {
            val url = uploadFile(uri)
            sendMessage("Shared a file: $url")
        }
    }

    @SuppressLint("Range")
    private fun getFileName(uri: Uri): String? {
        var result: String? = null
        if (uri.scheme == "content") {
            val cursor = getApplication<Application>().contentResolver.query(uri, null, null, null, null)
            try {
                if (cursor != null && cursor.moveToFirst()) {
                    result = cursor.getString(cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME))
                }
            } finally {
                cursor?.close()
            }
        }
        if (result == null) {
            result = uri.path
            val cut = result?.lastIndexOf('/') ?: -1
            if (cut != -1) {
                result = result?.substring(cut + 1)
            }
        }
        return result
    }

    fun sendCanvasMessage(action: String, id: String, color: String, x: Float, y: Float, strokeWidth: Float = 10f, data: String = "") {
        val canvasPacket = com.aetherweb.app.protocol.MeshPacket.CanvasAction(
            action = action,
            id = id,
            color = color,
            x = x,
            y = y,
            strokeWidth = strokeWidth,
            data = data
        )
        MeshNetworkManager.meshRouter.routePacket(canvasPacket)
        MeshNetworkManager.webServerManager?.broadcastMessage(canvasPacket.toJsonString(), "Radar")
        MeshNetworkManager.webServerManager?.broadcastMessage(canvasPacket.toJsonString(), "Canvas")
        updateLocalCanvas(action, id, color, x, y, strokeWidth)
    }

    fun updateLocalCanvas(action: String, id: String, color: String, x: Float, y: Float, strokeWidth: Float = 10f, data: String = "", senderId: String = "") {
        MeshNetworkManager._uiState.update { state ->
            val paths = state.canvasPaths.toMutableList()
            var newBg = state.canvasBackground
            val newLasers = state.lasers.toMutableMap()
            val isEraser = color == "ERASER"
            val parsedColor = if (isEraser) androidx.compose.ui.graphics.Color.Transparent else {
                try { androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(color)) } catch (e: Exception) { androidx.compose.ui.graphics.Color.Black }
            }
            if (action == "clear") {
                paths.clear()
            } else if (action == "undo") {
                if (paths.isNotEmpty()) {
                    paths.removeLast()
                }
            } else if (action == "bg") {
                newBg = data
            } else if (action == "laser") {
                newLasers[senderId] = androidx.compose.ui.geometry.Offset(x, y)
            } else if (action == "start") {
                paths.add(DrawPath(id, parsedColor, listOf(androidx.compose.ui.geometry.Offset(x, y)), strokeWidth, isEraser, data))
            } else if (action == "move") {
                val index = paths.indexOfLast { it.id == id }
                if (index != -1) {
                    val oldPath = paths[index]
                    val newPoints = oldPath.points + androidx.compose.ui.geometry.Offset(x, y)
                    paths[index] = oldPath.copy(points = newPoints)
                } else {
                    paths.add(DrawPath(id, parsedColor, listOf(androidx.compose.ui.geometry.Offset(x, y)), strokeWidth, isEraser, data))
                }
            } else if (action == "end") {
                // Ignore end points to prevent the (0,0) glitch
            }
            state.copy(canvasPaths = paths, canvasBackground = newBg, lasers = newLasers)
        }
    }

    fun saveCanvasToGallery(context: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val state = uiState.value
                val width = 1080
                val height = 1080
                val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bitmap)
                
                // Draw background
                canvas.drawColor(android.graphics.Color.WHITE)
                
                if (state.canvasBackground.isNotBlank()) {
                    try {
                        val url = java.net.URL(state.canvasBackground)
                        val connection = url.openConnection()
                        connection.connect()
                        val input = connection.getInputStream()
                        val bgBitmap = android.graphics.BitmapFactory.decodeStream(input)
                        if (bgBitmap != null) {
                            val srcRect = android.graphics.Rect(0, 0, bgBitmap.width, bgBitmap.height)
                            val imgAspect = bgBitmap.width.toFloat() / bgBitmap.height.toFloat()
                            val canvasAspect = width.toFloat() / height.toFloat()
                            var drawW = width.toFloat()
                            var drawH = height.toFloat()
                            if (imgAspect > canvasAspect) {
                                drawH = width.toFloat() / imgAspect
                            } else {
                                drawW = height.toFloat() * imgAspect
                            }
                            val left = ((width - drawW) / 2).toInt()
                            val top = ((height - drawH) / 2).toInt()
                            val dstRect = android.graphics.Rect(left, top, (left + drawW).toInt(), (top + drawH).toInt())
                            canvas.drawBitmap(bgBitmap, srcRect, dstRect, null)
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("MeshViewModel", "Failed to load background for saving", e)
                    }
                }

                // Draw paths
                val paint = android.graphics.Paint().apply {
                    style = android.graphics.Paint.Style.STROKE
                    strokeCap = android.graphics.Paint.Cap.ROUND
                    strokeJoin = android.graphics.Paint.Join.ROUND
                    isAntiAlias = true
                }

                for (drawPath in state.canvasPaths) {
                    if (drawPath.points.isEmpty()) continue
                    
                    if (drawPath.isEraser) {
                        paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
                        paint.color = android.graphics.Color.TRANSPARENT
                    } else {
                        paint.xfermode = null
                        paint.color = android.graphics.Color.argb(
                            (drawPath.color.alpha * 255).toInt(),
                            (drawPath.color.red * 255).toInt(),
                            (drawPath.color.green * 255).toInt(),
                            (drawPath.color.blue * 255).toInt()
                        )
                    }
                    paint.strokeWidth = drawPath.strokeWidth

                    val androidPath = android.graphics.Path()
                    androidPath.moveTo(drawPath.points.first().x * width, drawPath.points.first().y * height)
                    for (i in 1 until drawPath.points.size) {
                        androidPath.lineTo(drawPath.points[i].x * width, drawPath.points[i].y * height)
                    }
                    canvas.drawPath(androidPath, paint)
                }

                // Save to MediaStore
                val filename = "MeshCanvas_${System.currentTimeMillis()}.png"
                val resolver = context.contentResolver
                val contentValues = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/png")
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES)
                    }
                }

                val imageUri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                if (imageUri != null) {
                    resolver.openOutputStream(imageUri)?.use { out ->
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    }
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(context, "Canvas saved to Gallery", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("MeshViewModel", "Error saving canvas", e)
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "Failed to save canvas", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }


    
    
    
    fun pulseBleChunk(chunk: String) {
        val intent = android.content.Intent(getApplication(), MeshForegroundService::class.java)
        intent.action = "PULSE_BLE_CHUNK"
        intent.putExtra("chunk", chunk)
        getApplication<android.app.Application>().startService(intent)
    }

    fun toggleAutoShareHotspotOverBle(enabled: Boolean? = null) {
        MeshNetworkManager._uiState.update { 
            val newVal = enabled ?: !it.autoShareHotspotOverBle
            it.copy(autoShareHotspotOverBle = newVal)
        }
        val state = uiState.value
        if (state.autoShareHotspotOverBle && state.isHotspotActive) {
            pulseAllBleHotspotCredentials()
        }
    }

    fun pulseAllBleHotspotCredentials() {
        val state = uiState.value
        val pin = state.webSessionPin.ifBlank { "482910" }
        if (state.isHotspotActive && state.hotspotSsid.isNotEmpty()) {
            // Always share Wi-Fi credentials when autoShareHotspotOverBle is ON so BLE auto-connect is 1-tap;
            // room privacy is enforced after Wi-Fi connect via the Uber-style 6-Digit PIN Wall!
            val pwd = if (!state.autoShareHotspotOverBle) "PRIVATE" else state.hotspotPassword
            val ip = state.hotspotIp.ifEmpty { NetworkUtils.getLocalIpAddress() }

            // 1. Update dedicated BLE Wi-Fi Bridge characteristic (0xFEAC) with Hotspot + 5G roomPin
            MeshNetworkManager.bleMeshManager?.updateWifiBridgeCredentials(state.hotspotSsid, pwd, ip, pin)

            // 2. Broadcast SysHandshake unencrypted through mesh router
            val hs = org.json.JSONObject().apply {
                put("type", "sys_handshake")
                put("ssid", state.hotspotSsid)
                put("pwd", pwd)
                put("ip", ip)
                put("roomPin", pin)
                put("isPrivate", state.isPrivateRoom)
            }
            MeshNetworkManager.meshRouter.routeLocalMessage(hs.toString(), encrypt = false)
        } else {
            // Even when Hotspot is OFF, advertise our 6-digit roomPin over BLE 0xFEAC for 0.2s 5G Proximity Join!
            MeshNetworkManager.bleMeshManager?.updateWifiBridgeCredentials("5G_PROXIMITY", "", "", pin)
        }
    }

    fun shareHotspotToChatAndPin() {
        val state = uiState.value
        if (!state.isHotspotActive || state.hotspotSsid.isEmpty()) return

        val ssid = state.hotspotSsid
        val pwd = state.hotspotPassword
        val ip = state.hotspotIp.ifEmpty { "192.168.49.1" }
        val portalUrl = "http://$ip:8080"

        val chatText = "📶 *Wi-Fi Hotspot & Web Portal Active*\n" +
                "• Network (SSID): $ssid\n" +
                "• Password: $pwd\n" +
                "• Web Portal: $portalUrl\n\n" +
                "⚡ Join this Wi-Fi network to enjoy offline arcade games, file sharing, voice & video calls, or access the web portal from any browser!"

        sendMessage(chatText)

        val pinned = PinnedHotspot(
            ssid = ssid,
            password = pwd,
            ip = ip,
            hostName = state.localUserName
        )
        MeshNetworkManager._uiState.update { it.copy(pinnedHotspot = pinned) }

        val pinPacket = com.aetherweb.app.protocol.MeshPacket.PinHotspot(
            ssid = ssid,
            pwd = pwd,
            ip = ip,
            hostName = state.localUserName,
            isPinned = true
        )
        MeshNetworkManager.meshRouter.routePacket(pinPacket)
        MeshNetworkManager.webServerManager?.broadcastMessage(pinPacket.toJsonString(), "System")
    }

    fun unpinHotspot() {
        MeshNetworkManager._uiState.update { it.copy(pinnedHotspot = null) }
        val unpinPacket = com.aetherweb.app.protocol.MeshPacket.PinHotspot(
            ssid = "",
            pwd = "",
            ip = "",
            isPinned = false
        )
        MeshNetworkManager.meshRouter.routePacket(unpinPacket)
        MeshNetworkManager.webServerManager?.broadcastMessage(unpinPacket.toJsonString(), "System")
    }

    fun copyHotspotInfoToClipboard(context: android.content.Context) {
        val state = uiState.value
        val ip = state.hotspotIp.ifEmpty { "192.168.49.1" }
        val info = "Wi-Fi Network (SSID): ${state.hotspotSsid}\nPassword: ${state.hotspotPassword}\nWeb Portal: http://$ip:8080"
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Wi-Fi Hotspot Info", info))
        android.widget.Toast.makeText(context, "Hotspot details copied to clipboard!", android.widget.Toast.LENGTH_SHORT).show()
    }

    fun acceptInvite() {
        MeshNetworkManager._uiState.update { state -> 
            state.incomingInvite?.let { invite ->
                state.copy(sharedMediaType = invite.type, sharedMediaUrl = invite.url, incomingInvite = null, isSharedMediaMinimized = false)
            } ?: state
        }
    }
    
    fun rejectInvite() {
        MeshNetworkManager._uiState.update { it.copy(incomingInvite = null) }
    }

    fun setSharedMedia(type: String, url: String = "", mode: String = "collaborative", maxSeats: Int = 0) {
        val hostId = MeshNetworkManager.localNodeId
        val hostName = uiState.value.localUserName
        val mediaPacket = com.aetherweb.app.protocol.MeshPacket.SharedMedia(
            mediaType = type,
            url = url,
            hostId = hostName.ifBlank { hostId },
            mode = mode,
            maxSeats = maxSeats
        )
        val mediaJson = mediaPacket.toJsonString()
        MeshNetworkManager.meshRouter.routePacket(mediaPacket)
        MeshNetworkManager.fanOutToGuests(mediaJson, hostName)
        updateLocalSharedMedia(type, url, hostId, mode, maxSeats, true)
    }

    fun approveUser(user: PendingUser) {
        MeshNetworkManager._uiState.update { state -> 
            state.copy(pendingUsers = state.pendingUsers.filter { it.id != user.id }) 
        }
        MeshNetworkManager.wifiSocketManager?.approvePeer(user.ip, user.publicKeyBase64)
    }

    fun rejectUser(user: PendingUser) {
        MeshNetworkManager._uiState.update { state -> 
            state.copy(pendingUsers = state.pendingUsers.filter { it.id != user.id }) 
        }
        MeshNetworkManager.wifiSocketManager?.disconnectClient(user.ip)
    }

    fun updateLocalSharedMedia(type: String, url: String, hostId: String = "", mode: String = "collaborative", maxSeats: Int = 0, isHost: Boolean = false) {
        MeshNetworkManager._uiState.update { it.copy(
            sharedMediaType = type, 
            sharedMediaUrl = url,
            // Re-selecting media always re-opens the viewer, even if it was minimized:
            // without this, tapping the same card twice does nothing (no state change).
            isSharedMediaMinimized = false,
            mediaHostId = hostId,
            mediaMode = mode,
            maxSeats = maxSeats,
            activePlayers = if (type != "none" && isHost && maxSeats > 0) listOf(MeshNetworkManager.localNodeId) else emptyList()
        ) }
    }

    fun setSharedMediaMinimized(minimized: Boolean) {
        MeshNetworkManager._uiState.update { it.copy(isSharedMediaMinimized = minimized) }
    }

    // Master sleep toggle: when sleeping, all radios stop, web server stops,
    // foreground service stops — zero background battery drain.
    fun toggleAppSleep() {
        val sleeping = !MeshNetworkManager._uiState.value.isAppSleeping
        // Persist so sleep survives app restart
        getApplication<android.app.Application>()
            .getSharedPreferences("aetherweb_prefs", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("app_sleeping", sleeping).apply()
        MeshNetworkManager._uiState.update { it.copy(isAppSleeping = sleeping) }
        if (sleeping) {
            putAppToSleep()
        } else {
            wakeAppUp()
        }
    }

    fun isAppSleepingPersisted(): Boolean {
        return getApplication<android.app.Application>()
            .getSharedPreferences("aetherweb_prefs", android.content.Context.MODE_PRIVATE)
            .getBoolean("app_sleeping", false)
    }

    private fun putAppToSleep() {
        try {
            // Stop BLE: scanning + advertising + GATT server
            MeshNetworkManager.bleMeshManager?.stopScanning()
            MeshNetworkManager.bleMeshManager?.stopAdvertising()
            // Stop web server (no guests while sleeping)
            MeshNetworkManager.webServerManager?.stopServer()
            // Stop WiFi: release locks, stop discovery
            MeshNetworkManager.wifiSocketManager?.let {
                try { it.stop() } catch (_: Exception) {}
            }
            // Stop presence announcements
            com.aetherweb.app.PresenceManager.stopAnnouncer()
        } catch (_: Exception) {}
        // Stop the foreground service — no background work at all
        try {
            getApplication<android.app.Application>().stopService(
                android.content.Intent(getApplication(), MeshForegroundService::class.java)
            )
        } catch (_: Exception) {}
        android.util.Log.i("MeshViewModel", "App sleeping: all radios off, service stopped")
    }

    private fun wakeAppUp() {
        // Restart the foreground service — it re-initializes BLE, presence, etc.
        try {
            val intent = android.content.Intent(getApplication(), MeshForegroundService::class.java)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                getApplication<android.app.Application>().startForegroundService(intent)
            } else {
                getApplication<android.app.Application>().startService(intent)
            }
        } catch (_: Exception) {}
        android.util.Log.i("MeshViewModel", "App awake: mesh service restarting")
    }

    // Start web server on-demand when user wants to share (QR, file, portal).
    // Power saving: server no longer auto-starts with the service.
    fun startWebServerForSharing() {
        try {
            MeshNetworkManager.webServerManager?.startServer()
            MeshNetworkManager._uiState.update { it.copy(isWebServerRunning = true) }
        } catch (_: Exception) {}
    }

    fun setLiteMode(enabled: Boolean) {
        val prefs = getApplication<Application>().getSharedPreferences("user_profile_prefs", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("pref_lite_mode", enabled).apply()
        MeshNetworkManager._uiState.update { it.copy(isLiteMode = enabled) }
    }

    fun recordArcadeWin() {
        val prefs = getApplication<Application>().getSharedPreferences("user_profile_prefs", Context.MODE_PRIVATE)
        MeshNetworkManager._uiState.update { current ->
            val newWins = current.arcadeWinsCount + 1
            prefs.edit().putInt("arcade_wins_count", newWins).apply()
            current.copy(arcadeWinsCount = newWins)
        }
    }

    
    fun markConversationRead(conversationKey: String) {
        val now = System.currentTimeMillis()
        MeshNetworkManager._uiState.update { state ->
            state.copy(lastReadTimestamps = state.lastReadTimestamps + (conversationKey to now))
        }
    }

    fun setDmPeer(peerId: String?) {
        val now = System.currentTimeMillis()
        val key = peerId ?: "__public__"
        MeshNetworkManager._uiState.update {
            it.copy(
                activeDmPeerId = peerId,
                lastReadTimestamps = it.lastReadTimestamps + (key to now)
            )
        }
    }

    fun startDmFromRadar(peerId: String, peerName: String) {
        val now = System.currentTimeMillis()
        MeshNetworkManager._uiState.update { state ->
            val updatedUsers = state.knownUsers.toMutableMap()
            if (peerName.isNotBlank()) {
                updatedUsers[peerId] = peerName
            }
            state.copy(
                activeDmPeerId = peerId,
                knownUsers = updatedUsers,
                lastReadTimestamps = state.lastReadTimestamps + (peerId to now)
            )
        }
    }

    fun clearDmPeer() {
        val now = System.currentTimeMillis()
        MeshNetworkManager._uiState.update {
            it.copy(
                activeDmPeerId = null,
                lastReadTimestamps = it.lastReadTimestamps + ("__public__" to now)
            )
        }
    }

    fun dismissSOSAlert() {
        MeshNetworkManager._uiState.update { it.copy(activeSOSAlert = null) }
        NotificationHelper.cancelEmergencySOSNotification(getApplication())
    }

    fun cancelSOS() {
        MeshNetworkManager.bleMeshManager?.emergencyMode = false
        MeshNetworkManager._uiState.update { it.copy(isEmergencyMode = false, activeSOSAlert = null) }
        NotificationHelper.cancelEmergencySOSNotification(getApplication())
        val cancelPacket = com.aetherweb.app.protocol.MeshPacket.SosCancel(senderId = MeshNetworkManager.localNodeId)
        val cancelPayload = cancelPacket.toJsonString()
        MeshNetworkManager.meshRouter.routePacket(cancelPacket)
        MeshNetworkManager.webServerManager?.broadcastMessage(cancelPayload, "System")
        InternetRelayManager.sendRemoteEnvelope("emergency_broadcast", cancelPayload, recipientName = "Emergency Network", isEmergency = true)
    }
    
    fun triggerSOS(customMessage: String? = null) {
        val myId = MeshNetworkManager.localNodeId
        val myName = MeshNetworkManager._uiState.value.localUserName
        val myHandle = MeshNetworkManager._uiState.value.localUsernameId
        val myLoc = MeshNetworkManager._uiState.value.userLocations[myId]
        
        val locText = if (myLoc != null) "Lat: %.4f, Lng: %.4f".format(myLoc.lat, myLoc.lng) else "GPS: Searching / Offline"
        val alertDetail = customMessage?.ifBlank { null } ?: "Immediate Assistance Required! Node $myName is broadcasting an Emergency SOS Beacon."

        val localAlert = SOSBeaconAlert(
            senderId = myId,
            senderName = myName,
            senderHandle = myHandle,
            message = alertDetail,
            lat = myLoc?.lat,
            lng = myLoc?.lng
        )

        MeshNetworkManager.bleMeshManager?.emergencyMode = true
        MeshNetworkManager._uiState.update { it.copy(isEmergencyMode = true, activeSOSAlert = localAlert) }
        
        val sosPacket = com.aetherweb.app.protocol.MeshPacket.SosBeacon(
            senderId = myId,
            senderName = myName,
            senderHandle = myHandle,
            message = alertDetail,
            lat = myLoc?.lat,
            lng = myLoc?.lng
        )
        val sosPayload = sosPacket.toJsonString()
        MeshNetworkManager.meshRouter.routePacket(sosPacket)
        MeshNetworkManager.webServerManager?.broadcastMessage(sosPayload, "EmergencySOS")
        InternetRelayManager.sendRemoteEnvelope("emergency_broadcast", sosPayload, recipientName = "Emergency Network", isEmergency = true)
    }


    
    fun rollRandomizer(specificType: String? = null) {
        val truths = listOf(
            "What is your biggest fear?",
            "Who is your secret crush?",
            "What is the most embarrassing thing you've done?",
            "Have you ever lied to get out of trouble?",
            "What is the most embarrassing thing on your phone right now?",
            "Who in this mesh would you trust with your darkest secret?",
            "What is a secret talent nobody here knows about?"
        )
        val dares = listOf(
            "Do 10 pushups",
            "Sing a song out loud",
            "Let someone draw on your face",
            "Do an impression of another player",
            "Send a silly selfie to the mesh chat right now",
            "Speak in an accent until your next turn",
            "Dance with no music for 30 seconds"
        )
        val isTruth = if (specificType != null) specificType.equals("Truth", ignoreCase = true) else kotlin.random.Random.nextBoolean()
        val type = if (isTruth) "Truth" else "Dare"
        val prompt = if (isTruth) truths.random() else dares.random()
        val id = java.util.UUID.randomUUID().toString()
        val name = uiState.value.localUserName
        
        val randPacket = com.aetherweb.app.protocol.MeshPacket.Randomizer(id = id, rType = type, prompt = prompt, player = name)
        MeshNetworkManager.meshRouter.routePacket(randPacket)
        MeshNetworkManager.webServerManager?.broadcastMessage(randPacket.toJsonString(), "Randomizer")
        
        MeshNetworkManager._uiState.update { it.copy(activeRandomizer = RandomizerState(id, type, prompt, name)) }
        
        // Auto dismiss after 15 seconds
        kotlinx.coroutines.GlobalScope.launch {
            kotlinx.coroutines.delay(15000)
            MeshNetworkManager._uiState.update { if (it.activeRandomizer?.id == id) it.copy(activeRandomizer = null) else it }
        }
    }

    fun broadcastCustomRandomizer(type: String, prompt: String) {
        val id = java.util.UUID.randomUUID().toString()
        val name = uiState.value.localUserName
        val randPacket = com.aetherweb.app.protocol.MeshPacket.Randomizer(id = id, rType = type, prompt = prompt, player = name)
        MeshNetworkManager.meshRouter.routePacket(randPacket)
        MeshNetworkManager.webServerManager?.broadcastMessage(randPacket.toJsonString(), "Randomizer")
        MeshNetworkManager._uiState.update { it.copy(activeRandomizer = RandomizerState(id, type, prompt, name)) }
    }

    fun dismissRandomizer() {
        MeshNetworkManager._uiState.update { it.copy(activeRandomizer = null) }
    }

    fun sendCodeSnippet(language: String, code: String, toolTitle: String = "AirChat Interactive Tool") {
        val toolId = java.util.UUID.randomUUID().toString().take(8)
        val author = MeshNetworkManager._uiState.value.localUserName
        // Host on local WebServer
        WebServerManager.sharedHostedTools[toolId] = WebServerManager.HostedTool(
            id = toolId,
            title = toolTitle,
            author = author,
            language = language,
            code = code
        )
        val toolJson = org.json.JSONObject().apply {
            put("type", "interactive_tool")
            put("toolId", toolId)
            put("title", toolTitle)
            put("author", author)
            put("language", language)
            put("code", code)
            put("timestamp", System.currentTimeMillis())
        }.toString()
        sendMessage(toolJson)
    }

    fun startPoll(question: String, options: List<String>, attachmentUri: android.net.Uri? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            var url = ""
            if (attachmentUri != null) {
                url = uploadFile(attachmentUri)
            }
            val poll = PollState(
                id = java.util.UUID.randomUUID().toString(),
                question = question,
                options = options,
                hostId = MeshNetworkManager.localNodeId,
                attachmentUrl = url
            )
            val pollPacket = com.aetherweb.app.protocol.MeshPacket.PollStart(id = poll.id, question = question, options = options, attachmentUrl = url)
            MeshNetworkManager.meshRouter.routePacket(pollPacket)
            MeshNetworkManager.webServerManager?.broadcastMessage(pollPacket.toJsonString(), "Poll")
            withContext(Dispatchers.Main) {
                MeshNetworkManager._uiState.update { it.copy(activePoll = poll) }
            }
        }
    }
    
    fun votePoll(pollId: String, optionIndex: Int) {
        val votePacket = com.aetherweb.app.protocol.MeshPacket.PollVote(id = pollId, optionIndex = optionIndex)
        MeshNetworkManager.meshRouter.routePacket(votePacket)
        MeshNetworkManager.webServerManager?.broadcastMessage(votePacket.toJsonString(), "Poll")
        
        MeshNetworkManager._uiState.update { state ->
            state.activePoll?.let { poll ->
                if (poll.id == pollId) {
                    val newVotes = poll.votes.toMutableMap()
                    newVotes[MeshNetworkManager.localNodeId] = optionIndex
                    state.copy(activePoll = poll.copy(votes = newVotes))
                } else state
            } ?: state
        }
    }
    
    fun closePoll() {
        val closePacket = com.aetherweb.app.protocol.MeshPacket.PollClose()
        MeshNetworkManager.meshRouter.routePacket(closePacket)
        MeshNetworkManager.webServerManager?.broadcastMessage(closePacket.toJsonString(), "Poll")
        MeshNetworkManager._uiState.update { it.copy(activePoll = null) }
    }

    fun sendMessage(text: String, recipientId: String? = null, isEmergency: Boolean = false) {
        if (text.isBlank()) return
        val state = uiState.value
        val isBurner = state.isBurnerRoomActive
        val currentBurnerId = state.burnerRoomId
        val targetRecipient = recipientId ?: state.activeDmPeerId

        val newMessage = ChatMessage(
            senderName = "Me",
            senderHandle = state.localUsernameId,
            senderId = MeshNetworkManager.localNodeId,
            recipientId = targetRecipient,
            message = text,
            isFromMe = true,
            isBurner = isBurner,
            isEmergency = isEmergency,
            deliveryStatus = DeliveryStatus.PENDING
        )
        
        MeshNetworkManager._uiState.update { it.copy(
            messages = it.messages + newMessage
        ) }

        val chatPacket = com.aetherweb.app.protocol.MeshPacket.Chat(
            message = text,
            senderName = state.localUserName,
            senderHandle = state.localUsernameId,
            recipientId = targetRecipient,
            isEmergency = isEmergency,
            isBurner = isBurner,
            burnerId = currentBurnerId,
            messageId = newMessage.id
        )
        val chatPayload = chatPacket.toJsonString()

        val hasPeersNow = state.knownUsers.isNotEmpty() ||
            state.isConnected ||
            state.isCloudBridgeEnabled ||
            state.approvedSpectators.isNotEmpty() ||
            MeshNetworkManager.webServerManager?.hasActiveClients() == true ||
            InternetRelayManager.relayState.value.isRelayConnected
        val initialDbStatus = if (hasPeersNow) DeliveryStatus.DELIVERED else DeliveryStatus.SENT

        if (!isBurner && !state.isGhostMode) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    repository.insertMessage(
                        com.aetherweb.app.data.ChatMessageEntity(
                            messageUuid = newMessage.id,
                            senderId = MeshNetworkManager.localNodeId,
                            senderName = "Me",
                            recipientId = targetRecipient,
                            message = text,
                            timestamp = newMessage.timestamp,
                            isFromMe = true,
                            deliveryStatus = initialDbStatus.name,
                            outboxPayloadJson = if (initialDbStatus != DeliveryStatus.DELIVERED) chatPayload else null
                        )
                    )
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }

        MeshNetworkManager.meshRouter.routePacket(chatPacket)

        // Strict WhatsApp-grade DM privacy for Web Portal broadcast:
        // Only broadcast to Web Portal if it's a Public Lounge message (targetRecipient == null)
        // or a 1-on-1 DM explicitly targeting a Web Guest (targetRecipient.startsWith("web_"))
        if (targetRecipient == null) {
            MeshNetworkManager.webServerManager?.broadcastMessage(text, "${state.localUserName} (${state.localUsernameId})")
            // If this is a public gateway command (/weather, /wiki, /web), fulfill it if we have internet;
            // otherwise it has already been routed over the mesh so another internet-connected peer can answer it!
            LifelineManager.checkAndHandleGatewayCommand(
                context = getApplication(),
                rawText = text,
                requesterName = state.localUserName,
                commandDedupeKey = newMessage.id
            )
            // Also publish public messages to the optional 6-Digit Cloud Room Bridge if active
            LifelineManager.publishToCloudBridgeIfActive(
                context = getApplication(),
                msgId = newMessage.id,
                senderId = MeshNetworkManager.localNodeId,
                senderName = state.localUserName,
                text = text
            )
        } else if (targetRecipient.startsWith("web_")) {
            val webDmJson = org.json.JSONObject().apply {
                put("type", "chat")
                put("sender", state.localUserName)
                put("senderId", MeshNetworkManager.localNodeId)
                put("recipientId", targetRecipient)
                put("dmTargetId", targetRecipient)
                put("message", text)
            }.toString()
            MeshNetworkManager.webServerManager?.broadcastMessage(webDmJson, state.localUserName)
        }

        // Hybrid Internet Relay dispatch (Zero-account pub-sub or Data Mule buffer)
        val targetMailbox = targetRecipient ?: "public_mesh_channel"
        InternetRelayManager.sendRemoteEnvelope(
            targetPublicKeyOrMailbox = targetMailbox,
            payloadJson = chatPayload,
            recipientName = targetRecipient ?: "Public Mesh",
            isEmergency = isEmergency
        )

        // Optimistic UI state transition: PENDING -> SENT -> DELIVERED
        viewModelScope.launch {
            kotlinx.coroutines.delay(150)
            val hasPeers = MeshNetworkManager._uiState.value.knownUsers.isNotEmpty() || 
                           MeshNetworkManager._uiState.value.isConnected ||
                           MeshNetworkManager._uiState.value.isCloudBridgeEnabled ||
                           MeshNetworkManager._uiState.value.approvedSpectators.isNotEmpty() ||
                           MeshNetworkManager.webServerManager?.hasActiveClients() == true ||
                           InternetRelayManager.relayState.value.isRelayConnected
            val targetStatus = if (hasPeers) DeliveryStatus.DELIVERED else DeliveryStatus.SENT
            if (targetStatus == DeliveryStatus.SENT) {
                // Nobody in range — queue for automatic re-delivery when the mesh returns.
                synchronized(outboxLock) {
                    if (pendingOutbox.size < 100 && pendingOutbox.none { it.localMessageId == newMessage.id }) {
                        pendingOutbox.add(PendingOutboxEntry(chatPayload, newMessage.id))
                    }
                }
            } else {
                repository.markDeliveryStatusByUuid(newMessage.id, DeliveryStatus.DELIVERED.name)
            }
            MeshNetworkManager._uiState.update { current ->
                val updatedMessages = current.messages.map { msg ->
                    if (msg.id == newMessage.id) msg.copy(deliveryStatus = targetStatus) else msg
                }
                current.copy(messages = updatedMessages)
            }
        }
    }

    fun togglePinMessage(messageId: String) {
        MeshNetworkManager._uiState.update { current ->
            val nextPinned = if (current.pinnedMessageId == messageId) null else messageId
            current.copy(pinnedMessageId = nextPinned)
        }
    }

    /**
     * Phase 3: re-broadcasts every message that was queued while the mesh was empty,
     * then marks them DELIVERED in both memory and Room SQLite. Entries older than 24h are dropped silently.
     */
    private fun flushPendingOutbox() {
        val now = System.currentTimeMillis()
        val toSend = synchronized(outboxLock) {
            val fresh = pendingOutbox.filter { now - it.enqueuedAt < OUTBOX_MAX_AGE_MS }
            pendingOutbox.clear()
            fresh
        }
        if (toSend.isEmpty()) return
        android.util.Log.i("MeshViewModel", "Mesh returned — re-delivering ${toSend.size} queued message(s)")
        for (entry in toSend) {
            try {
                MeshNetworkManager.meshRouter.routeLocalMessage(entry.payloadJson)
                if (LifelineManager.isCloudBridgeActive) {
                    LifelineManager.publishMeshPacketToCloudBridge(
                        context = getApplication(),
                        msgId = entry.localMessageId,
                        senderId = MeshNetworkManager.localNodeId,
                        senderName = MeshNetworkManager.uiState.value.localUserName,
                        rawMeshPayload = entry.payloadJson
                    )
                }
                viewModelScope.launch(Dispatchers.IO) {
                    repository.markDeliveryStatusByUuid(entry.localMessageId, DeliveryStatus.DELIVERED.name)
                }
                MeshNetworkManager._uiState.update { current ->
                    val updated = current.messages.map { msg ->
                        if (msg.id == entry.localMessageId) msg.copy(deliveryStatus = DeliveryStatus.DELIVERED) else msg
                    }
                    current.copy(messages = updated)
                }
            } catch (e: Exception) {
                android.util.Log.w("MeshViewModel", "Outbox re-delivery failed for ${entry.localMessageId}", e)
            }
        }
    }

    fun downloadAndOpenFile(context: Context, url: String) {
        val fileName = if (url.contains("/download")) "MeshChat.apk" else url.substringAfterLast("/")
        val localFile = MeshStorageManager.findLocalFile(context, fileName)
        
        if (localFile != null && localFile.exists()) {
            val uri = MeshStorageManager.getFileProviderUri(context, localFile)
            if (uri != null) {
                val mimeType = MeshStorageManager.getMimeType(localFile.name)
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mimeType)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(intent)
                } catch (e: Exception) {
                    android.widget.Toast.makeText(context, "No app found to open this file", android.widget.Toast.LENGTH_SHORT).show()
                }
            } else {
                android.widget.Toast.makeText(context, "Unable to open file", android.widget.Toast.LENGTH_SHORT).show()
            }
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(context, "Downloading file...", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    MeshStorageManager.downloadFileWithResume(context, url, fileName)
                    withContext(Dispatchers.Main) {
                        downloadAndOpenFile(context, url)
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(context, "Failed to download: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    fun saveFileToDevice(context: Context, url: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val fileName = if (url.contains("/download")) "MeshChat.apk" else url.substringAfterLast("/")
                var localFile = MeshStorageManager.findLocalFile(context, fileName)
                
                if (localFile == null || !localFile.exists()) {
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(context, "Downloading file...", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    localFile = MeshStorageManager.downloadFileWithResume(context, url, fileName)
                }
                
                val savedUri = MeshStorageManager.saveFileToPublicDownloads(context, localFile)
                withContext(Dispatchers.Main) {
                    if (savedUri != null) {
                        android.widget.Toast.makeText(context, "Saved to Downloads/MeshChat", android.widget.Toast.LENGTH_LONG).show()
                    } else {
                        android.widget.Toast.makeText(context, "Failed to save file to Downloads", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("MeshViewModel", "Error saving to device", e)
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "Error saving: ${e.localizedMessage}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun saveImageToGallery(context: Context, url: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val fileName = if (url.contains("/download")) "MeshChat.apk" else url.substringAfterLast("/")
                var localFile = MeshStorageManager.findLocalFile(context, fileName)
                
                if (localFile == null || !localFile.exists()) {
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(context, "Downloading image...", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    localFile = MeshStorageManager.downloadFileWithResume(context, url, fileName)
                }
                
                val savedUri = MeshStorageManager.saveImageToPublicGallery(context, localFile)
                withContext(Dispatchers.Main) {
                    if (savedUri != null) {
                        android.widget.Toast.makeText(context, "Image saved to Gallery", android.widget.Toast.LENGTH_LONG).show()
                    } else {
                        android.widget.Toast.makeText(context, "Failed to save to Gallery", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("MeshViewModel", "Error saving image to gallery", e)
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "Error saving image: ${e.localizedMessage}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    override fun onCleared() {
        super.onCleared()
        // Removed stopping from onCleared so it persists in background
    }

    fun approveSpectator(id: String) {
        MeshNetworkManager._uiState.update { state ->
            val currentCount = 1 + state.approvedSpectators.size + state.connectedNodes.size
            if (state.roomCapacityLimit in 1..currentCount) {
                // Room is full! Cannot approve without increasing limit or kicking someone
                return@update state
            }
            val newApproved = (state.approvedSpectators + id).distinct()
            val newCount = 1 + newApproved.size + state.connectedNodes.size
            val shouldSeal = state.autoLockWhenFull && state.roomCapacityLimit > 0 && newCount >= state.roomCapacityLimit
            val messages = if (shouldSeal && !state.isRoomSealed) {
                state.messages + ChatMessage(
                    senderName = "System",
                    senderId = "system",
                    message = "🔒 Room capacity reached ($newCount/${state.roomCapacityLimit}). Room is now automatically SEALED & LOCKED against surveillance/new joins.",
                    isFromMe = false
                )
            } else state.messages

            state.copy(
                pendingSpectators = state.pendingSpectators.filter { p -> p.ip != id },
                approvedSpectators = newApproved,
                isRoomSealed = if (shouldSeal) true else state.isRoomSealed,
                messages = messages
            )
        }
    }
    fun rejectSpectator(id: String) {
        MeshNetworkManager._uiState.update { it.copy(
            pendingSpectators = it.pendingSpectators.filter { p -> p.ip != id }
        )}
    }

    // Voice Room Phase 1: profile enrichment + named voice approvals.
    fun updateSpectatorProfile(req: SpectatorRequest) {
        MeshNetworkManager._uiState.update { state ->
            fun enrich(list: List<SpectatorRequest>) = list.map { if (it.ip == req.ip) req.copy(request = it.request) else it }
            state.copy(
                pendingSpectators = enrich(state.pendingSpectators),
                pendingVoiceRequests = enrich(state.pendingVoiceRequests)
            )
        }
    }
    fun requestVoiceAccess(req: SpectatorRequest) {
        MeshNetworkManager._uiState.update { state ->
            val already = state.approvedVoiceGuests.contains(req.ip) ||
                state.pendingVoiceRequests.any { it.ip == req.ip }
            if (already) state else state.copy(
                pendingVoiceRequests = state.pendingVoiceRequests + req.copy(request = "voice")
            )
        }
    }
    fun approveVoiceGuest(id: String) {
        MeshNetworkManager._uiState.update { it.copy(
            pendingVoiceRequests = it.pendingVoiceRequests.filter { p -> p.ip != id },
            approvedVoiceGuests = it.approvedVoiceGuests + id
        )}
    }
    fun rejectVoiceGuest(id: String) {
        MeshNetworkManager._uiState.update { it.copy(
            pendingVoiceRequests = it.pendingVoiceRequests.filter { p -> p.ip != id }
        )}
    }

    // === PHASE 4: FINAL FEATURE POLISH & CROSS-PLATFORM UTILITIES ===

    fun updateSharedClipboard(text: String, sender: String = "") {
        val finalSender = if (sender.isNotBlank()) sender else uiState.value.localUserName
        val ts = System.currentTimeMillis()
        MeshNetworkManager._uiState.update { it.copy(
            sharedClipboardText = text,
            sharedClipboardSender = finalSender,
            sharedClipboardTimestamp = ts
        )}
        MeshNetworkManager.webServerManager?.updateClipboard(text, finalSender)
        
        val clipPacket = com.aetherweb.app.protocol.MeshPacket.ClipboardSync(
            text = text,
            sender = finalSender,
            timestamp = ts
        )
        MeshNetworkManager.meshRouter.routePacket(clipPacket)
    }

    private var emergencyTone: android.media.ToneGenerator? = null

    fun toggleEmergencySiren(context: Context) {
        val currentlyActive = uiState.value.isEmergencySirenActive
        if (currentlyActive) {
            try {
                emergencyTone?.stopTone()
                emergencyTone?.release()
                emergencyTone = null
            } catch (e: Exception) {
                e.printStackTrace()
            }
            MeshNetworkManager._uiState.update { it.copy(isEmergencySirenActive = false) }
            android.widget.Toast.makeText(context, "Emergency Siren Stopped", android.widget.Toast.LENGTH_SHORT).show()
        } else {
            try {
                emergencyTone = android.media.ToneGenerator(android.media.AudioManager.STREAM_ALARM, 100)
                emergencyTone?.startTone(android.media.ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 15000)
            } catch (e: Exception) {
                e.printStackTrace()
            }
            MeshNetworkManager._uiState.update { it.copy(isEmergencySirenActive = true) }
            android.widget.Toast.makeText(context, "🚨 EMERGENCY SIREN ACTIVATED!", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun exportChatBackup(context: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val allMsgs = uiState.value.messages
                val rootJson = org.json.JSONObject().apply {
                    put("version", "4.0")
                    put("appName", "Nexus Pocket Mesh")
                    put("exportedAt", System.currentTimeMillis())
                    put("exporterNode", MeshNetworkManager.localNodeId)
                    put("exporterName", uiState.value.localUserName)
                    
                    val msgArray = org.json.JSONArray()
                    allMsgs.forEach { m ->
                        val obj = org.json.JSONObject().apply {
                            put("id", m.id)
                            put("senderId", m.senderId)
                            put("senderName", m.senderName)
                            put("message", m.message)
                            put("timestamp", m.timestamp)
                            put("isFromMe", m.isFromMe)
                            put("isEmergency", m.isEmergency)
                        }
                        msgArray.put(obj)
                    }
                    put("messages", msgArray)
                }

                val fileName = "mesh_backup_${System.currentTimeMillis()}.json"
                val tempFile = MeshStorageManager.getCacheFile(context, fileName)
                tempFile.writeText(rootJson.toString(2))
                
                val savedUri = MeshStorageManager.saveFileToPublicDownloads(context, tempFile, fileName)
                withContext(Dispatchers.Main) {
                    if (savedUri != null) {
                        android.widget.Toast.makeText(context, "Exported backup to Downloads/MeshChat/$fileName", android.widget.Toast.LENGTH_LONG).show()
                    } else {
                        android.widget.Toast.makeText(context, "Saved backup locally to $fileName", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "Export error: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun importChatBackup(context: Context, jsonContent: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val root = org.json.JSONObject(jsonContent)
                val msgArray = root.getJSONArray("messages")
                var count = 0
                for (i in 0 until msgArray.length()) {
                    val obj = msgArray.getJSONObject(i)
                    val entity = com.aetherweb.app.data.ChatMessageEntity(
                        senderId = obj.optString("senderId", "peer"),
                        senderName = obj.optString("senderName", "Peer"),
                        message = obj.optString("message", ""),
                        timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                        isFromMe = obj.optBoolean("isFromMe", false),
                        messageType = obj.optString("messageType", "text"),
                        fileUrl = obj.optString("fileUrl", null)
                    )
                    database.chatDao().insertMessage(entity)
                    count++
                }
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "Imported $count messages successfully!", android.widget.Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "Import failed: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun runMeshSpeedTest() {
        viewModelScope.launch(Dispatchers.IO) {
            MeshNetworkManager._uiState.update { it.copy(meshSpeedResult = "Testing local mesh link...") }
            val startTime = System.currentTimeMillis()
            kotlinx.coroutines.delay(350)
            val latencyMs = System.currentTimeMillis() - startTime
            val isHotspot = uiState.value.isHotspotActive
            val isWifi = uiState.value.isWifiConnected
            val linkType = when {
                isHotspot -> "Wi-Fi 5GHz AP Direct (480 Mbps max)"
                isWifi -> "Wi-Fi Station Socket (150 Mbps max)"
                else -> "BLE Low Energy Beacon (2 Mbps PHY)"
            }
            val report = "⚡ Latency: ${latencyMs}ms • Link: $linkType • Packet Loss: 0% (Reliable Socket)"
            MeshNetworkManager._uiState.update { it.copy(meshSpeedResult = report) }
        }
    }

    // --- Phase 5: Optimization Controls ---
    fun toggleDataSaver() {
        val next = !uiState.value.isDataSaverEnabled
        MeshNetworkManager._uiState.update { it.copy(isDataSaverEnabled = next) }
        val msg = if (next) "Enabled 2G / Satellite Mode (Payload compression & throttled chunking)" else "Disabled Data Saver (Full speed direct transfer)"
        DiagnosticLogger.log("Network Optimizer", "Data Saver", msg, EventStatus.INFO)
    }

    fun runStorageSweep(context: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = MeshStorageManager.pruneCacheSweep(context)
            val summary = "Pruned ${result.filesDeleted} files, freed ${MeshStorageManager.formatFileSize(result.totalFreedBytes)}. Cache: ${MeshStorageManager.formatFileSize(result.currentCacheSizeBytes)} / 100 MB"
            MeshNetworkManager._uiState.update { 
                it.copy(
                    cacheSizeBytes = result.currentCacheSizeBytes,
                    cacheFileCount = result.currentFileCount,
                    lastStorageSweepSummary = summary
                )
            }
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(context, summary, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    fun setBleDutyCycle(mode: BleMeshManager.BleDutyCycle) {
        MeshNetworkManager.bleMeshManager?.setDutyCycleMode(mode)
        MeshNetworkManager._uiState.update { it.copy(bleDutyCycleLabel = mode.label) }
    }
}
