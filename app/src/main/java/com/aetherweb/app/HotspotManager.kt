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

data class HotspotInfo(
    val isActive: Boolean = false,
    val ssid: String = "",
    val password: String = "",
    val error: String? = null
)

class HotspotManager(private val context: Context) {
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    private val _hotspotState = MutableStateFlow(HotspotInfo())
    val hotspotState: StateFlow<HotspotInfo> = _hotspotState.asStateFlow()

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
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                val softApConfig = reservation?.softApConfiguration
                                rawSsid = softApConfig?.ssid ?: "Unknown"
                                rawPass = softApConfig?.passphrase ?: ""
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
                                password = cleanPass
                            )
                            Log.i("HotspotManager", "Hotspot started: $cleanSsid")
                            DiagnosticLogger.log("Hotspot", "Started", "SSID: $cleanSsid", EventStatus.SUCCESS)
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
                    LifelineManager.ensureCellularKeepAlive(context)
                    Log.i("HotspotManager", "Connected to hotspot network $cleanSsid (per-socket bound, parallel 5G active).")
                    DiagnosticLogger.log("Hotspot", "Connected", "Joined mesh Wi-Fi $cleanSsid (5G Parallel Active)", EventStatus.SUCCESS)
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
