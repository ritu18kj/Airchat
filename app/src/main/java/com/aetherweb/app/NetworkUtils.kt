package com.aetherweb.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

object NetworkUtils {

    fun hasInternet(context: Context): Boolean {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = connectivityManager.activeNetwork ?: return false
        val activeNetwork = connectivityManager.getNetworkCapabilities(network) ?: return false
        return when {
            activeNetwork.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> activeNetwork.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) || activeNetwork.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            activeNetwork.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> true
            activeNetwork.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> true
            else -> false
        }
    }

    // Prioritize Wi-Fi Hotspot / SoftAP / Wi-Fi Direct / WLAN interface names.
    private val priorityInterfaces = listOf("ap0", "ap1", "softap0", "swlan0", "wlan1", "p2p-wlan0-0", "p2p0", "wlan0")

    /**
     * Strictly identifies cellular, CLAT (v4-rmnet), VPN (tun/ppp), and dummy interfaces
     * so a carrier's 10.x.x.x NAT IP is never confused with a randomized 10.x.x.x Local Hotspot IP.
     */
    fun isCellularOrTunnelInterface(ifName: String): Boolean {
        val lower = ifName.lowercase()
        return lower.contains("rmnet") ||
            lower.contains("ccmni") ||
            lower.contains("pdp") ||
            lower.contains("cellular") ||
            lower.contains("seth") ||
            lower.contains("qmi") ||
            lower.contains("clat") ||
            lower.startsWith("v4-") ||
            lower.startsWith("tun") ||
            lower.startsWith("ppp") ||
            lower.startsWith("epdg") ||
            lower.startsWith("wwan") ||
            lower.startsWith("dummy") ||
            lower.startsWith("lo")
    }

    fun isWifiOrHotspotInterface(ifName: String): Boolean {
        val lower = ifName.lowercase()
        if (isCellularOrTunnelInterface(lower)) return false
        return lower.startsWith("wlan") ||
            lower.startsWith("ap") ||
            lower.startsWith("swlan") ||
            lower.startsWith("softap") ||
            lower.startsWith("p2p") ||
            lower.startsWith("eth") ||
            lower.startsWith("en") ||
            lower.startsWith("rndis") ||
            lower.startsWith("ncm")
    }

    fun getAllLocalIps(): Map<String, String> {
        val ips = mutableMapOf<String, String>()
        try {
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces() ?: return ips
            while (interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                if (intf.isLoopback || !intf.isUp) continue
                if (isCellularOrTunnelInterface(intf.name)) continue
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is java.net.Inet4Address) {
                        val host = addr.hostAddress ?: continue
                        if (!host.startsWith("127.") && !host.startsWith("169.254.")) {
                            ips[intf.name] = host
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return ips
    }

    /**
     * Finds the active Android Wi-Fi Network handle so local TCP sockets (10.x.x.x or 192.168.x.x)
     * can be explicitly bound to the Wi-Fi chip and never collide with 5G Cellular 10.x.x.x IPs.
     */
    fun findWifiNetwork(context: Context): Network? {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
            for (net in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    return net
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Extracts all candidate Gateway / Host IPs for the current Wi-Fi connection,
     * supporting Android 12–16 randomized 10.x.x.x and 192.168.x.x Hotspot subnets
     * where the Host IP may be .1, .52, .129, etc.
     */
    fun getActiveWifiGatewayIps(context: Context): List<String> {
        val gateways = LinkedHashSet<String>()
        try {
            // 1. If BLE already discovered the exact Host IP, prioritize it first!
            val bleHostIp = MeshNetworkManager.uiState.value.discoveredHostIp
            if (!bleHostIp.isNullOrBlank() && bleHostIp != "127.0.0.1" && bleHostIp != "0.0.0.0") {
                gateways.add(bleHostIp)
            }

            // 2. Inspect Android LinkProperties routes & DHCP server on TRANSPORT_WIFI
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                for (net in cm.allNetworks) {
                    val caps = cm.getNetworkCapabilities(net) ?: continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        val lp = cm.getLinkProperties(net) ?: continue
                        for (route in lp.routes) {
                            val gw = route.gateway
                            if (gw is java.net.Inet4Address && !gw.isLoopbackAddress) {
                                val gwHost = gw.hostAddress
                                if (!gwHost.isNullOrBlank() && gwHost != "0.0.0.0" && gwHost != "127.0.0.1") {
                                    gateways.add(gwHost)
                                }
                            }
                        }
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                            val dhcpServer = lp.dhcpServerAddress
                            val dhcpHost = dhcpServer?.hostAddress
                            if (!dhcpHost.isNullOrBlank() && dhcpHost != "0.0.0.0" && dhcpHost != "127.0.0.1") {
                                gateways.add(dhcpHost)
                            }
                        }
                    }
                }
            }

            // 3. Fallback to legacy WifiManager.dhcpInfo
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            val dhcp = wifiManager?.dhcpInfo
            if (dhcp != null) {
                for (g in listOf(dhcp.gateway, dhcp.serverAddress)) {
                    if (g != 0) {
                        val ipBytes = byteArrayOf(
                            (g and 0xff).toByte(),
                            (g shr 8 and 0xff).toByte(),
                            (g shr 16 and 0xff).toByte(),
                            (g shr 24 and 0xff).toByte()
                        )
                        val ip = java.net.InetAddress.getByAddress(ipBytes).hostAddress
                        if (!ip.isNullOrBlank() && ip != "0.0.0.0" && ip != "127.0.0.1") {
                            gateways.add(ip)
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return gateways.toList()
    }

    fun getWifiIp(): String? {
        val ips = getAllLocalIps()
        for ((name, ip) in ips) {
            if (name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("en")) {
                return ip
            }
        }
        for ((name, ip) in ips) {
            if (isWifiOrHotspotInterface(name) && !name.startsWith("ap") && !name.startsWith("softap")) {
                if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                    return ip
                }
            }
        }
        return null
    }

    fun getHotspotIp(): String? {
        val ips = getAllLocalIps()
        for ((name, ip) in ips) {
            if (name.startsWith("ap") || name.startsWith("softap") || name.startsWith("swlan") || name.startsWith("p2p")) {
                return ip
            }
        }
        for ((name, ip) in ips) {
            if (isWifiOrHotspotInterface(name) &&
                (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172."))
            ) {
                return ip
            }
        }
        return null
    }

    fun getLocalIpAddress(): String {
        try {
            val ips = getAllLocalIps()

            // 1. Look for known hotspot/wifi interfaces in priority order
            for (intfName in priorityInterfaces) {
                if (ips.containsKey(intfName)) {
                    return ips[intfName]!!
                }
            }

            // 2. Look for ANY Wi-Fi / Hotspot / P2P interface (supports both 10.x.x.x and 192.168.x.x)
            for ((name, ip) in ips) {
                if (isWifiOrHotspotInterface(name)) {
                    return ip
                }
            }

            // 3. Look for standard private IP ranges on non-cellular interfaces
            for ((name, ip) in ips) {
                if (isCellularOrTunnelInterface(name)) continue
                if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                    return ip
                }
            }

            return ips.values.firstOrNull() ?: "127.0.0.1"
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return "127.0.0.1"
    }

    fun compressPayload(text: String): String {
        if (text.length < 180) return text
        return try {
            val bytes = text.toByteArray(Charsets.UTF_8)
            val bos = java.io.ByteArrayOutputStream()
            java.util.zip.GZIPOutputStream(bos).use { it.write(bytes) }
            val compressedBytes = bos.toByteArray()
            val base64 = android.util.Base64.encodeToString(compressedBytes, android.util.Base64.NO_WRAP)
            val candidate = "GZ:$base64"
            if (candidate.length < text.length) candidate else text
        } catch (e: Exception) {
            text
        }
    }

    fun decompressPayload(payload: String): String {
        if (!payload.startsWith("GZ:")) return payload
        return try {
            val b64 = payload.removePrefix("GZ:")
            val compressedBytes = android.util.Base64.decode(b64, android.util.Base64.NO_WRAP)
            val bis = java.io.ByteArrayInputStream(compressedBytes)
            val gis = java.util.zip.GZIPInputStream(bis)
            val maxBytes = 5 * 1024 * 1024
            val buffer = CharArray(1024)
            val writer = java.io.StringWriter()
            val reader = gis.bufferedReader(Charsets.UTF_8)
            var totalChars = 0
            while (true) {
                val charsRead = reader.read(buffer)
                if (charsRead == -1) break
                totalChars += charsRead
                if (totalChars > maxBytes) {
                    return payload
                }
                writer.write(buffer, 0, charsRead)
            }
            writer.toString()
        } catch (t: Throwable) {
            payload
        }
    }
}
