package com.aetherweb.app.hybrid

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Simple composer delivery preference matching the single subtle chip
 * inside the chat bar (`Auto ▾`). Users never touch radio settings.
 */
enum class SendMode(val label: String, val subtitle: String) {
    AUTO("Auto", "Best path automatically"),
    LONG_RANGE("Long Range", "Boosts reach & saves until delivered"),
    NEARBY_ONLY("Nearby", "Stays offline on local Wi-Fi & Bluetooth")
}

enum class RouteChannel(val shortLabel: String) {
    WIFI_LAN("Nearby Wi-Fi"),
    HOTSPOT("Direct Hotspot"),
    INTERNET_RELAY("Online"),
    BLE_MESH("Bluetooth"),
    BEACON_MULE("Long-Range Queue"),
    NONE("Offline")
}

enum class FallbackAction(val label: String) {
    NONE(""),
    SHARE_QR_OR_HOTSPOT("Share QR or start Hotspot"),
    TRY_LONG_RANGE("Send via Long-Range queue")
}

data class AutoRouteContext(
    val hasWifiLanPeers: Boolean,
    val hasHotspotClients: Boolean,
    val hasInternetRelay: Boolean,
    val hasBlePeers: Boolean,
    val isLargeFile: Boolean = false,
    val isCall: Boolean = false,
    val mode: SendMode = SendMode.AUTO
)

data class AutoRoutePlan(
    val primary: RouteChannel,
    val fallbacks: List<RouteChannel>,
    val statusWord: String,
    val isReachableNow: Boolean,
    val shouldSliceBeacon: Boolean,
    val shouldQueueMule: Boolean,
    val fallbackAction: FallbackAction
)

/**
 * AirChat's self-managing Auto-Pilot routing & fallback algorithm.
 * Pure Kotlin (0 Android deps) so it can be unit-tested and run deterministically.
 */
object AutoPilotRouter {
    private val _selectedMode = MutableStateFlow(SendMode.AUTO)
    val selectedMode: StateFlow<SendMode> = _selectedMode.asStateFlow()

    fun setMode(mode: SendMode) {
        _selectedMode.value = mode
    }

    fun plan(ctx: AutoRouteContext): AutoRoutePlan {
        val candidates = ArrayList<RouteChannel>()
        val allowInternet = ctx.mode != SendMode.NEARBY_ONLY

        // 1. Direct local Wi-Fi / hotspot is always fastest & free.
        if (ctx.hasWifiLanPeers) candidates.add(RouteChannel.WIFI_LAN)
        if (ctx.hasHotspotClients) candidates.add(RouteChannel.HOTSPOT)

        // 2. For calls & large files, prefer encrypted Internet Relay before BLE.
        if (ctx.isCall || ctx.isLargeFile) {
            if (allowInternet && ctx.hasInternetRelay) candidates.add(RouteChannel.INTERNET_RELAY)
            if (ctx.hasBlePeers && !ctx.isCall) candidates.add(RouteChannel.BLE_MESH)
        } else {
            // Regular chat: BLE beats missing internet for instant nearby reach; relay works globally.
            if (ctx.hasBlePeers) candidates.add(RouteChannel.BLE_MESH)
            if (allowInternet && ctx.hasInternetRelay) candidates.add(RouteChannel.INTERNET_RELAY)
        }

        // 3. Long-range mode always attaches Beacon slicing + store-and-forward mule queue.
        val boostRange = ctx.mode == SendMode.LONG_RANGE
        if (boostRange && !ctx.isCall && !ctx.isLargeFile) {
            candidates.add(RouteChannel.BEACON_MULE)
        }

        val primary = candidates.firstOrNull() ?: RouteChannel.NONE
        val fallbacks = if (candidates.size > 1) candidates.drop(1) else emptyList()
        val reachableNow = primary != RouteChannel.NONE && primary != RouteChannel.BEACON_MULE

        val statusWord = when {
            boostRange && !reachableNow -> "Long-Range"
            boostRange -> "Boosted"
            primary == RouteChannel.WIFI_LAN || primary == RouteChannel.HOTSPOT -> "Nearby"
            primary == RouteChannel.BLE_MESH -> "Nearby"
            primary == RouteChannel.INTERNET_RELAY -> "Online"
            else -> "Waiting"
        }

        val fallbackAction = when {
            reachableNow -> FallbackAction.NONE
            ctx.isCall || ctx.isLargeFile -> FallbackAction.SHARE_QR_OR_HOTSPOT
            else -> FallbackAction.SHARE_QR_OR_HOTSPOT
        }

        return AutoRoutePlan(
            primary = primary,
            fallbacks = fallbacks,
            statusWord = statusWord,
            isReachableNow = reachableNow,
            shouldSliceBeacon = boostRange && !ctx.isCall && !ctx.isLargeFile,
            shouldQueueMule = !reachableNow || boostRange,
            fallbackAction = fallbackAction
        )
    }
}
