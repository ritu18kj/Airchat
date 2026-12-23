package com.aetherweb.app.hybrid

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import com.aetherweb.app.MeshNetworkManager
import com.aetherweb.app.beacon.CrowdBeaconRuntime
import com.aetherweb.app.beacon.DataMuleManager
import com.aetherweb.app.beacon.RfRangeCoach
import com.aetherweb.app.swarm.SwarmTransferEngine
import java.io.File
import java.util.UUID

/**
 * App/service-scoped singleton keeping LAN discovery, Data-Mule persistence,
 * Fountain UDP receiver, live NetworkCallback auto-handoff, and Crowd-Beacon
 * auto-upload alive even when bottom sheets are closed.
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
            )
            lanManager = created
            return created
        }
    }

    fun start(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!initialized) {
            initialized = true
            // Restore persisted Data-Mule capsules across process restarts
            val muleFile = File(ctx.filesDir, "airchat_mule_queue.json")
            muleManager.attachPersistenceFile(muleFile)

            // Wire Crowd-Drop Beacon reassembly -> opportunistic Hybrid Internet Bridge upload
            CrowdBeaconRuntime.onCapsuleReassembled = { capsuleBytes ->
                val relay = SwarmTransferEngine.relayClient
                if (relay.status.value.connected) {
                    relay.sendEncrypted(capsuleBytes)
                } else {
                    muleManager.enqueue(
                        destinationHint = "beacon-bridge",
                        payloadPreview = "Crowd-Beacon capsule (${capsuleBytes.size}B)",
                        encryptedBytes = capsuleBytes
                    )
                }
            }

            // Wire decrypted Hybrid Relay messages into AirChat's chat pipeline
            SwarmTransferEngine.relayClient.onDecryptedPayload = { roomId, bytes ->
                val text = String(bytes, Charsets.UTF_8)
                val envelope = "WAN:$roomId:$text"
                MeshNetworkManager.meshRouter.routeLocalMessage(envelope)
            }
        }

        // Start zero-QR shared LAN discovery + Fountain UDP multicast receiver
        getLanDiscovery(ctx).start()
        SwarmTransferEngine.startFountainUdpReceiver()
        registerNetworkHandoffCallback(ctx)
        NetworkFabricManager.refresh(ctx, lanPeerCount = getLanDiscovery(ctx).peers.value.size)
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
                NetworkFabricManager.refresh(
                    context = context,
                    lanPeerCount = lanManager?.peers?.value?.size ?: 0
                )
                // Opportunistically flush pending Data-Mule capsules when any internet bridge appears
                if (SwarmTransferEngine.relayClient.status.value.connected) {
                    muleManager.flushToBridge { cap ->
                        SwarmTransferEngine.relayClient.sendEncrypted(cap.encryptedBytes)
                    }
                } else {
                    SwarmTransferEngine.relayClient.triggerReconnectIfConfigured()
                }
            }

            override fun onLost(network: Network) {
                NetworkFabricManager.refresh(
                    context = context,
                    lanPeerCount = lanManager?.peers?.value?.size ?: 0
                )
            }
        }
        networkCallback = cb
        try {
            cm.registerNetworkCallback(NetworkRequest.Builder().build(), cb)
        } catch (_: Exception) {}
    }
}
