package com.aetherweb.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicInteger

/**
 * Host Data Guard state for the Kernel-Isolated Zero-Drain Internet Bridge.
 *
 * When this phone hosts a `LocalOnlyHotspot`, Android physically blocks OS-level internet
 * routing for connected devices (0 KB background app/Play Store/Reels/Windows-Update drain).
 * Only explicit micro-packet requests (AI, Weather, Translate, Wiki, Relay) routed through
 * [CellularBridgeClient] touch the host's SIM, strictly metered under [budgetCapBytes].
 */
data class HostDataGuardState(
    val isBridgeEnabled: Boolean = true,
    val isCellularParallelReady: Boolean = false,
    val bytesSharedSession: Long = 0L,
    val requestsServed: Int = 0,
    val budgetCapMb: Int = 5,
    val isPausedByBudget: Boolean = false
) {
    val budgetCapBytes: Long get() = budgetCapMb * 1024L * 1024L
    val usedKb: Long get() = bytesSharedSession / 1024L
    val usageFraction: Float
        get() = if (budgetCapBytes <= 0L) 0f else (bytesSharedSession.toFloat() / budgetCapBytes.toFloat()).coerceIn(0f, 1f)
}

object CellularBridgeClient {
    private const val TAG = "CellularBridgeClient"

    private val _guardState = MutableStateFlow(HostDataGuardState())
    val guardState: StateFlow<HostDataGuardState> = _guardState.asStateFlow()

    private val sharedBytesCounter = AtomicLong(0L)
    private val servedRequestsCounter = AtomicInteger(0)

    @Volatile private var cellularNetwork: Network? = null
    @Volatile private var isRegistered = false
    @Volatile private var cellularOkHttp: OkHttpClient? = null

    fun init(context: Context) {
        if (isRegistered) return
        try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()

            cm.requestNetwork(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    cellularNetwork = network
                    cellularOkHttp = buildClientForNetwork(network)
                    _guardState.update { it.copy(isCellularParallelReady = true) }
                    Log.i(TAG, "Parallel Cellular SIM route ready alongside LocalOnlyHotspot (0 KB guest background leak)")
                }

                override fun onLost(network: Network) {
                    if (cellularNetwork == network) {
                        cellularNetwork = null
                        cellularOkHttp = null
                        _guardState.update { it.copy(isCellularParallelReady = false) }
                    }
                }
            })
            isRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Parallel cellular registration skipped: ${e.message}")
        }
    }

    private fun buildClientForNetwork(network: Network): OkHttpClient {
        return OkHttpClient.Builder()
            .socketFactory(network.socketFactory)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    return try {
                        network.getAllByName(hostname).toList()
                    } catch (_: Exception) {
                        Dns.SYSTEM.lookup(hostname)
                    }
                }
            })
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun getCellularNetwork(): Network? = cellularNetwork

    fun getOkHttpClient(fallback: OkHttpClient): OkHttpClient = cellularOkHttp ?: fallback

    fun setBridgeEnabled(enabled: Boolean) {
        _guardState.update { it.copy(isBridgeEnabled = enabled) }
    }

    fun setBudgetCapMb(mb: Int) {
        val safe = mb.coerceIn(1, 200)
        val paused = sharedBytesCounter.get() >= safe * 1024L * 1024L
        _guardState.update { it.copy(budgetCapMb = safe, isPausedByBudget = paused) }
    }

    fun resetSessionCounters() {
        sharedBytesCounter.set(0L)
        servedRequestsCounter.set(0)
        _guardState.update {
            it.copy(bytesSharedSession = 0L, requestsServed = 0, isPausedByBudget = false)
        }
    }

    fun canServeGuestBridge(): Boolean {
        val st = _guardState.value
        if (!st.isBridgeEnabled) return false
        return sharedBytesCounter.get() < st.budgetCapBytes
    }

    fun recordServedBytes(bytes: Long, isGuestRequest: Boolean = true) {
        if (bytes <= 0L) return
        val total = sharedBytesCounter.addAndGet(bytes)
        val reqs = if (isGuestRequest) servedRequestsCounter.incrementAndGet() else servedRequestsCounter.get()
        val capBytes = _guardState.value.budgetCapBytes
        _guardState.update {
            it.copy(
                bytesSharedSession = total,
                requestsServed = reqs,
                isPausedByBudget = total >= capBytes
            )
        }
    }
}
