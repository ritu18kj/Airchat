package com.aetherweb.app

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

class WifiSocketManager(
    private val context: Context,
    private val localNodeId: String
) {
    private val TCP_PORT = 8888
    private val UDP_PORT = 8889
    private val SERVICE_TYPE = "_meshchat._tcp."
    private val SERVICE_NAME = "MeshChat_${localNodeId.take(4)}"

    private val scope = CoroutineScope(Dispatchers.IO + Job())
    
    private var serverSocket: ServerSocket? = null
    private var udpSocket: DatagramSocket? = null
    private var multicastLock: android.net.wifi.WifiManager.MulticastLock? = null

    
    // Connected peers: map of IP address to Socket and PrintWriter
    val activeConnections = ConcurrentHashMap<String, Pair<Socket, PrintWriter>>()
    val activeWifiNodes = kotlinx.coroutines.flow.MutableStateFlow<Map<String, String>>(emptyMap())
    private val peerNames = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val lastHeartbeatMap = ConcurrentHashMap<String, Long>()
    var onClientDisconnected: ((String) -> Unit)? = null

    private val _incomingPackets = MutableSharedFlow<String>(extraBufferCapacity = 50)
    val incomingPackets = _incomingPackets.asSharedFlow()

    private val nsdManager: NsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    fun start() {
        MeshNetworkManager.initializeKeys()
        try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            multicastLock = wifiManager.createMulticastLock("MeshChat:MulticastLock")
            multicastLock?.setReferenceCounted(true)
            multicastLock?.acquire()
        } catch (e: Exception) {}
        
        startTcpServer()
        startUdpDiscovery()
        registerService()
        discoverServices()
        pollGateway()
        startHeartbeatEngine()
    }

    private fun startHeartbeatEngine() {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                val now = System.currentTimeMillis()
                
                // Adaptive Duty Cycle for Wi-Fi Socket Keep-Alives:
                // Only send UDP ping if no traffic was exchanged in the last 10 seconds.
                try {
                    val pingMsg = "SYS_HEARTBEAT_PING:${NetworkUtils.getLocalIpAddress()}".toByteArray()
                    activeConnections.keys.forEach { ip ->
                        val lastSeen = lastHeartbeatMap[ip] ?: 0L
                        if (now - lastSeen >= 10000) {
                            val packet = DatagramPacket(pingMsg, pingMsg.size, java.net.InetAddress.getByName(ip), UDP_PORT)
                            udpSocket?.send(packet)
                        }
                    }
                } catch (e: Exception) {}
                
                activeConnections.keys.toList().forEach { ip ->
                    // Check timeout (adaptive 30s threshold)
                    val lastSeen = lastHeartbeatMap[ip] ?: now
                    if (now - lastSeen > 30000) {
                        Log.d("WifiSocketManager", "Peer $ip timed out (30s). Disconnecting.")
                        disconnectClient(ip)
                    }
                }
                
                kotlinx.coroutines.delay(12000) // Adaptive 12s heartbeat interval to conserve battery
            }
        }
    }

    private fun startUdpDiscovery() {
        scope.launch {
            try {
                udpSocket = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress(UDP_PORT))
                    broadcast = true
                }
                
                // Receiver loop
                launch {
                    val buffer = ByteArray(1024)
                    while (isActive) {
                        val sock = udpSocket
                        if (sock == null || sock.isClosed) break
                        try {
                            val packet = DatagramPacket(buffer, buffer.size)
                            sock.receive(packet)
                            val senderIp = packet.address?.hostAddress ?: continue
                            val message = String(packet.data, 0, packet.length)
                            if (message.startsWith("MESH_DISCOVERY:")) {
                                val port = message.split(":")[1].toIntOrNull() ?: TCP_PORT
                                if (!activeConnections.containsKey(senderIp) && senderIp != NetworkUtils.getLocalIpAddress()) {
                                    connectToPeer(senderIp, port)
                                }
                            } else if (message.startsWith("SYS_HEARTBEAT_PING:")) {
                                lastHeartbeatMap[senderIp] = System.currentTimeMillis()
                                val pongMsg = "SYS_HEARTBEAT_PONG:${NetworkUtils.getLocalIpAddress()}".toByteArray()
                                val pongPacket = DatagramPacket(pongMsg, pongMsg.size, java.net.InetAddress.getByName(senderIp), UDP_PORT)
                                sock.send(pongPacket)
                            } else if (message.startsWith("SYS_HEARTBEAT_PONG:")) {
                                lastHeartbeatMap[senderIp] = System.currentTimeMillis()
                            } else if (message.startsWith("{\"type\":\"cluster_beacon\"")) {
                                val shouldExpand = WifiClusterBridgeManager.handleClusterBeacon(message, senderIp)
                                if (shouldExpand) {
                                    _incomingPackets.tryEmit("SYS_TRIGGER_SECONDARY_CLUSTER:$senderIp")
                                }
                            }
                        } catch (e: java.net.SocketException) {
                            if (udpSocket == null || sock.isClosed) break
                        } catch (e: Exception) {
                            if (udpSocket == null || sock.isClosed) break
                            Log.e("WifiSocketManager", "UDP Receive error", e)
                            kotlinx.coroutines.delay(250)
                        }
                    }
                }
                
                // Sender loop
                launch {
                    while (isActive) {
                        try {
                            if (udpSocket != null) {
                                val msg = "MESH_DISCOVERY:$TCP_PORT"
                                val data = msg.toByteArray()
                                val packet = DatagramPacket(data, data.size, InetAddress.getByName("255.255.255.255"), UDP_PORT)
                                udpSocket?.send(packet)
                                
                                // Also try common subnet broadcasts
                                val localIp = NetworkUtils.getLocalIpAddress()
                                if (localIp != "127.0.0.1") {
                                    val parts = localIp.split(".")
                                    if (parts.size == 4) {
                                        val subnetBcast = "${parts[0]}.${parts[1]}.${parts[2]}.255"
                                        val subnetPacket = DatagramPacket(data, data.size, InetAddress.getByName(subnetBcast), UDP_PORT)
                                        udpSocket?.send(subnetPacket)
                                    }
                                }
                            }
                        } catch (e: Exception) {}
                        kotlinx.coroutines.delay(3000)
                    }
                }
            } catch (e: Exception) {
                Log.e("WifiSocketManager", "UDP Setup error", e)
            }
        }
    }

    @Volatile
    private var lastSubnetSweepMs: Long = 0L

    fun connectToPeer(
        ip: String,
        port: Int = TCP_PORT,
        network: android.net.Network? = null,
        allowLoopback: Boolean = false,
        connectTimeoutMs: Int = 2200
    ) {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank() || cleanIp == "0.0.0.0" || activeConnections.containsKey(cleanIp)) return
        if (cleanIp == "127.0.0.1" && !allowLoopback) return
        scope.launch {
            try {
                Log.d("WifiSocketManager", "Connecting to discovered peer: $cleanIp:$port")
                val socket = Socket().apply {
                    tcpNoDelay = true
                    keepAlive = true
                    sendBufferSize = 64 * 1024
                    receiveBufferSize = 64 * 1024
                }
                // Bind explicitly to TRANSPORT_WIFI if available so randomized 10.x.x.x / 192.168.x.x
                // local hotspot IPs never accidentally route out over the 5G cellular 10.x.x.x interface!
                // Skip network binding for USB adb / Emulator loopback (127.0.0.1 / 10.0.2.2).
                val isLoopbackOrEmulator = cleanIp == "127.0.0.1" || cleanIp == "localhost" || cleanIp == "10.0.2.2"
                if (!isLoopbackOrEmulator) {
                    val targetNet = network ?: NetworkUtils.findWifiNetwork(context)
                    try {
                        targetNet?.bindSocket(socket)
                    } catch (_: Exception) {}
                }
                socket.connect(java.net.InetSocketAddress(cleanIp, port), connectTimeoutMs)
                handleNewConnection(cleanIp, socket)
            } catch (e: Exception) {}
        }
    }

    fun connectToManualPeerIp(ip: String) {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return
        connectToPeer(cleanIp, TCP_PORT, allowLoopback = false, connectTimeoutMs = 3000)
    }

    /**
     * Triggers an immediate gateway + /24 subnet discovery probe (e.g. when Wi-Fi IP changes or permissions are granted).
     */
    fun triggerImmediateDiscovery() {
        lastSubnetSweepMs = 0L
        scope.launch {
            probeGatewaysAndSubnetOnce()
        }
    }

    private suspend fun probeGatewaysAndSubnetOnce() {
        if (activeConnections.isNotEmpty()) return
        try {
            val myIp = NetworkUtils.getLocalIpAddress()

            // 1. Query exact live Wi-Fi Gateway & BLE-discovered Host IPs (supports randomized 10.x.x.x and 192.168.x.x)
            val liveGateways = NetworkUtils.getActiveWifiGatewayIps(context)
            for (gwIp in liveGateways) {
                if (!activeConnections.containsKey(gwIp) && gwIp != myIp) {
                    connectToPeer(gwIp, TCP_PORT)
                }
            }

            // 2. Try standard Android, Samsung, Windows 11 Mobile Hotspot (192.168.137.1) & Emulator Host (10.0.2.2) IPs
            val commonHotspotIps = listOf(
                "192.168.43.1",
                "192.168.49.1",
                "192.168.137.1",
                "192.168.1.1",
                "192.168.0.1",
                "10.0.0.1",
                "10.42.0.1",
                "10.0.2.2"
            )
            for (hip in commonHotspotIps) {
                if (!activeConnections.containsKey(hip) && hip != myIp) {
                    connectToPeer(hip, TCP_PORT, allowLoopback = hip == "10.0.2.2")
                }
            }

            // 3. Probe active /24 subnet gateway candidates (.1, .254, .43, .129) + bounded /24 peer sweep
            if (myIp != "127.0.0.1") {
                val parts = myIp.split(".")
                if (parts.size == 4) {
                    val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
                    val myHostOctet = parts[3].toIntOrNull() ?: -1
                    val possibleGateways = listOf(
                        "$prefix.1",
                        "$prefix.254",
                        "$prefix.43",
                        "$prefix.129"
                    )
                    for (pg in possibleGateways) {
                        if (!activeConnections.containsKey(pg) && pg != myIp) {
                            connectToPeer(pg, TCP_PORT)
                        }
                    }

                    // 4. Gentle bounded async /24 TCP port-8888 sweep every 90s when routers drop UDP broadcast (zero Wi-Fi stutter)
                    val now = System.currentTimeMillis()
                    if (activeConnections.isEmpty() && now - lastSubnetSweepMs > 90_000L) {
                        lastSubnetSweepMs = now
                        scope.launch {
                            val wifiNet = NetworkUtils.findWifiNetwork(context)
                            for (batchStart in 2..253 step 28) {
                                if (activeConnections.isNotEmpty()) break
                                val jobs = (batchStart until (batchStart + 28).coerceAtMost(254)).mapNotNull { host ->
                                    if (host == myHostOctet || host == 43 || host == 129) null
                                    else {
                                        val candidateIp = "$prefix.$host"
                                        if (activeConnections.containsKey(candidateIp)) null
                                        else launch {
                                            connectToPeer(
                                                ip = candidateIp,
                                                port = TCP_PORT,
                                                network = wifiNet,
                                                connectTimeoutMs = 350
                                            )
                                        }
                                    }
                                }
                                jobs.forEach { it.join() }
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {}
    }

    private fun pollGateway() {
        scope.launch {
            while (isActive) {
                probeGatewaysAndSubnetOnce()
                kotlinx.coroutines.delay(5000)
            }
        }
    }


    private fun startTcpServer() {
        scope.launch {
            try {
                if (MeshNetworkManager.roomAesKey == null) {
                    MeshNetworkManager.roomAesKey = CryptoManager.generateAESKey()
                }
                serverSocket = ServerSocket().apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress(TCP_PORT))
                }
                Log.d("WifiSocketManager", "TCP Server listening on $TCP_PORT")
                while (isActive) {
                    val socket = serverSocket?.accept() ?: break
                    val clientIp = socket.inetAddress?.hostAddress ?: "Unknown"
                    handleNewConnection(clientIp, socket)
                }
            } catch (e: Exception) {
                Log.e("WifiSocketManager", "TCP Server error", e)
            }
        }
    }

    private fun registerService() {
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = SERVICE_NAME
            serviceType = SERVICE_TYPE
            port = TCP_PORT
        }

        registrationListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(NsdServiceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(arg0: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }

        try {
            nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, registrationListener)
        } catch (e: Exception) {}
    }

    private fun discoverServices() {
        discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType == SERVICE_TYPE && service.serviceName != SERVICE_NAME) {
                    try {
                        nsdManager.resolveService(service, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                                val host = serviceInfo.host
                                val port = serviceInfo.port
                                if (host != null && host.hostAddress != NetworkUtils.getLocalIpAddress()) {
                                    connectToPeer(host.hostAddress!!, port)
                                }
                            }
                        })
                    } catch (e: Exception) {}
                }
            }
            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                try { nsdManager.stopServiceDiscovery(this) } catch (e: Exception) {}
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }

        try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        } catch (e: Exception) {}
    }
    private fun handleNewConnection(ip: String, socket: Socket) {
        scope.launch {
            try {
                try {
                    socket.tcpNoDelay = true
                    socket.keepAlive = true
                    socket.sendBufferSize = 64 * 1024
                    socket.receiveBufferSize = 64 * 1024
                } catch (e: Exception) {}
                val out = PrintWriter(socket.getOutputStream(), true)
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                
                activeConnections[ip] = Pair(socket, out)
                lastHeartbeatMap[ip] = System.currentTimeMillis()
                val myName = android.os.Build.MODEL
                val rsaPair = MeshNetworkManager.myRsaKeyPair ?: run {
                    MeshNetworkManager.initializeKeys()
                    MeshNetworkManager.myRsaKeyPair ?: CryptoManager.generateRSAKeyPair()
                }
                val myPubKey = CryptoManager.getPublicKeyAsString(rsaPair.public)
                out.println("WIFI_HANDSHAKE_V2:$myName:$myPubKey")
                
                if (!peerNames.containsKey(ip)) peerNames[ip] = ip
                activeWifiNodes.value = peerNames.toMap()
                DiagnosticLogger.log("WiFi Direct", "Connected", "Peer connected from $ip", EventStatus.SUCCESS)

                // Register in WifiClusterBridgeManager routing table
                val currentClusterId = WifiClusterBridgeManager.bridgeState.value.currentClusterId
                WifiClusterBridgeManager.registerPeerRoute(
                    nodeId = ip,
                    ipAddress = ip,
                    port = TCP_PORT,
                    clusterId = currentClusterId,
                    isDirect = true,
                    hops = 1
                )
                WifiClusterBridgeManager.checkClusterCapacity(activeConnections.size, MeshNetworkManager.uiState.value.isHotspotActive)
                
                while (isActive) {
                    val line = reader.readLine() ?: break
                    lastHeartbeatMap[ip] = System.currentTimeMillis()
                    
                    if (line == "SYS_HEARTBEAT_PING") {
                        out.println("SYS_HEARTBEAT_PONG")
                    } else if (line == "SYS_HEARTBEAT_PONG") {
                        // Already updated lastHeartbeatMap above
                    } else if (line.startsWith("WIFI_HANDSHAKE_V2:")) {
                        val parts = line.split(":", limit = 3)
                        if (parts.size == 3) {
                            val peerName = parts[1]
                            val peerPubKeyBase64 = parts[2]
                            peerNames[ip] = peerName
                            activeWifiNodes.value = peerNames.toMap()
                            
                            val aesKey = MeshNetworkManager.roomAesKey
                            if (aesKey != null) {
                                try {
                                    val peerPubKey = CryptoManager.getPublicKeyFromString(peerPubKeyBase64)
                                    val exportedAes = CryptoManager.exportAESKey(aesKey)
                                    val encryptedAes = CryptoManager.encryptRSA(exportedAes.toByteArray(), peerPubKey)
                                    out.println("SYS_WIFI_AES_KEY:$encryptedAes")
                                } catch (e: Exception) {
                                    Log.e("WifiSocketManager", "Failed to encrypt AES key for peer $ip", e)
                                }
                            }
                            _incomingPackets.tryEmit("SYS_WIFI_PEER_JOINED:$ip")
                        }
                    } else if (line.startsWith("SYS_WIFI_AES_KEY:")) {
                        val encryptedAes = line.removePrefix("SYS_WIFI_AES_KEY:")
                        try {
                            val decryptedAesBytes = CryptoManager.decryptRSA(encryptedAes, MeshNetworkManager.myRsaKeyPair!!.private)
                            val exportedAes = String(decryptedAesBytes)
                            MeshNetworkManager.roomAesKey = CryptoManager.importAESKey(exportedAes)
                            Log.d("WifiSocketManager", "Successfully received and imported Room AES Key")
                        } catch (e: Exception) {
                            Log.e("WifiSocketManager", "Failed to decrypt AES key from peer", e)
                        }
                    } else if (line.startsWith("WIFI_HANDSHAKE:")) {
                        peerNames[ip] = line.removePrefix("WIFI_HANDSHAKE:")
                        activeWifiNodes.value = peerNames.toMap()
                        _incomingPackets.tryEmit("SYS_WIFI_PEER_JOINED:$ip")
                    } else {
                        _incomingPackets.tryEmit(line)
                    }
                }
            } catch (e: Exception) {
            } finally {
                disconnectClient(ip)
            }
        }
    }

    fun hasActiveConnections(): Boolean {
        return activeConnections.isNotEmpty()
    }

    fun approvePeer(ip: String, peerPubKeyBase64: String) {
        scope.launch {
            val out = activeConnections[ip]?.second
            val aesKey = MeshNetworkManager.roomAesKey
            if (out != null && aesKey != null) {
                try {
                    val peerPubKey = CryptoManager.getPublicKeyFromString(peerPubKeyBase64)
                    val exportedAes = CryptoManager.exportAESKey(aesKey)
                    val encryptedAes = CryptoManager.encryptRSA(exportedAes.toByteArray(), peerPubKey)
                    out.println("SYS_WIFI_AES_KEY:$encryptedAes")
                    _incomingPackets.tryEmit("SYS_WIFI_PEER_JOINED:$ip")
                } catch (e: Exception) {
                    Log.e("WifiSocketManager", "Failed to encrypt AES key for peer", e)
                }
            }
        }
    }

    fun disconnectClient(ip: String) {
        activeConnections[ip]?.first?.let {
            try { it.close() } catch (e: Exception) {}
        }
        activeConnections.remove(ip)
        peerNames.remove(ip)
        lastHeartbeatMap.remove(ip)
        activeWifiNodes.value = peerNames.toMap()
        WifiClusterBridgeManager.removePeerRoute(ip)
        WifiClusterBridgeManager.checkClusterCapacity(activeConnections.size, MeshNetworkManager.uiState.value.isHotspotActive)
        try {
            onClientDisconnected?.invoke(ip)
        } catch (e: Exception) {
            Log.e("WifiSocketManager", "Error in onClientDisconnected callback", e)
        }
    }

    fun broadcastPacket(payload: String) {
        val deadIps = mutableListOf<String>()
        activeConnections.forEach { (ip, pair) ->
            try {
                val safePayload = payload.replace("\n", "")
                pair.second.println(safePayload)
                if (pair.second.checkError()) {
                    deadIps.add(ip)
                }
            } catch (e: Exception) {
                deadIps.add(ip)
            }
        }
        deadIps.forEach { disconnectClient(it) }
    }

    fun stop() {
        tearDown()
    }
    
    private fun tearDown() {
        try {
            registrationListener?.let { nsdManager.unregisterService(it) }
        } catch (e: Exception) {}
        registrationListener = null

        try {
            discoveryListener?.let { nsdManager.stopServiceDiscovery(it) }
        } catch (e: Exception) {}
        discoveryListener = null
        
        broadcastPacket("SYS_ROOM_CLOSED")

        activeConnections.values.forEach { (socket, _) ->
            try { socket.close() } catch (e: Exception) {}
        }
                activeConnections.clear()
        activeWifiNodes.value = emptyMap()
        peerNames.clear()
        try { multicastLock?.release() } catch (e: Exception) {}

        
        try { serverSocket?.close() } catch (e: Exception) {}
        serverSocket = null
        
        try { udpSocket?.close() } catch (e: Exception) {}
        udpSocket = null
    }
}
