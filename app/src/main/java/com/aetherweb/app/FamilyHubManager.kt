package com.aetherweb.app

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class FamilyHubState(
    val isHubModeEnabled: Boolean = false,
    val discoveredHubIp: String? = null,
    val discoveredHubName: String? = null,
    val lastHubSeenMs: Long = 0L,
    val proxiedMessagesCount: Int = 0,
    val lastProxyStatus: String = "Off — only this phone uses its own SIM/Wi-Fi",
    val isOnboardingDone: Boolean = false,
    val selectedScenario: String = "home" // "home" | "hotel" | "travel"
) {
    val hasDiscoveredLocalHub: Boolean
        get() = !discoveredHubIp.isNullOrBlank() && (System.currentTimeMillis() - lastHubSeenMs) < 30_000L
}

/**
 * One-SIM Family Relay Hub + 15-Second Building Onboarding Preferences.
 *
 * Solves the ₹400–500/month multi-SIM recharge burden:
 * - 1 phone with an active SIM enables **Family SIM Hub** (strictly metered by [CellularBridgeClient] Host Data Guard).
 * - Other ₹0-SIM / Wi-Fi-only family or staff phones on the same home/hotel router automatically discover
 *   this Hub via [IntercomEngine]'s LAN beacon and send/poll lightweight long-distance messages & 10k Visual Assist
 *   packets through `/api/hub/send` and `/api/hub/poll` — with 0 KB background OS/YouTube/Play Store leakage!
 */
object FamilyHubManager {
    private const val TAG = "FamilyHubManager"
    private const val PREFS_NAME = "airchat_family_hub_prefs"
    private const val KEY_HUB_ENABLED = "hub_enabled"
    private const val KEY_ONBOARDING_DONE = "onboarding_done_v1"
    private const val KEY_SCENARIO = "selected_scenario"
    private const val NTFY_BASE = "https://ntfy.sh"

    private val _state = MutableStateFlow(FamilyHubState())
    val state: StateFlow<FamilyHubState> = _state.asStateFlow()

    private val fallbackClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hubOn = prefs.getBoolean(KEY_HUB_ENABLED, false)
        val onboardDone = prefs.getBoolean(KEY_ONBOARDING_DONE, false)
        val scenario = prefs.getString(KEY_SCENARIO, "home") ?: "home"
        _state.update {
            it.copy(
                isHubModeEnabled = hubOn,
                isOnboardingDone = onboardDone,
                selectedScenario = scenario,
                lastProxyStatus = if (hubOn) "Hub ON — serving ₹0-SIM family phones safely"
                else "Off — tap to share 1 SIM safely with family phones"
            )
        }
    }

    fun completeOnboarding(context: Context, scenario: String, roomLabel: String, enableHub: Boolean) {
        init(context)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ONBOARDING_DONE, true)
            .putString(KEY_SCENARIO, scenario)
            .putBoolean(KEY_HUB_ENABLED, enableHub)
            .apply()

        IntercomEngine.setRoomLabel(context, roomLabel)
        IntercomEngine.setAutoHearEnabled(context, true)
        IntercomEngine.setBackgroundAlwaysReady(context, true)
        if (enableHub) {
            CellularBridgeClient.init(context)
            CellularBridgeClient.setBridgeEnabled(true)
            MeshNetworkManager.webServerManager?.startServer(8080)
        }

        _state.update {
            it.copy(
                isOnboardingDone = true,
                selectedScenario = scenario,
                isHubModeEnabled = enableHub,
                lastProxyStatus = if (enableHub) "Hub ON — serving ₹0-SIM family phones safely"
                else "Ready as ₹0-SIM Room Device ($roomLabel)"
            )
        }
    }

    fun setHubModeEnabled(context: Context, enabled: Boolean) {
        init(context)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_HUB_ENABLED, enabled).apply()
        if (enabled) {
            CellularBridgeClient.init(context)
            CellularBridgeClient.setBridgeEnabled(true)
            MeshNetworkManager.webServerManager?.startServer(8080)
        }
        _state.update {
            it.copy(
                isHubModeEnabled = enabled,
                lastProxyStatus = if (enabled) "Hub ON — sharing SIM safely under Data Guard cap"
                else "Hub OFF — local Wi-Fi intercom & video still active"
            )
        }
    }

    fun onDiscoveredLocalHub(hubIp: String, hubName: String) {
        if (hubIp.isBlank() || hubIp == NetworkUtils.getLocalIpAddress()) return
        _state.update {
            it.copy(
                discoveredHubIp = hubIp,
                discoveredHubName = hubName,
                lastHubSeenMs = System.currentTimeMillis()
            )
        }
    }

    fun clearStaleDiscoveredHub() {
        val st = _state.value
        if (st.discoveredHubIp != null && System.currentTimeMillis() - st.lastHubSeenMs > 25_000L) {
            _state.update { it.copy(discoveredHubIp = null, discoveredHubName = null) }
        }
    }

    // =========================================================================
    // HUB SERVER HANDLERS (Invoked by WebServerManager on the 1-SIM Host Phone)
    // =========================================================================

    fun handleHubSendRequest(topic: String, messageBody: String): Pair<Boolean, String> {
        if (!_state.value.isHubModeEnabled) {
            return Pair(false, "Family SIM Hub is turned OFF on this host")
        }
        if (!CellularBridgeClient.canServeGuestBridge()) {
            return Pair(false, "Host Data Guard budget cap reached")
        }
        val cleanTopic = topic.replace(Regex("[^a-zA-Z0-9_-]"), "").take(64)
        if (cleanTopic.isBlank() || messageBody.isBlank()) {
            return Pair(false, "Missing topic or body")
        }
        if (messageBody.length > 48_000) {
            return Pair(false, "Payload exceeds 48 KB micro-packet safety limit")
        }
        return try {
            val client = CellularBridgeClient.getOkHttpClient(fallbackClient)
            val req = Request.Builder()
                .url("$NTFY_BASE/$cleanTopic")
                .post(messageBody.toRequestBody("text/plain; charset=utf-8".toMediaType()))
                .header("Title", "AirChat Family Hub")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    CellularBridgeClient.recordServedBytes(messageBody.length.toLong(), isGuestRequest = true)
                    _state.update {
                        it.copy(
                            proxiedMessagesCount = it.proxiedMessagesCount + 1,
                            lastProxyStatus = "Forwarded ${messageBody.length / 1024 + 1} KB for family device"
                        )
                    }
                    Pair(true, "Forwarded via Family SIM Hub")
                } else {
                    Pair(false, "Relay HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Hub send failed: ${e.message}")
            Pair(false, e.message ?: "Hub network error")
        }
    }

    fun handleHubPollRequest(topic: String, since: String = "30s"): Pair<Boolean, String> {
        if (!_state.value.isHubModeEnabled) {
            return Pair(false, "Family SIM Hub is turned OFF on this host")
        }
        if (!CellularBridgeClient.canServeGuestBridge()) {
            return Pair(false, "Host Data Guard budget cap reached")
        }
        val cleanTopic = topic.replace(Regex("[^a-zA-Z0-9_-]"), "").take(64)
        if (cleanTopic.isBlank()) return Pair(false, "Invalid topic")
        val safeSince = since.replace(Regex("[^a-zA-Z0-9]"), "").ifBlank { "30s" }
        return try {
            val client = CellularBridgeClient.getOkHttpClient(fallbackClient)
            val req = Request.Builder()
                .url("$NTFY_BASE/$cleanTopic/json?poll=1&since=$safeSince")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: ""
                if (resp.isSuccessful) {
                    CellularBridgeClient.recordServedBytes(body.length.toLong(), isGuestRequest = true)
                    Pair(true, body)
                } else {
                    Pair(false, "Relay HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Hub poll failed: ${e.message}")
            Pair(false, e.message ?: "Hub poll error")
        }
    }

    // =========================================================================
    // CLIENT HELPERS (Used by ₹0-SIM Family Phones to Route via Local SIM Hub)
    // =========================================================================

    fun publishViaDiscoveredHub(topic: String, payload: String): Boolean {
        val hubIp = _state.value.discoveredHubIp?.takeIf { _state.value.hasDiscoveredLocalHub } ?: return false
        return try {
            val json = JSONObject().apply {
                put("topic", topic)
                put("body", payload)
            }.toString()
            val req = Request.Builder()
                .url("http://$hubIp:8080/api/hub/send")
                .post(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            fallbackClient.newCall(req).execute().use { it.isSuccessful }
        } catch (e: Exception) {
            Log.w(TAG, "Client hub publish failed: ${e.message}")
            false
        }
    }

    fun pollViaDiscoveredHub(topic: String, since: String = "20s"): String? {
        val hubIp = _state.value.discoveredHubIp?.takeIf { _state.value.hasDiscoveredLocalHub } ?: return null
        return try {
            val encTopic = URLEncoder.encode(topic, "UTF-8")
            val encSince = URLEncoder.encode(since, "UTF-8")
            val req = Request.Builder()
                .url("http://$hubIp:8080/api/hub/poll?topic=$encTopic&since=$encSince")
                .get()
                .build()
            fallbackClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
