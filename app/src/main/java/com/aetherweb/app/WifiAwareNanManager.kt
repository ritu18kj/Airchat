package com.aetherweb.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.aware.AttachCallback
import android.net.wifi.aware.DiscoverySessionCallback
import android.net.wifi.aware.PeerHandle
import android.net.wifi.aware.PublishConfig
import android.net.wifi.aware.PublishDiscoverySession
import android.net.wifi.aware.SubscribeConfig
import android.net.wifi.aware.SubscribeDiscoverySession
import android.net.wifi.aware.WifiAwareManager
import android.net.wifi.aware.WifiAwareNetworkInfo
import android.net.wifi.aware.WifiAwareNetworkSpecifier
import android.net.wifi.aware.WifiAwareSession
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.aetherweb.app.acap.AcapEngine
import com.aetherweb.app.acap.RadioTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

data class WifiAwarePeer(
    val id: String,
    val label: String,
    val distanceMm: Int? = null,
    val lastSeenMs: Long = System.currentTimeMillis()
)

data class WifiAwareState(
    val hardwareSupported: Boolean = false,
    val isAttached: Boolean = false,
    val isPublishing: Boolean = false,
    val isSubscribing: Boolean = false,
    val status: String = "Idle",
    val discoveredPeers: List<WifiAwarePeer> = emptyList(),
    val activeDataPathIpv6: String? = null,
    val lastError: String? = null
)

/**
 * Real Android Wi-Fi Aware (Neighbor Awareness Networking / NAN) Manager (API 26+).
 *
 * Capabilities:
 *  - Zero-AP peer discovery on service `"airchat.acap.v1"`
 *  - Sub-meter RTT ranging when device hardware supports `WIFI_AWARE_RTT` (API 28+)
 *  - Automatic reporting into `AcapEngine.linkTable` (`RadioTier.WIFI_AWARE`)
 *  - High-speed direct Wi-Fi Aware Data Path (NDP, API 29+) via `WifiAwareNetworkSpecifier`
 *  - Safe capability-gated fallback with honest error status on unsupported phones
 */
@SuppressLint("MissingPermission")
class WifiAwareNanManager(private val context: Context) {
    companion object {
        const val SERVICE_NAME = "airchat.acap.v1"
        private const val TAG = "WifiAwareNan"
    }

    private val _state = MutableStateFlow(WifiAwareState())
    val state: StateFlow<WifiAwareState> = _state.asStateFlow()

    private var awareManager: WifiAwareManager? = null
    private var awareSession: WifiAwareSession? = null
    private var publishSession: PublishDiscoverySession? = null
    private var subscribeSession: SubscribeDiscoverySession? = null
    private var ndpCallback: ConnectivityManager.NetworkCallback? = null
    private val peerHandles = ConcurrentHashMap<String, PeerHandle>()
    private val lastNdpAttemptMs = ConcurrentHashMap<String, Long>()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var onDataPathReady: ((network: Network, peerIpv6: String, port: Int) -> Unit)? = null

    @Volatile
    var autoOpenDataPath: Boolean = true

    val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)

    init {
        _state.update {
            it.copy(
                hardwareSupported = isSupported,
                status = if (isSupported) "Ready (NAN available)" else "Unsupported on this device"
            )
        }
    }

    fun start(localLabel: String = "AirChat Node") {
        if (!isSupported) {
            _state.update {
                it.copy(
                    hardwareSupported = false,
                    status = "Wi-Fi Aware unavailable on this hardware",
                    lastError = "FEATURE_WIFI_AWARE missing"
                )
            }
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = context.applicationContext.getSystemService(Context.WIFI_AWARE_SERVICE) as? WifiAwareManager
        if (mgr == null || !mgr.isAvailable) {
            _state.update {
                it.copy(
                    hardwareSupported = true,
                    isAttached = false,
                    status = "Wi-Fi Aware temporarily unavailable (enable Wi-Fi)",
                    lastError = "WifiAwareManager.isAvailable == false"
                )
            }
            return
        }
        awareManager = mgr
        if (awareSession != null) return

        _state.update { it.copy(status = "Attaching NAN cluster…", lastError = null) }
        try {
            mgr.attach(object : AttachCallback() {
                override fun onAttached(session: WifiAwareSession) {
                    awareSession = session
                    _state.update {
                        it.copy(isAttached = true, status = "Attached to NAN cluster", lastError = null)
                    }
                    publishService(session, localLabel)
                    subscribeService(session)
                }

                override fun onAttachFailed() {
                    awareSession = null
                    _state.update {
                        it.copy(
                            isAttached = false,
                            status = "NAN attach failed",
                            lastError = "onAttachFailed (check permissions & Wi-Fi)"
                        )
                    }
                    Log.w(TAG, "Wi-Fi Aware attach failed")
                }
            }, mainHandler)
        } catch (e: SecurityException) {
            _state.update {
                it.copy(status = "Permission denied", lastError = e.message)
            }
        } catch (e: Exception) {
            _state.update {
                it.copy(status = "Attach error", lastError = e.message)
            }
        }
    }

    private fun publishService(session: WifiAwareSession, localLabel: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val infoBytes = localLabel.take(64).toByteArray(StandardCharsets.UTF_8)
        val configBuilder = PublishConfig.Builder()
            .setServiceName(SERVICE_NAME)
            .setServiceSpecificInfo(infoBytes)
            .setPublishType(PublishConfig.PUBLISH_TYPE_UNSOLICITED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try { configBuilder.setRangingEnabled(true) } catch (_: Exception) {}
        }
        try {
            session.publish(configBuilder.build(), object : DiscoverySessionCallback() {
                override fun onPublishStarted(session: PublishDiscoverySession) {
                    publishSession = session
                    _state.update { it.copy(isPublishing = true, status = "NAN Publishing + Scanning") }
                }

                override fun onMessageReceived(peerHandle: PeerHandle, message: ByteArray) {
                    val text = String(message, StandardCharsets.UTF_8)
                    val peerId = "nan_${peerHandle.hashCode().toUInt().toString(16)}"
                    peerHandles[peerId] = peerHandle
                    recordPeer(peerId, text.ifBlank { "NAN Peer" }, distanceMm = null)
                }

                override fun onSessionConfigFailed() {
                    _state.update { it.copy(isPublishing = false, lastError = "Publish config failed") }
                }
            }, mainHandler)
        } catch (e: Exception) {
            _state.update { it.copy(lastError = "Publish error: ${e.message}") }
        }
    }

    private fun subscribeService(session: WifiAwareSession) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val configBuilder = SubscribeConfig.Builder()
            .setServiceName(SERVICE_NAME)
            .setSubscribeType(SubscribeConfig.SUBSCRIBE_TYPE_PASSIVE)
        try {
            session.subscribe(configBuilder.build(), object : DiscoverySessionCallback() {
                override fun onSubscribeStarted(session: SubscribeDiscoverySession) {
                    subscribeSession = session
                    _state.update { it.copy(isSubscribing = true, status = "NAN Active (1-hop discovery)") }
                }

                override fun onServiceDiscovered(
                    peerHandle: PeerHandle,
                    serviceSpecificInfo: ByteArray,
                    matchFilter: List<ByteArray>
                ) {
                    handleDiscovered(peerHandle, serviceSpecificInfo, distanceMm = null)
                }

                override fun onServiceDiscoveredWithinRange(
                    peerHandle: PeerHandle,
                    serviceSpecificInfo: ByteArray,
                    matchFilter: List<ByteArray>,
                    distanceMm: Int
                ) {
                    handleDiscovered(peerHandle, serviceSpecificInfo, distanceMm = distanceMm)
                }

                override fun onSessionConfigFailed() {
                    _state.update { it.copy(isSubscribing = false, lastError = "Subscribe config failed") }
                }
            }, mainHandler)
        } catch (e: Exception) {
            _state.update { it.copy(lastError = "Subscribe error: ${e.message}") }
        }
    }

    private fun handleDiscovered(peerHandle: PeerHandle, serviceSpecificInfo: ByteArray, distanceMm: Int?) {
        val label = String(serviceSpecificInfo, StandardCharsets.UTF_8).trim().ifBlank { "NAN Peer" }
        val peerId = "nan_${peerHandle.hashCode().toUInt().toString(16)}"
        peerHandles[peerId] = peerHandle
        recordPeer(peerId, label, distanceMm)
    }

    private fun recordPeer(peerId: String, label: String, distanceMm: Int?) {
        // Approximate RSSI from ranging distance when available for ETX scoring
        val approxRssi = if (distanceMm != null && distanceMm > 0) {
            val meters = distanceMm / 1000.0
            (-45 - (20 * kotlin.math.log10(maxOf(meters, 0.5)))).toInt().coerceIn(-95, -35)
        } else -62

        AcapEngine.recordNeighborSeen(
            nodeId = peerId,
            displayName = label,
            radioTier = RadioTier.WIFI_AWARE,
            rssiDbm = approxRssi,
            delivered = true
        )
        _state.update { cur ->
            val updated = cur.discoveredPeers.filterNot { it.id == peerId } +
                WifiAwarePeer(id = peerId, label = label, distanceMm = distanceMm)
            cur.copy(discoveredPeers = updated.takeLast(24))
        }
        // Automatically bind a high-speed NDP data path when supported and idle (throttled per peer)
        if (autoOpenDataPath &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            _state.value.activeDataPathIpv6 == null
        ) {
            val now = System.currentTimeMillis()
            val prev = lastNdpAttemptMs[peerId] ?: 0L
            if (now - prev >= 25_000L) {
                lastNdpAttemptMs[peerId] = now
                openDataPath(peerId = peerId, port = 8888)
            }
        }
    }

    /**
     * Opens a direct, high-speed Wi-Fi Aware Data Path (NDP) to a discovered NAN peer (API 29+).
     */
    fun openDataPath(peerId: String, port: Int = 8890, pskPassphrase: String = "AirChatNanMeshKey") {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            _state.update { it.copy(lastError = "Wi-Fi Aware NDP requires Android 10+") }
            return
        }
        val session = subscribeSession ?: publishSession ?: return
        val peerHandle = peerHandles[peerId] ?: return
        try {
            val specifier = WifiAwareNetworkSpecifier.Builder(session, peerHandle)
                .setPskPassphrase(pskPassphrase.padEnd(8, '0').take(63))
                .setPort(port)
                .build()
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI_AWARE)
                .setNetworkSpecifier(specifier)
                .build()
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            ndpCallback?.let { try { cm.unregisterNetworkCallback(it) } catch (_: Exception) {} }
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val info = caps.transportInfo as? WifiAwareNetworkInfo
                    val ipv6 = info?.peerIpv6Addr?.hostAddress
                    if (!ipv6.isNullOrBlank()) {
                        _state.update {
                            it.copy(activeDataPathIpv6 = ipv6, status = "NDP connected ($ipv6)")
                        }
                        onDataPathReady?.invoke(network, ipv6, port)
                        Log.i(TAG, "Wi-Fi Aware NDP ready at [$ipv6]:$port")
                    }
                }

                override fun onLost(network: Network) {
                    _state.update { it.copy(activeDataPathIpv6 = null, status = "NAN NDP lost") }
                }

                override fun onUnavailable() {
                    _state.update { it.copy(lastError = "NAN NDP unavailable") }
                }
            }
            ndpCallback = cb
            cm.requestNetwork(request, cb)
            _state.update { it.copy(status = "Requesting NDP to $peerId…") }
        } catch (e: Exception) {
            _state.update { it.copy(lastError = "NDP error: ${e.message}") }
        }
    }

    fun stop() {
        try {
            ndpCallback?.let {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(it)
            }
        } catch (_: Exception) {}
        ndpCallback = null
        try { publishSession?.close() } catch (_: Exception) {}
        try { subscribeSession?.close() } catch (_: Exception) {}
        try { awareSession?.close() } catch (_: Exception) {}
        publishSession = null
        subscribeSession = null
        awareSession = null
        peerHandles.clear()
        lastNdpAttemptMs.clear()
        lastNdpAttemptMs.clear()
        _state.update {
            it.copy(
                isAttached = false,
                isPublishing = false,
                isSubscribing = false,
                activeDataPathIpv6 = null,
                status = if (isSupported) "Stopped" else "Unsupported on this device"
            )
        }
    }
}
