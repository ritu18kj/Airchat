package com.aetherweb.app

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class HotspotBandPolicy(val label: String) {
    AUTO_BY_DEMAND("Auto (5GHz speed / 2.4GHz reach)"),
    PREFER_2_4GHZ_RANGE("2.4 GHz (Max Wall Reach)"),
    PREFER_5GHZ_SPEED("5 GHz (Max Speed)")
}

data class HotspotInfo(
    val isActive: Boolean = false,
    val ssid: String = "",
    val password: String = "",
    val operatingBand: String = "Auto",
    val bandPolicy: HotspotBandPolicy = HotspotBandPolicy.AUTO_BY_DEMAND,
    val easyConnectSupported: Boolean = false,
    val error: String? = null
)

class HotspotManager(private val context: Context) {
    companion object {
        /**
         * Generates a spec-compliant, properly escaped WPA/WPA2 Wi-Fi QR payload (`WIFI:T:WPA;S:...;P:...;;`).
         */
        fun buildStandardWifiQrPayload(ssid: String, password: String, hidden: Boolean = false): String {
            fun esc(s: String): String = s
                .replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace(",", "\\,")
                .replace(":", "\\:")
                .replace("\"", "\\\"")
            val auth = if (password.isBlank() || password == "PRIVATE") "nopass" else "WPA"
            val passPart = if (auth == "nopass") "" else "P:${esc(password)};"
            val hiddenPart = if (hidden) "H:true;" else ""
            return "WIFI:T:$auth;S:${esc(ssid)};$passPart$hiddenPart;".let {
                if (it.endsWith(";;")) it else "$it;"
            }
        }

        fun bandLabelFromSoftApBand(band: Int): String = when (band) {
            1 -> "2.4 GHz"
            2 -> "5 GHz"
            4 -> "6 GHz"
            else -> "Auto"
        }

        fun resolveWifiDirectOperatingBand(policy: HotspotBandPolicy, isLargeTransfer: Boolean = false): Int {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
            return when (policy) {
                HotspotBandPolicy.PREFER_5GHZ_SPEED -> android.net.wifi.p2p.WifiP2pConfig.GROUP_OWNER_BAND_5GHZ
                HotspotBandPolicy.PREFER_2_4GHZ_RANGE -> android.net.wifi.p2p.WifiP2pConfig.GROUP_OWNER_BAND_2GHZ
                HotspotBandPolicy.AUTO_BY_DEMAND -> if (isLargeTransfer) {
                    android.net.wifi.p2p.WifiP2pConfig.GROUP_OWNER_BAND_5GHZ
                } else {
                    android.net.wifi.p2p.WifiP2pConfig.GROUP_OWNER_BAND_2GHZ
                }
            }
        }
    }

    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    val isEasyConnectSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            try { wifiManager?.isEasyConnectSupported == true } catch (_: Exception) { false }

    private val _bandPolicy = MutableStateFlow(HotspotBandPolicy.AUTO_BY_DEMAND)
    val bandPolicy: StateFlow<HotspotBandPolicy> = _bandPolicy.asStateFlow()

    private val _roomPin = MutableStateFlow(generateFreshRoomPin())
    val roomPin: StateFlow<String> = _roomPin.asStateFlow()

    private val _hotspotState = MutableStateFlow(HotspotInfo(easyConnectSupported = isEasyConnectSupported))
    val hotspotState: StateFlow<HotspotInfo> = _hotspotState.asStateFlow()

    fun generateFreshRoomPin(): String {
        val code = 100000 + java.security.SecureRandom().nextInt(900000)
        return code.toString()
    }

    fun rotateRoomPin(): String {
        val pin = generateFreshRoomPin()
        _roomPin.value = pin
        return pin
    }

    fun setBandPolicy(policy: HotspotBandPolicy) {
        _bandPolicy.value = policy
        _hotspotState.value = _hotspotState.value.copy(bandPolicy = policy)
        DiagnosticLogger.log("Hotspot", "Band Policy", "Updated Wi-Fi band policy to ${policy.label}", EventStatus.INFO)
    }

    /**
     * Launches Android 10+ Wi-Fi Easy Connect (DPP) provisioning intent from a scanned `DPP:` URI.
     * Returns true if the system provisioning activity was started cleanly.
     */
    fun launchEasyConnectProvisioning(dppUri: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !isEasyConnectSupported) return false
        if (!dppUri.startsWith("DPP:", ignoreCase = true)) return false
        return try {
            val intent = android.content.Intent(android.provider.Settings.ACTION_PROCESS_WIFI_EASY_CONNECT_URI).apply {
                data = android.net.Uri.parse(dppUri)
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w("HotspotManager", "Easy Connect DPP launch failed: ${e.message}")
            false
        }
    }

    /**
     * Creates a band-aware Wi-Fi Direct Group (API 29+) using the active [HotspotBandPolicy].
     * Automatically falls back to `GROUP_OWNER_BAND_AUTO` if DFS/hardware rejects 5 GHz.
     */
    @SuppressLint("MissingPermission")
    fun createBandAwareWifiDirectGroup(
        isLargeTransfer: Boolean = false,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            onResult(false, "Requires Android 10+")
            return
        }
        val p2p = context.applicationContext.getSystemService(Context.WIFI_P2P_SERVICE) as? android.net.wifi.p2p.WifiP2pManager
        if (p2p == null) {
            onResult(false, "Wi-Fi Direct unavailable")
            return
        }
        val channel = p2p.initialize(context, Looper.getMainLooper(), null)
        val policy = _bandPolicy.value
        val targetBand = resolveWifiDirectOperatingBand(policy, isLargeTransfer)
        val bandName = if (targetBand == android.net.wifi.p2p.WifiP2pConfig.GROUP_OWNER_BAND_5GHZ) "5 GHz" else "2.4 GHz"
        try {
            val cfg = android.net.wifi.p2p.WifiP2pConfig.Builder()
                .setNetworkName("DIRECT-AC-AirChat")
                .setPassphrase("AirChatMesh5G")
                .setGroupOperatingBand(targetBand)
                .build()
            p2p.createGroup(channel, cfg, object : android.net.wifi.p2p.WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    _hotspotState.value = _hotspotState.value.copy(operatingBand = bandName)
                    DiagnosticLogger.log("Wi-Fi Direct", "Group Created", "Band-aware group active on $bandName", EventStatus.SUCCESS)
                    onResult(true, bandName)
                }

                override fun onFailure(reason: Int) {
                    // Graceful hardware fallback to AUTO band if 5 GHz channel rejected
                    if (targetBand == android.net.wifi.p2p.WifiP2pConfig.GROUP_OWNER_BAND_5GHZ) {
                        val fallbackCfg = android.net.wifi.p2p.WifiP2pConfig.Builder()
                            .setNetworkName("DIRECT-AC-AirChat")
                            .setPassphrase("AirChatMesh5G")
                            .setGroupOperatingBand(android.net.wifi.p2p.WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
                            .build()
                        p2p.createGroup(channel, fallbackCfg, object : android.net.wifi.p2p.WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                _hotspotState.value = _hotspotState.value.copy(operatingBand = "Auto (2.4/5 GHz)")
                                onResult(true, "Auto (5 GHz fallback)")
                            }
                            override fun onFailure(fallbackReason: Int) {
                                onResult(false, "Wi-Fi Direct failed ($fallbackReason)")
                            }
                        })
                    } else {
                        onResult(false, "Wi-Fi Direct failed ($reason)")
                    }
                }
            })
        } catch (e: Exception) {
            onResult(false, e.message ?: "Wi-Fi Direct error")
        }
    }

    var activeNetworkCallback: android.net.ConnectivityManager.NetworkCallback? = null

    @SuppressLint("MissingPermission")
    fun startHotspot() {
        if (wifiManager == null) {
            _hotspotState.value = HotspotInfo(isActive = false, error = "Wi-Fi Manager not available on this device")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                wifiManager.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation?) {
                        super.onStarted(reservation)
                        this@HotspotManager.reservation = reservation
                        try {
                            val rawSsid: String
                            val rawPass: String
                            var operatingBand = "Auto"
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                val softApConfig = reservation?.softApConfiguration
                                rawSsid = softApConfig?.ssid ?: "Unknown"
                                rawPass = softApConfig?.passphrase ?: ""
                                operatingBand = try {
                                    val bandVal = softApConfig?.let { cfg ->
                                        runCatching {
                                            val m = cfg.javaClass.getMethod("getBand")
                                            (m.invoke(cfg) as? Int) ?: 0
                                        }.getOrElse {
                                            runCatching {
                                                val m = cfg.javaClass.getMethod("getBands")
                                                (m.invoke(cfg) as? IntArray)?.firstOrNull() ?: 0
                                            }.getOrDefault(0)
                                        }
                                    } ?: 0
                                    bandLabelFromSoftApBand(bandVal)
                                } catch (_: Exception) { "Auto" }
                            } else {
                                @Suppress("DEPRECATION")
                                val config = reservation?.wifiConfiguration
                                rawSsid = config?.SSID ?: "Unknown"
                                rawPass = config?.preSharedKey ?: ""
                            }
                            val cleanSsid = rawSsid.trim().removeSurrounding("\"")
                            val cleanPass = rawPass.trim().removeSurrounding("\"")
                            _hotspotState.value = HotspotInfo(
                                isActive = true,
                                ssid = cleanSsid,
                                password = cleanPass,
                                operatingBand = operatingBand,
                                bandPolicy = _bandPolicy.value,
                                easyConnectSupported = isEasyConnectSupported
                            )
                            Log.i("HotspotManager", "Hotspot started: $cleanSsid (band=$operatingBand)")
                            DiagnosticLogger.log("Hotspot", "Started", "SSID: $cleanSsid ($operatingBand)", EventStatus.SUCCESS)
                        } catch (e: Exception) {
                            _hotspotState.value = HotspotInfo(isActive = false, error = "Failed to parse hotspot config: ${e.message}")
                            Log.e("HotspotManager", "Error parsing hotspot configuration", e)
                        }
                    }

                    override fun onStopped() {
                        super.onStopped()
                        reservation = null
                        _hotspotState.value = HotspotInfo(isActive = false)
                        Log.i("HotspotManager", "Hotspot stopped")
                        DiagnosticLogger.log("Hotspot", "Stopped", "Local hotspot turned off", EventStatus.INFO)
                    }

                    override fun onFailed(reason: Int) {
                        super.onFailed(reason)
                        val errorMsg = when(reason) {
                            1 -> "ERROR_NO_CHANNEL (1): No available Wi-Fi channel."
                            2 -> "ERROR_GENERIC (2): Ensure Wi-Fi and Location are turned on in device Settings, and disable active system hotspots."
                            3 -> "ERROR_INCOMPATIBLE_MODE (3): Turn off system Hotspot first, or share your active Wi-Fi."
                            4 -> "ERROR_TETHERING_DISALLOWED (4): Tethering is not permitted."
                            else -> "Failed to start: $reason"
                        }
                        _hotspotState.value = HotspotInfo(isActive = false, error = errorMsg)
                        Log.e("HotspotManager", "Hotspot failed: $reason - $errorMsg")
                        DiagnosticLogger.log("Hotspot", "Failed", errorMsg, EventStatus.ERROR)
                    }
                }, Handler(Looper.getMainLooper()))
            } catch (e: Exception) {
                val errorMsg = if (e.message?.contains("Location", ignoreCase = true) == true) {
                    "Precise Location permission is required to create a Local Hotspot. Please enable it in Android Settings."
                } else {
                    e.message
                }
                _hotspotState.value = HotspotInfo(isActive = false, error = errorMsg)
                DiagnosticLogger.log("Hotspot", "Error", errorMsg ?: "Unknown error", EventStatus.ERROR)
            }
        } else {
            _hotspotState.value = HotspotInfo(isActive = false, error = "Requires Android 8.0+")
            DiagnosticLogger.log("Hotspot", "Error", "Requires Android 8.0+", EventStatus.ERROR)
        }
    }

    fun clearError() {
        _hotspotState.value = _hotspotState.value.copy(error = null)
    }

    @SuppressLint("NewApi")
    fun stopHotspot() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            reservation?.close()
        }
        reservation = null
        _hotspotState.value = HotspotInfo(isActive = false)
    }

    @SuppressLint("NewApi")
    fun disconnectFromHotspot() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                activeNetworkCallback?.let {
                    connectivityManager.unregisterNetworkCallback(it)
                }
                activeNetworkCallback = null
                Log.i("HotspotManager", "Unregistered network callback (parallel 5G preserved).")
            } catch (e: Exception) {
                Log.e("HotspotManager", "Error unregistering network", e)
            }
        }
    }

    private fun connectSocketsAcrossAllCandidateGateways(
        network: android.net.Network,
        linkProperties: android.net.LinkProperties?,
        explicitIp: String?
    ) {
        val candidates = LinkedHashSet<String>()
        if (!explicitIp.isNullOrBlank() && explicitIp != "127.0.0.1" && explicitIp != "0.0.0.0") {
            candidates.add(explicitIp.trim())
        }
        try {
            if (linkProperties != null) {
                for (route in linkProperties.routes) {
                    val gw = route.gateway
                    if (gw is java.net.Inet4Address && !gw.isLoopbackAddress) {
                        val host = gw.hostAddress
                        if (!host.isNullOrBlank() && host != "0.0.0.0" && host != "127.0.0.1") {
                            candidates.add(host)
                        }
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val dhcpHost = linkProperties.dhcpServerAddress?.hostAddress
                    if (!dhcpHost.isNullOrBlank() && dhcpHost != "0.0.0.0" && dhcpHost != "127.0.0.1") {
                        candidates.add(dhcpHost)
                    }
                }
                for (la in linkProperties.linkAddresses) {
                    val addr = la.address
                    if (addr is java.net.Inet4Address && !addr.isLoopbackAddress) {
                        val parts = (addr.hostAddress ?: "").split(".")
                        if (parts.size == 4) {
                            candidates.add("${parts[0]}.${parts[1]}.${parts[2]}.1")
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        for (gwIp in NetworkUtils.getActiveWifiGatewayIps(context)) {
            candidates.add(gwIp)
        }
        candidates.add("192.168.43.1")
        candidates.add("192.168.49.1")

        for (targetIp in candidates) {
            MeshNetworkManager.wifiSocketManager?.connectToPeer(targetIp, 8888, network)
        }
    }

    @SuppressLint("NewApi", "MissingPermission")
    fun connectToHotspot(ssid: String, pass: String, ip: String? = null) {
        val cleanSsid = ssid.trim().removeSurrounding("\"")
        val cleanPass = pass.trim().removeSurrounding("\"")
        if (cleanSsid.isBlank() || cleanSsid == "5G_PROXIMITY") return

        if (cleanPass.isNotBlank() && cleanPass != "PRIVATE") {
            try {
                Handler(Looper.getMainLooper()).post {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("AirChat Wi-Fi Password", cleanPass))
                }
            } catch (_: Exception) {}
        }

        disconnectFromHotspot() // Clear any existing connection request first
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                if (cleanPass.length in 8..63) {
                    val suggestion = android.net.wifi.WifiNetworkSuggestion.Builder()
                        .setSsid(cleanSsid)
                        .setWpa2Passphrase(cleanPass)
                        .setIsAppInteractionRequired(false)
                        .build()
                    wifiManager?.addNetworkSuggestions(listOf(suggestion))
                }
            } catch (_: Exception) {}

            val specifierBuilder = android.net.wifi.WifiNetworkSpecifier.Builder()
                .setSsid(cleanSsid)

            if (cleanPass.length in 8..63) {
                specifierBuilder.setWpa2Passphrase(cleanPass)
            }

            val specifier = specifierBuilder.build()

            val request = android.net.NetworkRequest.Builder()
                .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifier)
                .build()

            val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager

            val networkCallback = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    super.onAvailable(network)
                    com.aetherweb.app.hybrid.AutoConnectGuard.recordHotspotSuccess(cleanSsid)
                    Log.i("HotspotManager", "Connected to hotspot network $cleanSsid (per-socket bound).")
                    DiagnosticLogger.log("Hotspot", "Connected", "Joined mesh Wi-Fi $cleanSsid", EventStatus.SUCCESS)
                    val lp = try { connectivityManager.getLinkProperties(network) } catch (_: Exception) { null }
                    connectSocketsAcrossAllCandidateGateways(network, lp, ip)
                    MeshNetworkManager.wifiSocketManager?.triggerImmediateDiscovery()
                }

                override fun onLinkPropertiesChanged(
                    network: android.net.Network,
                    linkProperties: android.net.LinkProperties
                ) {
                    super.onLinkPropertiesChanged(network, linkProperties)
                    connectSocketsAcrossAllCandidateGateways(network, linkProperties, ip)
                }

                override fun onUnavailable() {
                    super.onUnavailable()
                    com.aetherweb.app.hybrid.AutoConnectGuard.recordHotspotFailure(cleanSsid)
                    Handler(Looper.getMainLooper()).post {
                        android.widget.Toast.makeText(
                            context,
                            "Password copied ($cleanPass)! Select '$cleanSsid' in Wi-Fi Settings and paste.",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }

                override fun onLost(network: android.net.Network) {
                    super.onLost(network)
                    Log.i("HotspotManager", "Lost hotspot network connection.")
                    DiagnosticLogger.log("Hotspot", "Disconnected", "Lost mesh Wi-Fi", EventStatus.INFO)
                }
            }
            activeNetworkCallback = networkCallback
            try {
                connectivityManager.requestNetwork(request, networkCallback)
                DiagnosticLogger.log("Hotspot", "Connecting", "Requesting connection to $cleanSsid", EventStatus.INFO)
            } catch (e: Exception) {
                DiagnosticLogger.log("Hotspot", "Error", "Failed to request network: ${e.message}", EventStatus.ERROR)
                Handler(Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(
                        context,
                        "Password copied ($cleanPass)! Connect to '$cleanSsid' in Wi-Fi Settings.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        } else {
            _hotspotState.value = HotspotInfo(isActive = false, error = "Programmatic connection requires Android 10+")
            DiagnosticLogger.log("Hotspot", "Error", "Requires Android 10+ to auto-connect", EventStatus.ERROR)
        }
    }
}
