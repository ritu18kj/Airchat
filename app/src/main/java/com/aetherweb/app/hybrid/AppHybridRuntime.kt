package com.aetherweb.app.hybrid

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import com.aetherweb.app.MeshNetworkManager
import com.aetherweb.app.MeshNode
import com.aetherweb.app.MeshRouter
import com.aetherweb.app.NetworkUtils
import com.aetherweb.app.acap.AcapEngine
import com.aetherweb.app.beacon.CrowdBeaconRuntime
import com.aetherweb.app.beacon.DataMuleManager
import com.aetherweb.app.beacon.RfRangeCoach
import com.aetherweb.app.swarm.SwarmTransferEngine
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.UUID

/**
 * App/service-scoped singleton keeping LAN discovery, Data-Mule persistence,
 * Fountain UDP receiver, live NetworkCallback auto-handoff, saved wss:// relay,
 * and Crowd-Beacon auto-upload alive even when bottom sheets are closed.
 */
object AppHybridRuntime {
    @Volatile
    private var initialized = false
    @Volatile
    private var lanManager: LanDiscoveryManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var appContext: Context? = null

    val muleManager = DataMuleManager()
    val rfCoach = RfRangeCoach()
    private val _bridgedCount = kotlinx.coroutines.flow.MutableStateFlow(0)
    val bridgedCount: kotlinx.coroutines.flow.StateFlow<Int> = _bridgedCount

    fun flushSelfCarryQueue() {
        val relay = SwarmTransferEngine.relayClient
        if (relay.status.value.connected) {
            val sent = muleManager.flushToBridge { cap ->
                relay.sendEncrypted(cap.encryptedBytes)
            }
            if (sent > 0) _bridgedCount.value += sent
        } else {
            relay.triggerReconnectIfConfigured()
        }
    }

    fun lanPeerCount(): Int = lanManager?.peers?.value?.size ?: 0

    fun nanPeerCount(): Int = AcapEngine.wifiAwareNanManager?.state?.value?.discoveredPeers?.size ?: 0

    fun refreshFabric(context: Context? = appContext) {
        val ctx = context ?: return
        val nanPresent = nanPeerCount() > 0
        val blePresent = MeshNetworkManager._uiState.value.connectedNodes.isNotEmpty()
        NetworkFabricManager.refresh(
            context = ctx,
            lanPeerCount = lanPeerCount(),
            wifiAwarePeerPresent = nanPresent,
            blePeerPresent = blePresent
        )
    }

    /**
     * Pushes a regular or emergency chat message over the E2EE wss:// relay
     * whenever the user has configured a relay (or queues it inside the client
     * until reconnect). Returns true if sent immediately over the live socket.
     */
    fun sendChatOverRelayIfReady(text: String, recipientId: String? = null): Boolean {
        val status = SwarmTransferEngine.relayClient.status.value
        if (status.relayUrl.isBlank()) return false
        val localId = MeshNetworkManager.localNodeId.ifBlank { "anon" }
        val localName = MeshNetworkManager._uiState.value.localUserName.ifBlank { android.os.Build.MODEL }
        val encoded = RelayConfigStore.encodeChatEnvelope(
            senderId = localId,
            senderName = localName,
            text = text,
            recipientId = recipientId
        )
        return SwarmTransferEngine.relayClient.sendEncrypted(encoded)
    }

    fun connectAndPersistRelay(context: Context, url: String, roomId: String, passphrase: String) {
        val cleanUrl = url.trim()
        val cleanRoom = roomId.trim().ifBlank { "global-drop" }
        RelayConfigStore.save(
            context,
            RelayConfig(url = cleanUrl, roomId = cleanRoom, passphrase = passphrase, enabled = true)
        )
        SwarmTransferEngine.relayClient.connect(cleanUrl, cleanRoom, passphrase)
    }

    fun disconnectAndDisableRelay(context: Context) {
        RelayConfigStore.setDisabled(context)
        SwarmTransferEngine.relayClient.disconnect()
    }

    fun getLanDiscovery(context: Context): LanDiscoveryManager {
        lanManager?.let { return it }
        synchronized(this) {
            lanManager?.let { return it }
            val prefs = context.applicationContext.getSharedPreferences("aetherweb_prefs", Context.MODE_PRIVATE)
            val peerId = prefs.getString("hybrid_peer_id", null) ?: UUID.randomUUID().toString().take(8).also {
                prefs.edit().putString("hybrid_peer_id", it).apply()
            }
            val created = LanDiscoveryManager(
                context = context.applicationContext,
                localPeerId = peerId,
                localNameProvider = {
                    MeshNetworkManager._uiState.value.localUserName.ifBlank { android.os.Build.MODEL }
                },
                httpPort = 8080
            ).apply {
                onPeerDiscovered = { peer ->
                    handleDiscoveredLanPeer(peer)
                }
            }
            lanManager = created
            return created
        }
    }

    private fun handleDiscoveredLanPeer(peer: LanPeer) {
        val localIp = NetworkUtils.getWifiIp() ?: NetworkUtils.getLocalIpAddress()
        // Zero-popup shared LAN auto-connect into live chat TCP socket
        if (AutoConnectGuard.shouldDialLanIp(peer.ip, localIp)) {
            AutoConnectGuard.recordLanDial(peer.ip)
            MeshNetworkManager.wifiSocketManager?.connectToPeer(peer.ip)
        }
        // Surface real peer name & presence inside AirChat's unified People list
        MeshNetworkManager._uiState.update { cur ->
            val updatedNames = if (peer.name.isNotBlank()) cur.knownUsers + (peer.peerId to peer.name) else cur.knownUsers
            val alreadyListed = cur.connectedNodes.any { it.id == peer.peerId }
            val updatedNodes = if (alreadyListed) {
                cur.connectedNodes
            } else {
                cur.connectedNodes + MeshNode(
                    id = peer.peerId,
                    name = peer.name.ifBlank { "Nearby Friend" },
                    signalStrength = -45
                )
            }
            cur.copy(
                knownUsers = updatedNames,
                connectedNodes = updatedNodes,
                isConnected = true
            )
        }
        flushSelfCarryQueue()
    }

    fun start(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!initialized) {
            initialized = true
            // Restore persisted Data-Mule capsules & saved @id contacts across restarts
            val muleFile = File(ctx.filesDir, "airchat_mule_queue.json")
            muleManager.attachPersistenceFile(muleFile)
            val contactsFile = File(ctx.filesDir, "airchat_saved_contacts.txt")
            SavedContactsStore.attachPersistenceFile(contactsFile)

            // Wire Crowd-Drop Beacon reassembly -> opportunistic Hybrid Internet Bridge upload
            CrowdBeaconRuntime.onCapsuleReassembled = { capsuleBytes ->
                val relay = SwarmTransferEngine.relayClient
                if (relay.status.value.connected) {
                    if (relay.sendEncrypted(capsuleBytes)) _bridgedCount.value += 1
                } else {
                    muleManager.enqueue(
                        destinationHint = "beacon-bridge",
                        payloadPreview = "Crowd-Beacon capsule (${capsuleBytes.size}B)",
                        encryptedBytes = capsuleBytes
                    )
                }
            }

            // Wire decrypted Hybrid Relay messages cleanly into AirChat's chat pipeline
            SwarmTransferEngine.relayClient.onDecryptedPayload = { roomId, bytes ->
                val env = RelayConfigStore.decodeChatEnvelope(bytes, fallbackSenderId = "wan_$roomId")
                if (env != null) {
                    val myId = MeshNetworkManager.localNodeId
                    val targetedToOther = !env.recipientId.isNullOrBlank() &&
                        myId.isNotBlank() &&
                        env.recipientId != myId
                    if (!targetedToOther && env.senderId != myId) {
                        MeshNetworkManager.meshRouter.processIncomingPacket(
                            MeshRouter.NetworkMessage(
                                messageId = env.messageId,
                                senderId = env.senderId,
                                senderName = env.senderName,
                                ttl = 1,
                                payload = env.text,
                                timestamp = env.timestampMs
                            )
                        )
                    }
                }
            }

            // Auto-flush self-carried offline messages the instant the wss:// relay opens
            SwarmTransferEngine.relayClient.onConnected = {
                flushSelfCarryQueue()
            }

            // Auto-reconnect saved zero-knowledge wss:// relay across app restarts
            val savedRelay = RelayConfigStore.load(ctx)
            if (savedRelay.enabled && savedRelay.url.isNotBlank()) {
                SwarmTransferEngine.relayClient.connect(
                    rawRelayUrl = savedRelay.url,
                    roomId = savedRelay.roomId,
                    roomPassphrase = savedRelay.passphrase
                )
            }
        }

        // Start zero-QR shared LAN discovery + Fountain UDP multicast receiver
        getLanDiscovery(ctx).start()
        SwarmTransferEngine.startFountainUdpReceiver()
        registerNetworkHandoffCallback(ctx)
        refreshFabric(ctx)
    }

    fun stop() {
        lanManager?.stop()
        SwarmTransferEngine.stopFountainUdpReceiver()
        val ctx = appContext
        val cb = networkCallback
        if (ctx != null && cb != null) {
            try {
                val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(cb)
            } catch (_: Exception) {}
        }
        networkCallback = null
    }

    private fun registerNetworkHandoffCallback(context: Context) {
        if (networkCallback != null) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                refreshFabric(context)
                // Re-trigger immediate LAN discovery when switching Wi-Fi routers
                lanManager?.sendImmediateBeacon()
                // Self-carry flush: send this phone's queued offline messages whenever signal returns
                flushSelfCarryQueue()
            }

            override fun onLost(network: Network) {
                refreshFabric(context)
            }
        }
        networkCallback = cb
        try {
            cm.registerNetworkCallback(NetworkRequest.Builder().build(), cb)
        } catch (_: Exception) {}
    }
}
