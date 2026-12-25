package com.aetherweb.app.hybrid

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URLEncoder

enum class FabricTransport(val label: String, val badge: String) {
    SHARED_LAN("Shared Wi-Fi LAN", "LAN"),
    WIFI_AWARE("Wi-Fi Aware NDP", "NAN"),
    CONCURRENT_P2P("Concurrent Wi-Fi Direct", "STA+P2P"),
    INTERNET_RELAY("Hybrid Internet E2EE", "WAN"),
    BLE_CODED("BLE Coded PHY S=8", "BLE"),
    FALLBACK_HOTSPOT("Local Hotspot (Fallback)", "AP")
}

data class NetworkFabricState(
    val wifiConnected: Boolean = false,
    val wifiIp: String? = null,
    val internetValidated: Boolean = false,
    val internetTransport: String = "Offline",
    val staApConcurrencySupported: Boolean = false,
    val staLocalOnlyConcurrencySupported: Boolean = false,
    val wifiAwareSupported: Boolean = false,
    val nfcPresent: Boolean = false,
    val nfcHceSupported: Boolean = false,
    val nfcEnabled: Boolean = false,
    val activeLanPeerCount: Int = 0,
    val relayConfigured: Boolean = false,
    val relayConnected: Boolean = false,
    val preferredTransport: FabricTransport = FabricTransport.BLE_CODED,
    val reason: String = "Probing network fabric..."
) {
    val keepsInternetAlive: Boolean
        get() = when (preferredTransport) {
            FabricTransport.SHARED_LAN,
            FabricTransport.WIFI_AWARE,
            FabricTransport.CONCURRENT_P2P,
            FabricTransport.INTERNET_RELAY -> internetValidated || wifiConnected
            FabricTransport.BLE_CODED -> false
            FabricTransport.FALLBACK_HOTSPOT -> staApConcurrencySupported
        }
}

/**
 * Pure decision function for unit tests: chooses the fastest non-disruptive transport
 * without forcing LocalOnlyHotspot when any shared LAN, concurrent Wi-Fi, or Internet path exists.
 */
object NetworkFabricPolicy {
    fun choosePreferredTransport(
        wifiConnected: Boolean,
        hasLanPeer: Boolean,
        hasWifiAwarePeer: Boolean,
        staLocalOnlyConcurrency: Boolean,
        internetAvailable: Boolean,
        relayReady: Boolean,
        hasBlePeer: Boolean,
        needsOfflineGuestPortal: Boolean
    ): Pair<FabricTransport, String> {
        return when {
            needsOfflineGuestPortal && !wifiConnected ->
                FabricTransport.FALLBACK_HOTSPOT to "No shared Wi-Fi — opening zero-QR guest portal"
            wifiConnected && hasLanPeer ->
                FabricTransport.SHARED_LAN to "Peer on same Wi-Fi LAN — keeping internet intact (0 hotspot)"
            hasWifiAwarePeer && (!wifiConnected || staLocalOnlyConcurrency) ->
                FabricTransport.WIFI_AWARE to "Direct Wi-Fi Aware link — keeps existing Wi-Fi/internet alive"
            staLocalOnlyConcurrency && !internetAvailable && hasBlePeer ->
                FabricTransport.CONCURRENT_P2P to "Chipset supports STA+P2P concurrent direct link"
            internetAvailable && relayReady ->
                FabricTransport.INTERNET_RELAY to "Cross-network peer reachable over E2EE Hybrid Internet"
            wifiConnected && !internetAvailable ->
                FabricTransport.SHARED_LAN to "Local router alive without internet — LAN discovery active"
            internetAvailable ->
                FabricTransport.INTERNET_RELAY to "Internet active — configure relay or share Dual Drop Link"
            hasBlePeer ->
                FabricTransport.BLE_CODED to "Offline mode — BLE Coded PHY S=8 / Crowd-Beacon ready"
            else ->
                FabricTransport.FALLBACK_HOTSPOT to "No router/internet/peer — Local Hotspot fallback ready"
        }
    }

    /**
     * Generates a dual-mode AirChat Drop link that works at full LAN speed when on the same Wi-Fi,
     * or falls back seamlessly to the configured Hybrid Internet Relay when remote.
     */
    fun buildDualDropLink(
        lanIp: String?,
        port: Int,
        dropId: String,
        relayBaseUrl: String?,
        roomHint: String = ""
    ): String {
        val safeDrop = URLEncoder.encode(dropId, "UTF-8")
        val safeHint = URLEncoder.encode(roomHint, "UTF-8")
        val normalizedRelay = relayBaseUrl?.trim()?.trimEnd('/')?.takeIf { it.startsWith("http") || it.startsWith("ws") }
        return when {
            !normalizedRelay.isNullOrBlank() && !lanIp.isNullOrBlank() && lanIp != "127.0.0.1" -> {
                val httpRelay = normalizedRelay
                    .replaceFirst("wss://", "https://")
                    .replaceFirst("ws://", "http://")
                val lanParam = URLEncoder.encode("http://$lanIp:$port/drop/$safeDrop", "UTF-8")
                "$httpRelay/drop/$safeDrop?lan=$lanParam&r=$safeHint"
            }
            !normalizedRelay.isNullOrBlank() -> {
                val httpRelay = normalizedRelay
                    .replaceFirst("wss://", "https://")
                    .replaceFirst("ws://", "http://")
                "$httpRelay/drop/$safeDrop?r=$safeHint"
            }
            !lanIp.isNullOrBlank() && lanIp != "127.0.0.1" ->
                "http://$lanIp:$port/drop/$safeDrop" + if (safeHint.isNotBlank()) "?r=$safeHint" else ""
            else -> "airchat://drop/$safeDrop"
        }
    }
}

object NetworkFabricManager {
    private val _state = MutableStateFlow(NetworkFabricState())
    val state: StateFlow<NetworkFabricState> = _state.asStateFlow()

    @Volatile private var lastWifiAwarePeerPresent: Boolean = false
    @Volatile private var lastBlePeerPresent: Boolean = false

    fun refresh(
        context: Context,
        lanPeerCount: Int = _state.value.activeLanPeerCount,
        wifiAwarePeerPresent: Boolean = lastWifiAwarePeerPresent,
        blePeerPresent: Boolean = lastBlePeerPresent,
        relayConfigured: Boolean = _state.value.relayConfigured,
        relayConnected: Boolean = _state.value.relayConnected,
        needsOfflineGuestPortal: Boolean = false
    ): NetworkFabricState {
        lastWifiAwarePeerPresent = wifiAwarePeerPresent
        lastBlePeerPresent = blePeerPresent
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val pm = context.applicationContext.packageManager

        var wifiConnected = false
        var internetValidated = false
        var internetTransport = "Offline"

        cm?.allNetworks?.forEach { net ->
            val caps = cm.getNetworkCapabilities(net) ?: return@forEach
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                wifiConnected = true
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    internetValidated = true
                    internetTransport = if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) "Wi-Fi" else "Wi-Fi (Unverified)"
                }
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                wifiConnected = true
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    internetValidated = true
                    internetTransport = "Ethernet"
                }
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !internetValidated
            ) {
                internetValidated = true
                internetTransport = "Cellular (4G/5G)"
            }
        }

        val staAp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wm != null) {
            runCatching {
                wm.javaClass.getMethod("isStaApConcurrencySupported").invoke(wm) as? Boolean ?: false
            }.getOrDefault(false)
        } else false

        val staLocalOnly = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wm != null) {
            runCatching {
                wm.isStaConcurrencyForLocalOnlyConnectionsSupported
            }.getOrDefault(false)
        } else false

        val nanSupported = pm.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)
        val nfcAdapter = runCatching { NfcAdapter.getDefaultAdapter(context.applicationContext) }.getOrNull()
        val nfcPresent = nfcAdapter != null || pm.hasSystemFeature(PackageManager.FEATURE_NFC)
        val nfcHce = pm.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)
        val nfcEnabled = runCatching { nfcAdapter?.isEnabled == true }.getOrDefault(false)

        val wifiIp = com.aetherweb.app.NetworkUtils.getWifiIp()
        val (preferred, reason) = NetworkFabricPolicy.choosePreferredTransport(
            wifiConnected = wifiConnected,
            hasLanPeer = lanPeerCount > 0,
            hasWifiAwarePeer = wifiAwarePeerPresent,
            staLocalOnlyConcurrency = staLocalOnly,
            internetAvailable = internetValidated,
            relayReady = relayConfigured && relayConnected,
            hasBlePeer = blePeerPresent,
            needsOfflineGuestPortal = needsOfflineGuestPortal
        )

        val updated = NetworkFabricState(
            wifiConnected = wifiConnected,
            wifiIp = wifiIp,
            internetValidated = internetValidated,
            internetTransport = internetTransport,
            staApConcurrencySupported = staAp,
            staLocalOnlyConcurrencySupported = staLocalOnly,
            wifiAwareSupported = nanSupported,
            nfcPresent = nfcPresent,
            nfcHceSupported = nfcHce,
            nfcEnabled = nfcEnabled,
            activeLanPeerCount = lanPeerCount,
            relayConfigured = relayConfigured,
            relayConnected = relayConnected,
            preferredTransport = preferred,
            reason = reason
        )
        _state.value = updated
        return updated
    }

    fun updateRelayStatus(configured: Boolean, connected: Boolean) {
        val cur = _state.value
        val (preferred, reason) = NetworkFabricPolicy.choosePreferredTransport(
            wifiConnected = cur.wifiConnected,
            hasLanPeer = cur.activeLanPeerCount > 0,
            hasWifiAwarePeer = lastWifiAwarePeerPresent,
            staLocalOnlyConcurrency = cur.staLocalOnlyConcurrencySupported,
            internetAvailable = cur.internetValidated,
            relayReady = configured && connected,
            hasBlePeer = lastBlePeerPresent,
            needsOfflineGuestPortal = false
        )
        _state.value = cur.copy(
            relayConfigured = configured,
            relayConnected = connected,
            preferredTransport = preferred,
            reason = reason
        )
    }
}
