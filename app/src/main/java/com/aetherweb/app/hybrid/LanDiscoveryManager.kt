package com.aetherweb.app.hybrid

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.util.concurrent.ConcurrentHashMap

data class LanPeer(
    val peerId: String,
    val name: String,
    val ip: String,
    val httpPort: Int,
    val source: String, // "mDNS" or "UDP"
    val lastSeenMs: Long = System.currentTimeMillis()
)

/**
 * Zero-QR, zero-hotspot local network discovery across ANY shared Wi-Fi, campus, office,
 * or internet-dead local router using both Android NsdManager (mDNS `_airchat._tcp.`)
 * and UDP multicast beacons (`239.255.77.77:48877`).
 */
class LanDiscoveryManager(
    private val context: Context,
    private val localPeerId: String,
    private val localNameProvider: () -> String,
    private val httpPort: Int = 8080
) {
    companion object {
        const val SERVICE_TYPE = "_airchat._tcp."
        const val MULTICAST_GROUP = "239.255.77.77"
        const val MULTICAST_PORT = 48877
        const val PEER_STALE_MS = 20_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    @Volatile private var isResolving = false
    private var udpSocket: MulticastSocket? = null
    private var beaconJob: Job? = null
    private var listenJob: Job? = null

    private val peerMap = ConcurrentHashMap<String, LanPeer>()
    private val _peers = MutableStateFlow<List<LanPeer>>(emptyList())
    val peers: StateFlow<List<LanPeer>> = _peers.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    @Volatile
    var onPeerDiscovered: ((LanPeer) -> Unit)? = null

    fun start() {
        if (_isRunning.value) return
        _isRunning.value = true
        acquireMulticastLock()
        startMdnsRegistration()
        startMdnsDiscovery()
        startUdpMulticast()
        NetworkFabricManager.refresh(context, lanPeerCount = peerMap.size)
    }

    fun stop() {
        _isRunning.value = false
        synchronized(resolveQueue) { resolveQueue.clear() }
        isResolving = false
        beaconJob?.cancel()
        listenJob?.cancel()
        beaconJob = null
        listenJob = null
        try { udpSocket?.close() } catch (_: Exception) {}
        udpSocket = null
        try {
            registrationListener?.let { nsdManager?.unregisterService(it) }
        } catch (_: Exception) {}
        try {
            discoveryListener?.let { nsdManager?.stopServiceDiscovery(it) }
        } catch (_: Exception) {}
        registrationListener = null
        discoveryListener = null
        releaseMulticastLock()
    }

    fun sendImmediateBeacon() {
        if (!_isRunning.value) return
        scope.launch { broadcastBeaconOnce() }
    }

    private fun acquireMulticastLock() {
        try {
            if (multicastLock == null) {
                multicastLock = wifiManager?.createMulticastLock("AirChatLanDiscovery")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) multicastLock?.acquire()
        } catch (e: Exception) {
            Log.w("LanDiscovery", "MulticastLock failed: ${e.message}")
        }
    }

    private fun releaseMulticastLock() {
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Exception) {}
    }

    private fun startMdnsRegistration() {
        val nsd = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "AirChat-${localPeerId.take(6)}"
            serviceType = SERVICE_TYPE
            port = httpPort
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                Log.i("LanDiscovery", "mDNS registered: ${serviceInfo.serviceName}")
            }
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w("LanDiscovery", "mDNS register failed: $errorCode")
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w("LanDiscovery", "registerService exception: ${e.message}")
        }
    }

    private fun startMdnsDiscovery() {
        val nsd = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("_airchat")) return
                if (service.serviceName.endsWith(localPeerId.take(6))) return
                enqueueResolve(service)
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                val pid = service.serviceName.removePrefix("AirChat-")
                if (peerMap.remove(pid) != null) publishPeers()
            }
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w("LanDiscovery", "discoverServices exception: ${e.message}")
        }
    }

    private fun enqueueResolve(service: NsdServiceInfo) {
        synchronized(resolveQueue) {
            resolveQueue.addLast(service)
            if (isResolving) return
            isResolving = true
        }
        resolveNext()
    }

    private fun resolveNext() {
        val next = synchronized(resolveQueue) {
            if (resolveQueue.isEmpty()) {
                isResolving = false
                return
            }
            resolveQueue.removeFirst()
        }
        val nsd = nsdManager ?: run { isResolving = false; return }
        try {
            @Suppress("DEPRECATION")
            nsd.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    resolveNext()
                }
                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    @Suppress("DEPRECATION")
                    val ip = resolved.host?.hostAddress
                    if (!ip.isNullOrBlank() && ip != "127.0.0.1") {
                        val pid = resolved.serviceName.removePrefix("AirChat-")
                        recordPeer(
                            LanPeer(
                                peerId = pid,
                                name = resolved.serviceName,
                                ip = ip,
                                httpPort = resolved.port,
                                source = "mDNS"
                            )
                        )
                    }
                    resolveNext()
                }
            })
        } catch (_: Exception) {
            resolveNext()
        }
    }

    private fun startUdpMulticast() {
        listenJob = scope.launch {
            try {
                val group = InetAddress.getByName(MULTICAST_GROUP)
                val sock = MulticastSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(MULTICAST_PORT))
                    try { joinGroup(group) } catch (_: Exception) {}
                }
                udpSocket = sock
                val buf = ByteArray(1024)
                while (isActive) {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    val senderIp = pkt.address?.hostAddress ?: continue
                    val raw = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
                    val json = runCatching { JSONObject(raw) }.getOrNull() ?: continue
                    if (json.optString("proto") != "airchat-lan-1") continue
                    val pid = json.optString("id")
                    if (pid.isBlank() || pid == localPeerId) continue
                    val peerName = json.optString("name", "AirChat Peer").ifBlank { "AirChat Peer" }
                    val port = json.optInt("port", httpPort)
                    recordPeer(
                        LanPeer(
                            peerId = pid,
                            name = peerName,
                            ip = senderIp,
                            httpPort = port,
                            source = "UDP"
                        )
                    )
                }
            } catch (e: Exception) {
                if (isActive) Log.w("LanDiscovery", "UDP listen stopped: ${e.message}")
            }
        }

        beaconJob = scope.launch {
            while (isActive) {
                broadcastBeaconOnce()
                pruneStalePeers()
                delay(3_500L)
            }
        }
    }

    private fun broadcastBeaconOnce() {
        val sock = udpSocket ?: return
        try {
            val payload = JSONObject().apply {
                put("proto", "airchat-lan-1")
                put("id", localPeerId)
                put("name", localNameProvider().ifBlank { android.os.Build.MODEL })
                put("port", httpPort)
            }.toString().toByteArray(Charsets.UTF_8)

            // 1. Multicast group for standard Wi-Fi routers
            val mcGroup = InetAddress.getByName(MULTICAST_GROUP)
            sock.send(DatagramPacket(payload, payload.size, mcGroup, MULTICAST_PORT))
            // 2. Limited broadcast fallback for APs filtering multicast
            val bcast = InetAddress.getByName("255.255.255.255")
            sock.send(DatagramPacket(payload, payload.size, bcast, MULTICAST_PORT))
        } catch (_: Exception) {}
    }

    private fun recordPeer(peer: LanPeer) {
        peerMap[peer.peerId] = peer
        onPeerDiscovered?.invoke(peer)
        publishPeers()
    }

    private fun pruneStalePeers() {
        val now = System.currentTimeMillis()
        var changed = false
        val it = peerMap.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (now - e.value.lastSeenMs > PEER_STALE_MS) {
                it.remove()
                changed = true
            }
        }
        if (changed) publishPeers()
    }

    private fun publishPeers() {
        val list = peerMap.values.sortedByDescending { it.lastSeenMs }
        _peers.value = list
        AppHybridRuntime.refreshFabric(context)
    }
}
