package com.aetherweb.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Collections
import java.util.UUID

/**
 * Mesh Smart Internet Gateway, Free AI/Search/Translation Proxy & 6-Digit Cloud Room Bridge
 *
 * 1. Cellular-Aware HTTP Routing:
 *    When a phone is hosting or connected to an offline Mesh Wi-Fi Hotspot, standard
 *    URL.openConnection() fails if Android routes it to the offline Wi-Fi interface.
 *    [openInternetConnection] explicitly binds to a validated Internet or Cellular (4G/5G)
 *    network interface so offline mesh peers and connected laptops get live answers.
 *
 * 2. High-Utility Zero-Key Slash Commands:
 *    - `/ask <question>` -> Free AI & Technical/Code/First-Aid Assistant (Pollinations AI + DuckDuckGo + Wiki fallback)
 *    - `/tr <lang> <text>` -> Multi-language live translator (Hindi, English, Tamil, Spanish, Japanese, etc.)
 *    - `/weather [city]` -> Live Open-Meteo satellite weather & wind forecast for any city
 *    - `/wiki <topic>` -> Wikipedia OpenSearch + REST v1 summary with revision timestamp & source URL
 *    - `/web <url>` -> Clean readable text extraction from any webpage
 *    - `/quake` -> Silent backup command for live USGS global earthquake telemetry
 *
 * 3. Dead-Zone Auto-Retry Queue:
 *    If a command is entered when 0% signal exists, it is queued in [pendingDeadZoneCommands]
 *    and automatically executed the moment cellular or Wi-Fi internet returns.
 *
 * 4. Optional 6-Digit Cloud Room Bridge (via `ntfy.sh` JSON stream, zero encryption overhead).
 */
object LifelineManager {
    private const val TAG = "LifelineManager"
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val processedCommandIds = Collections.synchronizedSet(LinkedHashSet<String>())
    private val seenCloudMsgIds = Collections.synchronizedSet(LinkedHashSet<String>())

    data class PendingGatewayCommand(
        val rawCommand: String,
        val requesterName: String,
        val timestamp: Long = System.currentTimeMillis()
    )

    private val pendingDeadZoneCommands = Collections.synchronizedList(mutableListOf<PendingGatewayCommand>())
    private var deadZoneWatcherJob: Job? = null

    @Volatile
    private var keptAliveCellularNetwork: Network? = null

    @Volatile
    private var cellularCallbackRegistered: Boolean = false

    @Volatile
    var isCloudBridgeActive: Boolean = false
        private set

    @Volatile
    var activeCloudPin: String = ""
        private set

    private var cloudBridgeJob: Job? = null

    /**
     * Requests Android OS to keep the 5G/4G Cellular modem active in parallel even when
     * the Wi-Fi chip is connected to an offline Local Hotspot (10.x.x.x or 192.168.x.x).
     * Does NOT call bindProcessToNetwork, so local Wi-Fi sockets and other apps are 100% unaffected.
     */
    fun ensureCellularKeepAlive(context: Context) {
        CellularBridgeClient.init(context)
        if (cellularCallbackRegistered) return
        try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val req = android.net.NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.requestNetwork(req, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    keptAliveCellularNetwork = network
                    Log.d(TAG, "Parallel 5G/Cellular interface kept alive alongside Local Wi-Fi")
                }

                override fun onLost(network: Network) {
                    if (keptAliveCellularNetwork == network) {
                        keptAliveCellularNetwork = null
                    }
                }
            })
            cellularCallbackRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Could not request parallel cellular keep-alive: ${e.message}")
        }
    }

    private fun findInternetNetwork(context: Context): Network? {
        ensureCellularKeepAlive(context)
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return keptAliveCellularNetwork
            val allNetworks = cm.allNetworks
            // 1. Prefer a network with both INTERNET and VALIDATED
            for (net in allNetworks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                ) {
                    return net
                }
            }
            // 2. Use kept-alive Cellular network if available
            keptAliveCellularNetwork?.let { return it }
            // 3. Fallback to any Cellular network with INTERNET capability
            for (net in allNetworks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                ) {
                    return net
                }
            }
            cm.activeNetwork
        } catch (e: Exception) {
            keptAliveCellularNetwork
        }
    }

    fun hasAnyInternetInterface(context: Context): Boolean {
        ensureCellularKeepAlive(context)
        if (keptAliveCellularNetwork != null) return true
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            cm.allNetworks.any { net ->
                val caps = cm.getNetworkCapabilities(net)
                caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
            }
        } catch (e: Exception) {
            NetworkUtils.hasInternet(context)
        }
    }

    private fun openInternetConnection(context: Context, url: URL, timeoutMs: Int = 10_000): HttpURLConnection {
        val net = findInternetNetwork(context)
        val conn = (net?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        conn.setRequestProperty("User-Agent", "AirChat-Mesh-Gateway/2.0")
        conn.setRequestProperty("Accept-Encoding", "gzip, deflate")
        conn.setRequestProperty("Connection", "keep-alive")
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        return conn
    }

    /**
     * Reads an HTTP response stream with transparent GZIP / Deflate decompression
     * AND Partial-Buffer Recovery for 1-2 bar dying cellular towers:
     * If a weak cellular socket resets or times out mid-stream after already delivering
     * >= 40 characters of the AI answer, we salvage the partial buffer instead of failing!
     */
    private fun readCompressedResponse(conn: HttpURLConnection): String {
        val encoding = (conn.contentEncoding ?: "").lowercase()
        val rawStream = conn.inputStream
        val decodedStream = when {
            encoding.contains("gzip") -> java.util.zip.GZIPInputStream(rawStream)
            encoding.contains("deflate") -> java.util.zip.InflaterInputStream(rawStream)
            else -> rawStream
        }
        val sb = StringBuilder()
        val reader = BufferedReader(InputStreamReader(decodedStream, Charsets.UTF_8))
        val charBuf = CharArray(256)
        try {
            while (true) {
                val n = reader.read(charBuf)
                if (n <= 0) break
                sb.append(charBuf, 0, n)
            }
        } catch (e: Exception) {
            if (sb.length < 40) throw e
            Log.i(TAG, "1-bar Partial-Buffer Recovery salvaged ${sb.length} chars before stream drop")
        } finally {
            try { reader.close() } catch (_: Exception) {}
        }
        val result = sb.toString().trim()
        CellularBridgeClient.recordServedBytes(result.toByteArray(Charsets.UTF_8).size.toLong(), isGuestRequest = true)
        return result
    }

    fun quantizePromptForLowSignal(rawQuery: String): String =
        MicroPacketAiCodec.quantizePrompt(rawQuery).quantizedQuery

    fun computeSimHash64(text: String): Long =
        MicroPacketAiCodec.computeSimHash64(text)

    private fun lookupSemanticCache(context: Context?, question: String): String? =
        MicroPacketAiCodec.lookup(context, question)

    private fun storeInSemanticCache(context: Context?, question: String, answer: String) =
        MicroPacketAiCodec.store(context, question, answer)

    fun getSemanticCacheCount(context: Context? = null): Int =
        MicroPacketAiCodec.getCachedEntryCount(context)

    // =========================================================================
    // OFFLINE LAPTOP LOCAL-LLM WORKER BRIDGE (Direct LAN + Browser Proxy)
    // =========================================================================

    data class LocalLlmJob(
        val id: String,
        val question: String,
        val quantizedPrompt: String,
        val requesterName: String,
        val createdAt: Long = System.currentTimeMillis()
    )

    private val pendingLocalLlmJobs = Collections.synchronizedList(mutableListOf<LocalLlmJob>())
    private val inFlightLlmWaiters = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<String>>()

    @Volatile
    var localLlmWorkerLastSeenMs: Long = 0L
        private set

    @Volatile
    var localLlmWorkerModel: String = ""
        private set

    @Volatile
    var lastDiscoveredDirectLanLlmIp: String = ""
        private set

    fun isLocalLlmWorkerOnline(): Boolean =
        (System.currentTimeMillis() - localLlmWorkerLastSeenMs) < 15_000L ||
            lastDiscoveredDirectLanLlmIp.isNotBlank()

    fun getActiveAiRouteSummary(context: Context): String {
        val cacheCount = getSemanticCacheCount(context)
        return when {
            isLocalLlmWorkerOnline() -> {
                val model = localLlmWorkerModel.ifBlank { "Local Q4 LLM" }
                "🧠 Offline Local AI ($model) • $cacheCount cached"
            }
            hasAnyInternetInterface(context) -> {
                "⚡ Micro-Packet GZIP AI (~110B/MTU) • $cacheCount cached"
            }
            else -> {
                "📦 Offline SimHash LSH Cache ($cacheCount answers)"
            }
        }
    }

    fun pollNextLocalLlmJob(modelName: String): LocalLlmJob? {
        localLlmWorkerLastSeenMs = System.currentTimeMillis()
        if (modelName.isNotBlank()) {
            localLlmWorkerModel = modelName
        }
        synchronized(pendingLocalLlmJobs) {
            val now = System.currentTimeMillis()
            pendingLocalLlmJobs.removeAll { now - it.createdAt > 60_000L }
            return if (pendingLocalLlmJobs.isNotEmpty()) pendingLocalLlmJobs.removeAt(0) else null
        }
    }

    private fun formatWithCompressionTelemetry(
        headerLabel: String,
        question: String,
        bodyText: String
    ): String {
        return bodyText.trim()
    }

    fun onLocalLlmReplyReceived(context: Context, jobId: String, question: String, answer: String, modelName: String) {
        localLlmWorkerLastSeenMs = System.currentTimeMillis()
        if (answer.isBlank()) return
        val cleanModel = modelName.ifBlank { localLlmWorkerModel.ifBlank { "Local Q4 LLM" } }
        localLlmWorkerModel = cleanModel
        val formatted = formatWithCompressionTelemetry(
            headerLabel = "Offline Local AI ($cleanModel)",
            question = question,
            bodyText = answer
        )
        storeInSemanticCache(context, question, formatted)
        synchronized(pendingDeadZoneCommands) {
            pendingDeadZoneCommands.removeAll {
                it.rawCommand.equals("/ask $question", ignoreCase = true) ||
                    it.rawCommand.equals(question, ignoreCase = true)
            }
        }
        val waiter = inFlightLlmWaiters.remove(jobId)
        if (waiter != null && !waiter.isCompleted) {
            waiter.complete(formatted)
        } else {
            postGatewayReplyToRoom(context, formatted)
        }
    }

    /**
     * Direct Phone -> Laptop LAN Probe (0 Browser Tabs Needed!):
     * Directly queries connected Wi-Fi/Hotspot peer IPs on ports 11434 (Ollama) and 1234 (LM Studio).
     * If a laptop on the offline Hotspot or same Wi-Fi has Ollama or LM Studio listening on LAN,
     * the phone executes quantized Q4 inference directly over local TCP/HTTP with 0% internet!
     */
    private fun tryDirectLanLocalLlm(context: Context, originalQuestion: String, quantizedPrompt: String): String? {
        val state = MeshNetworkManager.uiState.value
        val candidateIps = LinkedHashSet<String>()
        if (lastDiscoveredDirectLanLlmIp.isNotBlank()) {
            candidateIps.add(lastDiscoveredDirectLanLlmIp)
        }
        candidateIps.addAll(state.approvedSpectators)
        candidateIps.addAll(state.favoriteDeviceIps)
        MeshNetworkManager.wifiSocketManager?.activeWifiNodes?.value?.keys?.let { candidateIps.addAll(it) }
        state.discoveredHostIp?.takeIf { it.isNotBlank() }?.let { candidateIps.add(it) }

        val myIp = NetworkUtils.getWifiIp() ?: NetworkUtils.getLocalIpAddress()
        candidateIps.remove(myIp)
        candidateIps.remove("127.0.0.1")

        val sysConstraint = "Terse telegraphic answer. Max 45 words. Direct facts or code only, zero filler."

        for (ip in candidateIps) {
            if (ip.isBlank()) continue
            // 1. Try Ollama Direct LAN (:11434)
            try {
                val tagsConn = (URL("http://$ip:11434/api/tags").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 650
                    readTimeout = 1500
                }
                if (tagsConn.responseCode in 200..299) {
                    val tagsJson = JSONObject(tagsConn.inputStream.bufferedReader().use { it.readText() })
                    val models = tagsJson.optJSONArray("models")
                    val modelName = if (models != null && models.length() > 0) {
                        models.getJSONObject(0).optString("name", "qwen2.5:3b")
                    } else "qwen2.5:3b"

                    val genConn = (URL("http://$ip:11434/api/generate").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        connectTimeout = 1200
                        readTimeout = 12_000
                    }
                    val reqJson = JSONObject().apply {
                        put("model", modelName)
                        put("prompt", "$sysConstraint\nQuestion: $quantizedPrompt")
                        put("stream", false)
                    }
                    OutputStreamWriter(genConn.outputStream, Charsets.UTF_8).use {
                        it.write(reqJson.toString())
                    }
                    if (genConn.responseCode in 200..299) {
                        val respJson = JSONObject(genConn.inputStream.bufferedReader().use { it.readText() })
                        val ans = respJson.optString("response", "").trim()
                        if (ans.isNotBlank()) {
                            lastDiscoveredDirectLanLlmIp = ip
                            localLlmWorkerModel = "$modelName@$ip"
                            localLlmWorkerLastSeenMs = System.currentTimeMillis()
                            val formatted = formatWithCompressionTelemetry(
                                headerLabel = "Offline LAN Ollama ($modelName @ $ip)",
                                question = originalQuestion,
                                bodyText = ans
                            )
                            storeInSemanticCache(context, originalQuestion, formatted)
                            return formatted
                        }
                    }
                }
            } catch (_: Exception) {}

            // 2. Try LM Studio / OpenAI-Compatible Direct LAN (:1234)
            try {
                val lmConn = (URL("http://$ip:1234/v1/chat/completions").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 650
                    readTimeout = 12_000
                }
                val messagesArr = JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", sysConstraint))
                    put(JSONObject().put("role", "user").put("content", quantizedPrompt))
                }
                val reqJson = JSONObject().apply {
                    put("messages", messagesArr)
                    put("max_tokens", 120)
                }
                OutputStreamWriter(lmConn.outputStream, Charsets.UTF_8).use {
                    it.write(reqJson.toString())
                }
                if (lmConn.responseCode in 200..299) {
                    val respJson = JSONObject(lmConn.inputStream.bufferedReader().use { it.readText() })
                    val modelName = respJson.optString("model", "LM-Studio-Q4")
                    val ans = respJson.optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.optString("content", "")
                        ?.trim() ?: ""
                    if (ans.isNotBlank()) {
                        lastDiscoveredDirectLanLlmIp = ip
                        localLlmWorkerModel = "$modelName@$ip"
                        localLlmWorkerLastSeenMs = System.currentTimeMillis()
                        val formatted = formatWithCompressionTelemetry(
                            headerLabel = "Offline LAN LM-Studio ($modelName @ $ip)",
                            question = originalQuestion,
                            bodyText = ans
                        )
                        storeInSemanticCache(context, originalQuestion, formatted)
                        return formatted
                    }
                }
            } catch (_: Exception) {}
        }
        return null
    }

    fun isGatewaySlashCommand(rawText: String): Boolean {
        val lower = rawText.trim().lowercase()
        return lower == "/ask" ||
            lower.startsWith("/ask ") ||
            lower.startsWith("/ai ") ||
            lower == "/tr" ||
            lower.startsWith("/tr ") ||
            lower.startsWith("/translate ") ||
            lower == "/weather" ||
            lower.startsWith("/weather ") ||
            lower == "/wiki" ||
            lower.startsWith("/wiki ") ||
            lower.startsWith("/web ") ||
            lower == "/quake" ||
            lower.startsWith("/quake ")
    }

    private fun enqueueCommandForRetry(context: Context, trimmed: String, requesterName: String, reasonNotice: String?) {
        synchronized(pendingDeadZoneCommands) {
            if (pendingDeadZoneCommands.none { it.rawCommand.equals(trimmed, ignoreCase = true) }) {
                pendingDeadZoneCommands.add(PendingGatewayCommand(trimmed, requesterName))
            }
        }
        ensureDeadZoneWatcher(context.applicationContext)
        if (!reasonNotice.isNullOrBlank() &&
            (requesterName == "Me" || requesterName == MeshNetworkManager.uiState.value.localUserName)
        ) {
            postLocalNoticeOnly(reasonNotice)
        }
    }

    /**
     * Checks if [rawText] is a gateway slash command (`/ask`, `/tr`, `/weather`, `/wiki`, `/web`, `/quake`).
     * Full Zero-Shortcut 4-Stage Pipeline:
     * 1. Persistent 64-Bit SimHash + 4-Band LSH Semantic Cache (0 ms, 0 bytes, 100% offline)
     * 2. Zero-Internet Laptop Local-LLM Compute Mesh (Direct LAN :11434/:1234 probe OR Browser Worker proxy)
     * 3. Ultra-Low-Bandwidth GZIP Micro-Packet Cellular Race + Partial-Buffer Recovery (1-2 bar towers)
     * 4. Dead-Zone & Multi-SIM Mesh Auto-Retry Queue
     */
    fun checkAndHandleGatewayCommand(
        context: Context,
        rawText: String,
        requesterName: String,
        commandDedupeKey: String = "${requesterName}_${rawText.trim()}_${System.currentTimeMillis() / 3000}"
    ): Boolean {
        val trimmed = rawText.trim()
        if (!isGatewaySlashCommand(trimmed)) return false

        synchronized(processedCommandIds) {
            if (!processedCommandIds.add(commandDedupeKey)) return true
            if (processedCommandIds.size > 200) {
                val it = processedCommandIds.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
        }

        val lower = trimmed.lowercase()
        val isAskCmd = lower.startsWith("/ask ") || lower.startsWith("/ai ")
        val askQuestion = when {
            lower.startsWith("/ask ") -> trimmed.drop("/ask ".length).trim()
            lower.startsWith("/ai ") -> trimmed.drop("/ai ".length).trim()
            else -> ""
        }

        // Stage 1: Persistent 64-Bit SimHash + 4-Band LSH Cache (0 bytes, instant offline hit)
        if (isAskCmd && askQuestion.isNotBlank()) {
            val cached = lookupSemanticCache(context, askQuestion)
            if (!cached.isNullOrBlank()) {
                postGatewayReplyToRoom(context, cached)
                return true
            }
        }

        scope.launch {
            val isLocalOrigin = requesterName == "Me" || requesterName == MeshNetworkManager.uiState.value.localUserName
            if (!isLocalOrigin && !MeshNetworkManager.uiState.value.isHotspotActive) {
                delay(900L)
            }

            if (isAskCmd && askQuestion.isNotBlank()) {
                val metrics = MicroPacketAiCodec.quantizePrompt(askQuestion)

                // Stage 2A: Direct Phone -> Laptop LAN Ollama (:11434) / LM Studio (:1234) Probe (0% Internet)
                val directLanAns = tryDirectLanLocalLlm(context, askQuestion, metrics.quantizedQuery)
                if (!directLanAns.isNullOrBlank()) {
                    postGatewayReplyToRoom(context, directLanAns)
                    return@launch
                }

                // Stage 2B: Browser-Proxied Laptop Local-LLM Worker (when WebChat or Desktop Dock is open)
                if ((System.currentTimeMillis() - localLlmWorkerLastSeenMs) < 15_000L) {
                    val jobId = "llm_${System.currentTimeMillis()}"
                    val waiter = kotlinx.coroutines.CompletableDeferred<String>()
                    inFlightLlmWaiters[jobId] = waiter
                    synchronized(pendingLocalLlmJobs) {
                        pendingLocalLlmJobs.add(
                            LocalLlmJob(
                                id = jobId,
                                question = askQuestion,
                                quantizedPrompt = metrics.quantizedQuery,
                                requesterName = requesterName
                            )
                        )
                    }
                    val browserLlmAns = kotlinx.coroutines.withTimeoutOrNull(8500L) {
                        waiter.await()
                    }
                    inFlightLlmWaiters.remove(jobId)
                    if (!browserLlmAns.isNullOrBlank()) {
                        postGatewayReplyToRoom(context, browserLlmAns)
                        return@launch
                    }
                }
            }

            // Host Data Guard enforcement for guest bridge requests
            if (!isLocalOrigin && !CellularBridgeClient.canServeGuestBridge()) {
                val guard = CellularBridgeClient.guardState.value
                val reason = if (!guard.isBridgeEnabled) {
                    "🛡️ *Host Data Guard:* Guest internet bridge is paused by host."
                } else {
                    "🛡️ *Host Data Guard:* Session cap (${guard.budgetCapMb} MB) reached. Local offline chat & cache remain active."
                }
                postGatewayReplyToRoom(context, reason)
                return@launch
            }

            // Stage 3: Check Cellular / Wi-Fi Internet Interface for 1-2 Bar Micro-Packet Race
            if (!hasAnyInternetInterface(context)) {
                if (isAskCmd && askQuestion.isNotBlank()) {
                    synchronized(pendingLocalLlmJobs) {
                        pendingLocalLlmJobs.add(
                            LocalLlmJob(
                                id = "llm_${System.currentTimeMillis()}",
                                question = askQuestion,
                                quantizedPrompt = quantizePromptForLowSignal(askQuestion),
                                requesterName = requesterName
                            )
                        )
                    }
                }
                enqueueCommandForRetry(
                    context = context,
                    trimmed = trimmed,
                    requesterName = requesterName,
                    reasonNotice = "⏳ *Offline Mesh Queue:* 0% internet & no local Ollama laptop detected yet. " +
                        "Broadcasted quantized packet across mesh peers and queued for 1-bar signal or laptop Local-LLM connection."
                )
                return@launch
            }

            val replyText = executeCommandNow(context, trimmed)
            if (!replyText.isNullOrBlank()) {
                synchronized(pendingDeadZoneCommands) {
                    pendingDeadZoneCommands.removeAll { it.rawCommand.equals(trimmed, ignoreCase = true) }
                }
                postGatewayReplyToRoom(context, replyText)
            } else {
                enqueueCommandForRetry(
                    context = context,
                    trimmed = trimmed,
                    requesterName = requesterName,
                    reasonNotice = "⏳ *1-Bar Micro-Packet Queue:* Tower dropped packets for `$trimmed`. Auto-retrying in background."
                )
            }
        }
        return true
    }

    private fun ensureDeadZoneWatcher(appContext: Context) {
        if (deadZoneWatcherJob?.isActive == true) return
        deadZoneWatcherJob = scope.launch {
            while (isActive && pendingDeadZoneCommands.isNotEmpty()) {
                delay(4500L)
                if (hasAnyInternetInterface(appContext) || isLocalLlmWorkerOnline()) {
                    val snapshot = synchronized(pendingDeadZoneCommands) {
                        pendingDeadZoneCommands.toList()
                    }
                    for (item in snapshot) {
                        val ans = executeCommandNow(appContext, item.rawCommand)
                        if (!ans.isNullOrBlank()) {
                            synchronized(pendingDeadZoneCommands) {
                                pendingDeadZoneCommands.remove(item)
                            }
                            postGatewayReplyToRoom(
                                appContext,
                                "⚡ *[Auto-Resolved from Low-Signal / Offline Queue]*\n$ans"
                            )
                        }
                    }
                }
            }
        }
    }

    private fun executeCommandNow(context: Context, trimmed: String): String? {
        val lower = trimmed.lowercase()
        return try {
            when {
                lower == "/ask" || lower.startsWith("/ask ") || lower.startsWith("/ai ") -> {
                    val q = when {
                        lower.startsWith("/ask ") -> trimmed.drop("/ask ".length).trim()
                        lower.startsWith("/ai ") -> trimmed.drop("/ai ".length).trim()
                        else -> ""
                    }
                    fetchSmartAskAnswer(context, q)
                }
                lower == "/tr" || lower.startsWith("/tr ") || lower.startsWith("/translate ") -> {
                    val rest = when {
                        lower.startsWith("/translate ") -> trimmed.drop("/translate ".length).trim()
                        lower.startsWith("/tr ") -> trimmed.drop("/tr ".length).trim()
                        else -> ""
                    }
                    fetchFreeTranslation(context, rest)
                }
                lower == "/weather" || lower.startsWith("/weather ") -> {
                    val queryCity = trimmed.drop("/weather".length).trim()
                    fetchFreeWeatherReport(context, queryCity)
                }
                lower == "/wiki" || lower.startsWith("/wiki ") -> {
                    val topic = trimmed.drop("/wiki".length).trim()
                    fetchFreeWikiSummary(context, topic)
                }
                lower.startsWith("/web ") -> {
                    val targetUrl = trimmed.drop("/web ".length).trim()
                    fetchCleanWebText(context, targetUrl)
                }
                lower == "/quake" || lower.startsWith("/quake ") -> {
                    fetchLiveEarthquakeReport(context)
                }
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Gateway fetch timed out / failed (will auto-retry in queue): ${e.message}")
            null
        }
    }

    private fun postLocalNoticeOnly(noticeText: String) {
        val msg = ChatMessage(
            id = UUID.randomUUID().toString(),
            senderName = "✨ AirChat AI",
            senderId = "system_gateway",
            message = noticeText,
            isFromMe = false
        )
        MeshNetworkManager._uiState.update { it.copy(messages = it.messages + msg) }
    }

    private fun postGatewayReplyToRoom(context: Context, replyText: String) {
        val msgId = UUID.randomUUID().toString()
        val gatewayMsg = ChatMessage(
            id = msgId,
            senderName = "✨ AirChat AI",
            senderId = "system_gateway",
            message = replyText,
            isFromMe = false
        )
        MeshNetworkManager._uiState.update { it.copy(messages = it.messages + gatewayMsg) }

        val chatPacket = com.aetherweb.app.protocol.MeshPacket.Chat(
            message = replyText,
            senderName = "✨ AirChat AI",
            senderHandle = "@ai",
            recipientId = null,
            messageId = msgId
        )
        MeshNetworkManager.meshRouter.routePacket(chatPacket)
        MeshNetworkManager.fanOutToGuests(replyText, "✨ AirChat AI")
        publishToCloudBridgeIfActive(context, msgId, "system_gateway", "✨ AirChat AI", replyText)
    }

    // =========================================================================
    // 1. ULTRA-LOW-BANDWIDTH `/ask` ENGINE (Micro-Packet GZIP + SimHash LSH)
    // =========================================================================

    private fun fetchSmartAskAnswer(context: Context, question: String): String {
        if (question.isBlank()) {
            return "🧠 *AI Assistant*\n" +
                "Ask anything — coding, quick facts, study help, or first-aid:\n" +
                "• `/ask captain of Mumbai Indians`\n" +
                "• `/ask binary search in Kotlin`\n" +
                "• `/ask first aid for snake bite`"
        }

        // 1. Check 0-byte Persistent SimHash + 4-Band LSH Semantic Cache first
        lookupSemanticCache(context, question)?.let { cached ->
            return cached
        }

        // 2. Quantize prompt entropy (strip zero-entropy conversational fluff)
        val metrics = MicroPacketAiCodec.quantizePrompt(question)
        val quantizedQ = metrics.quantizedQuery

        // 3. Try Direct Phone -> Laptop LAN Local-LLM (Ollama :11434 / LM Studio :1234) first (0% internet)
        tryDirectLanLocalLlm(context, question, quantizedQ)?.let { lanAns ->
            return lanAns
        }

        // 4. Live Wikipedia Full-Text RAG Grounding (ensures factual, sports & current queries are accurate)
        val isCodeOrMathQuery = question.contains("{") || question.contains("fun ") ||
            question.contains("def ") || question.contains("algorithm", ignoreCase = true)
        val wikiGrounding = if (!isCodeOrMathQuery) {
            try { fetchWikiFullTextSearch(context, question) } catch (_: Exception) { null }
        } else null

        val groundingContext = if (wikiGrounding != null) {
            val snippetsJoined = wikiGrounding.topSnippets.take(2).joinToString(" • ")
            "\n[Live Wikipedia Reference - ${wikiGrounding.bestTitle}: $snippetsJoined ${wikiGrounding.summaryExtract.take(360)}]"
        } else ""

        // 5. Primary 1-2 Bar Cellular Micro-Packet GZIP AI (OpenAI JSON POST with live Wiki grounding)
        try {
            val postUrl = URL("https://text.pollinations.ai/openai")
            val conn = openInternetConnection(context, postUrl, timeoutMs = 11_000)
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")

            val messagesArr = JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", "Direct, accurate, telegraphic answer in 1-3 sentences (max 55 words). Use the Live Wikipedia Reference facts if provided. Zero filler.")
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", "$question$groundingContext")
                })
            }
            val payloadJson = JSONObject().apply {
                put("model", "openai")
                put("messages", messagesArr)
                put("seed", 42)
            }.toString()

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payloadJson)
                writer.flush()
            }

            if (conn.responseCode in 200..299) {
                val rawResp = readCompressedResponse(conn).trim()
                val extractedAns = if (rawResp.startsWith("{")) {
                    try {
                        val root = JSONObject(rawResp)
                        root.optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("message")
                            ?.optString("content", "")
                            ?.trim()
                            .orEmpty()
                    } catch (_: Exception) { "" }
                } else {
                    rawResp
                }
                if (extractedAns.isNotBlank() && !extractedAns.startsWith("<!DOCTYPE", ignoreCase = true)) {
                    val clipped = if (extractedAns.length > 520) extractedAns.take(520) + "..." else extractedAns
                    val formatted = formatWithCompressionTelemetry(
                        headerLabel = if (wikiGrounding != null) "Micro-Packet AI + Wiki-RAG" else "Micro-Packet AI",
                        question = question,
                        bodyText = clipped
                    )
                    storeInSemanticCache(context, question, formatted)
                    return formatted
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Primary POST Micro-Packet AI fallback: ${e.message}")
        }

        // 6. Secondary Micro-Packet GET AI Endpoint (with grounded prompt)
        try {
            val sysPrompt = "Direct accurate answer in max 45 words."
            val shortGround = if (wikiGrounding != null) {
                " (Fact: ${wikiGrounding.bestTitle} - ${wikiGrounding.topSnippets.firstOrNull() ?: wikiGrounding.summaryExtract.take(180)})"
            } else ""
            val fullPrompt = "$sysPrompt Q: $question$shortGround"
            val encoded = URLEncoder.encode(fullPrompt, "UTF-8").replace("+", "%20")
            val aiUrl = URL("https://text.pollinations.ai/$encoded?model=openai&seed=42")
            val conn = openInternetConnection(context, aiUrl, timeoutMs = 10_000)
            if (conn.responseCode in 200..299) {
                val rawAns = readCompressedResponse(conn).trim()
                if (rawAns.isNotBlank() && !rawAns.startsWith("<!DOCTYPE", ignoreCase = true)) {
                    val clipped = if (rawAns.length > 480) rawAns.take(480) + "..." else rawAns
                    val formatted = formatWithCompressionTelemetry(
                        headerLabel = "Micro-Packet AI",
                        question = question,
                        bodyText = clipped
                    )
                    storeInSemanticCache(context, question, formatted)
                    return formatted
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Secondary GET Micro-Packet AI fallback: ${e.message}")
        }

        // 7. Fallback 1: Grounded Wikipedia Full-Text Match + Summary
        if (wikiGrounding != null) {
            val bodyBuilder = StringBuilder()
            if (wikiGrounding.topSnippets.isNotEmpty()) {
                bodyBuilder.append("🎯 *${wikiGrounding.bestTitle}:* ${wikiGrounding.topSnippets.first()}\n")
            }
            if (wikiGrounding.summaryExtract.isNotBlank()) {
                bodyBuilder.append(wikiGrounding.summaryExtract.take(360))
            }
            val body = bodyBuilder.toString().trim()
            if (body.isNotBlank()) {
                val formatted = formatWithCompressionTelemetry(
                    headerLabel = "Micro-Packet Wiki-Search",
                    question = question,
                    bodyText = body
                )
                storeInSemanticCache(context, question, formatted)
                return formatted
            }
        }

        // 8. Fallback 2: DuckDuckGo Instant Answer JSON API (GZIP compressed)
        try {
            val encoded = URLEncoder.encode(quantizedQ, "UTF-8")
            val ddgUrl = URL("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
            val conn = openInternetConnection(context, ddgUrl, timeoutMs = 8_000)
            if (conn.responseCode in 200..299) {
                val json = JSONObject(readCompressedResponse(conn))
                val abstractText = json.optString("AbstractText", "").trim()
                val answerText = json.optString("Answer", "").trim()
                val definitionText = json.optString("Definition", "").trim()
                val best = listOf(answerText, abstractText, definitionText).firstOrNull { it.isNotBlank() }
                if (!best.isNullOrBlank()) {
                    val formatted = formatWithCompressionTelemetry(
                        headerLabel = "Micro-Packet Search",
                        question = question,
                        bodyText = best.take(420)
                    )
                    storeInSemanticCache(context, question, formatted)
                    return formatted
                }
            }
        } catch (_: Exception) {}

        // 9. Final Fallback: Wikipedia Full-Text Summary
        return fetchFreeWikiSummary(context, question)
    }

    // =========================================================================
    // 2. LIVE MULTI-LANGUAGE TRANSLATOR (`/tr <lang> <text>`)
    // =========================================================================

    private val languageCodeMap = mapOf(
        "hi" to "hi", "hindi" to "hi",
        "en" to "en", "english" to "en",
        "ta" to "ta", "tamil" to "ta",
        "te" to "te", "telugu" to "te",
        "mr" to "mr", "marathi" to "mr",
        "bn" to "bn", "bengali" to "bn",
        "gu" to "gu", "gujarati" to "gu",
        "kn" to "kn", "kannada" to "kn",
        "ml" to "ml", "malayalam" to "ml",
        "pa" to "pa", "punjabi" to "pa",
        "ur" to "ur", "urdu" to "ur",
        "es" to "es", "spanish" to "es",
        "fr" to "fr", "french" to "fr",
        "de" to "de", "german" to "de",
        "ja" to "ja", "japanese" to "ja",
        "ko" to "ko", "korean" to "ko",
        "zh" to "zh-CN", "chinese" to "zh-CN",
        "ar" to "ar", "arabic" to "ar",
        "ru" to "ru", "russian" to "ru"
    )

    private fun fetchFreeTranslation(context: Context, rawArgs: String): String {
        if (rawArgs.isBlank()) {
            return "🌐 *Mesh Live Translator*\nUsage: `/tr <language> <text>`\nExamples:\n" +
                "• `/tr hindi Where is the nearest hospital?`\n" +
                "• `/tr tamil Welcome to our campus`\n" +
                "• `/tr japanese Thank you very much`\n" +
                "• `/tr english नमस्ते आप कैसे हैं`"
        }
        val parts = rawArgs.split(Regex("\\s+"), limit = 2)
        val firstToken = parts[0].lowercase()
        val targetLangCode = languageCodeMap[firstToken] ?: "hi"
        val textToTranslate = if (languageCodeMap.containsKey(firstToken) && parts.size > 1) {
            parts[1].trim()
        } else {
            rawArgs.trim()
        }

        if (textToTranslate.isBlank()) {
            return "🌐 Please provide text to translate, e.g. `/tr hindi How are you?`"
        }

        // Detect if input is non-ASCII (e.g. Hindi/Tamil/Japanese) to pick source language for MyMemory
        val isMostlyAscii = textToTranslate.count { it.code < 128 } > (textToTranslate.length / 2)
        val sourceLangCode = if (!isMostlyAscii && targetLangCode == "en") "hi" else if (targetLangCode == "en") "es" else "en"

        // Primary: MyMemory Free Translation API (if source != target)
        if (sourceLangCode != targetLangCode) {
            try {
                val encodedText = URLEncoder.encode(textToTranslate, "UTF-8")
                val langPair = URLEncoder.encode("$sourceLangCode|$targetLangCode", "UTF-8")
                val url = URL("https://api.mymemory.translated.net/get?q=$encodedText&langpair=$langPair")
                val conn = openInternetConnection(context, url)
                if (conn.responseCode in 200..299) {
                    val json = JSONObject(readCompressedResponse(conn))
                    val translated = json.optJSONObject("responseData")?.optString("translatedText", "")?.trim() ?: ""
                    if (translated.isNotBlank() && !translated.contains("MYMEMORY WARNING", ignoreCase = true)) {
                        return "🌐 *Live Translation ($sourceLangCode → $targetLangCode)*\n" +
                            "• Original: $textToTranslate\n" +
                            "• Translated: *$translated*"
                    }
                }
            } catch (_: Exception) {}
        }

        // Universal Fallback: AI Translator for any language pair
        return fetchSmartAskAnswer(context, "Translate the following text accurately into $firstToken (provide only the translation and pronunciation): \"$textToTranslate\"")
    }

    // =========================================================================
    // 3. LIVE SATELLITE WEATHER (`/weather [city]`)
    // =========================================================================

    private fun fetchFreeWeatherReport(context: Context, cityQuery: String): String {
        var lat = Double.NaN
        var lng = Double.NaN
        var locationLabel = ""

        val state = MeshNetworkManager.uiState.value
        val myLoc = state.userLocations[MeshNetworkManager.localNodeId] ?: state.userLocations.values.firstOrNull()

        if (cityQuery.isNotBlank()) {
            val encoded = URLEncoder.encode(cityQuery, "UTF-8")
            val geoUrl = URL("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json")
            val geoConn = openInternetConnection(context, geoUrl)
            val geoJson = JSONObject(readCompressedResponse(geoConn))
            val results = geoJson.optJSONArray("results")
            if (results != null && results.length() > 0) {
                val first = results.getJSONObject(0)
                lat = first.getDouble("latitude")
                lng = first.getDouble("longitude")
                val name = first.optString("name", cityQuery)
                val admin1 = first.optString("admin1", "")
                val country = first.optString("country", "")
                locationLabel = listOf(name, admin1, country).filter { it.isNotBlank() }.distinct().joinToString(", ")
            } else {
                return "🌦️ Could not find city '$cityQuery'. Try `/weather Mumbai`, `/weather Delhi`, `/weather Tokyo`, or `/weather London`."
            }
        } else if (myLoc != null && (myLoc.lat != 0.0 || myLoc.lng != 0.0)) {
            lat = myLoc.lat
            lng = myLoc.lng
            locationLabel = "Device GPS (%.4f, %.4f)".format(lat, lng)
        } else {
            try {
                val ipGeoConn = openInternetConnection(context, URL("https://ipwho.is/"))
                val ipJson = JSONObject(readCompressedResponse(ipGeoConn))
                if (ipJson.optBoolean("success", false)) {
                    lat = ipJson.optDouble("latitude", Double.NaN)
                    lng = ipJson.optDouble("longitude", Double.NaN)
                    val city = ipJson.optString("city", "")
                    val region = ipJson.optString("region", "")
                    val country = ipJson.optString("country", "")
                    locationLabel = listOf(city, region, country).filter { it.isNotBlank() }.joinToString(", ") + " (Auto-Detected)"
                }
            } catch (_: Exception) {}
            if (lat.isNaN() || lng.isNaN()) {
                lat = 28.6139
                lng = 77.2090
                locationLabel = "New Delhi, India (Tip: type `/weather <your city>`)"
            }
        }

        val weatherUrl = URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lng" +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code" +
                "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=1"
        )
        val conn = openInternetConnection(context, weatherUrl)
        val root = JSONObject(readCompressedResponse(conn))
        val current = root.optJSONObject("current")
        val daily = root.optJSONObject("daily")

        val temp = current?.optDouble("temperature_2m", Double.NaN) ?: Double.NaN
        val feelsLike = current?.optDouble("apparent_temperature", Double.NaN) ?: Double.NaN
        val humidity = current?.optInt("relative_humidity_2m", -1) ?: -1
        val wind = current?.optDouble("wind_speed_10m", 0.0) ?: 0.0
        val code = current?.optInt("weather_code", 0) ?: 0
        val obsTime = current?.optString("time", "") ?: ""
        val tz = root.optString("timezone_abbreviation", root.optString("timezone", ""))
        val maxTemp = daily?.optJSONArray("temperature_2m_max")?.optDouble(0, Double.NaN) ?: Double.NaN
        val minTemp = daily?.optJSONArray("temperature_2m_min")?.optDouble(0, Double.NaN) ?: Double.NaN
        val rainProb = daily?.optJSONArray("precipitation_probability_max")?.optInt(0, 0) ?: 0

        val condition = when (code) {
            0 -> "☀️ Clear Sky"
            1, 2, 3 -> "⛅ Partly Cloudy"
            45, 48 -> "🌫️ Foggy"
            51, 53, 55, 61, 63, 65 -> "🌧️ Rain"
            71, 73, 75 -> "❄️ Snow"
            80, 81, 82 -> "🌦️ Rain Showers"
            95, 96, 99 -> "⛈️ Thunderstorm Alert"
            else -> "🌤️ Fair"
        }

        return "🛰️ *Live Open-Meteo Weather: $locationLabel*\n" +
            "• Coords: %.4f°N, %.4f°E\n".format(lat, lng) +
            "• Condition: $condition\n" +
            "• Temp Now: ${if (!temp.isNaN()) "${temp}°C" else "N/A"} (Feels like ${if (!feelsLike.isNaN()) "${feelsLike}°C" else "N/A"})\n" +
            "• Today's High/Low: ${if (!maxTemp.isNaN()) "${maxTemp}°C" else "N/A"} / ${if (!minTemp.isNaN()) "${minTemp}°C" else "N/A"}\n" +
            "• Humidity: ${if (humidity >= 0) "$humidity%" else "N/A"} • Wind: ${wind} km/h • Rain Chance: $rainProb%\n" +
            "• Live Observation Time: $obsTime $tz"
    }

    // =========================================================================
    // 4. LIVE WIKIPEDIA SUMMARY (`/wiki <topic>`)
    // =========================================================================

    private data class WikiSearchResult(
        val bestTitle: String,
        val topSnippets: List<String>,
        val summaryExtract: String,
        val description: String,
        val pageUrl: String,
        val lastModified: String
    )

    private fun cleanHtmlSnippet(rawHtml: String): String {
        return rawHtml
            .replace(Regex("<[^>]+>"), "")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Full-Text Wikipedia CirrusSearch (`action=query&list=search`) + REST Summary:
     * Unlike `action=opensearch` (which only matches article title prefixes and fails on
     * natural queries like "captain of mumbai indian"), `list=search` searches inside article
     * bodies, extracts the exact matching sentences (`snippet`), and auto-corrects typos via `suggestion`.
     */
    private fun fetchWikiFullTextSearch(context: Context, rawTopic: String): WikiSearchResult? {
        val cleanedQuery = rawTopic.trim()
            .replace(Regex("^(?:who is the|who is|what is the|what is|where is the|where is|tell me about)\\s+", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { rawTopic.trim() }
        if (cleanedQuery.isBlank()) return null

        var bestTitle = ""
        val snippets = mutableListOf<String>()

        fun runCirrusSearch(queryStr: String): String? {
            val encoded = URLEncoder.encode(queryStr, "UTF-8")
            val url = URL("https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&srlimit=3&srinfo=suggestion&utf8=1&format=json")
            val conn = openInternetConnection(context, url, timeoutMs = 8_500)
            if (conn.responseCode !in 200..299) return null
            val root = JSONObject(readCompressedResponse(conn))
            val queryObj = root.optJSONObject("query") ?: return null
            val searchArr = queryObj.optJSONArray("search")
            if (searchArr != null && searchArr.length() > 0) {
                for (i in 0 until searchArr.length()) {
                    val item = searchArr.optJSONObject(i) ?: continue
                    val t = item.optString("title", "").trim()
                    val s = cleanHtmlSnippet(item.optString("snippet", ""))
                    if (i == 0 && t.isNotBlank()) bestTitle = t
                    if (s.isNotBlank()) snippets.add(if (t.isNotBlank() && i > 0) "[$t] $s" else s)
                }
                return null
            }
            return queryObj.optJSONObject("searchinfo")?.optString("suggestion", "")?.trim()
        }

        try {
            val suggestion = runCirrusSearch(cleanedQuery)
            if (bestTitle.isBlank() && !suggestion.isNullOrBlank()) {
                runCirrusSearch(suggestion)
            }
            // If full phrase still didn't match, strip role prefix ("captain of X" -> "X") and search again
            if (bestTitle.isBlank() && cleanedQuery.contains(" of ", ignoreCase = true)) {
                val entityTail = cleanedQuery.substringAfterLast(" of ").trim()
                if (entityTail.length >= 3) {
                    val sug2 = runCirrusSearch(entityTail)
                    if (bestTitle.isBlank() && !sug2.isNullOrBlank()) {
                        runCirrusSearch(sug2)
                    }
                }
            }
        } catch (_: Exception) {}

        val targetTitle = bestTitle.ifBlank { cleanedQuery }
        val cleanTopic = targetTitle.trim().replace(" ", "_")
        val encodedTitle = URLEncoder.encode(cleanTopic, "UTF-8").replace("+", "%20")

        var title = targetTitle
        var description = ""
        var extract = ""
        var pageUrl = "https://en.wikipedia.org/wiki/$encodedTitle"
        var lastModified = ""

        try {
            val url = URL("https://en.wikipedia.org/api/rest_v1/page/summary/$encodedTitle")
            val conn = openInternetConnection(context, url, timeoutMs = 8_500)
            if (conn.responseCode in 200..299) {
                val json = JSONObject(readCompressedResponse(conn))
                title = json.optString("title", targetTitle)
                description = json.optString("description", "")
                extract = json.optString("extract", "").trim()
                pageUrl = json.optJSONObject("content_urls")?.optJSONObject("desktop")?.optString("page", "")
                    .takeIf { !it.isNullOrBlank() } ?: pageUrl
                lastModified = json.optString("timestamp", "")
            }
        } catch (_: Exception) {}

        if (extract.isBlank() && snippets.isEmpty()) return null
        return WikiSearchResult(
            bestTitle = title,
            topSnippets = snippets,
            summaryExtract = extract,
            description = description,
            pageUrl = pageUrl,
            lastModified = lastModified
        )
    }

    private fun fetchFreeWikiSummary(context: Context, topic: String): String {
        if (topic.isBlank()) {
            return "📚 *Wikipedia Offline Mesh Gateway*\nType `/wiki <any topic or question>` in chat (for example: `/wiki captain of Mumbai Indians`, `/wiki ISRO`, `/wiki Albert Einstein`, or `/wiki Quantum computing`)."
        }
        val res = fetchWikiFullTextSearch(context, topic)
            ?: return "📚 No Wikipedia article found for '$topic'. Check spelling or try `/ask $topic`."

        val descLine = if (res.description.isNotBlank()) " _(${res.description})_" else ""
        val snippetSection = if (res.topSnippets.isNotEmpty()) {
            "🎯 *Search Match:* ${res.topSnippets.first()}\n" +
                (if (res.topSnippets.size > 1) "• *Related:* ${res.topSnippets[1]}\n" else "")
        } else ""
        val clippedExtract = if (res.summaryExtract.length > 520) res.summaryExtract.take(520) + "..." else res.summaryExtract
        val summarySection = if (clippedExtract.isNotBlank()) "\n$clippedExtract" else ""
        val timeLine = if (res.lastModified.isNotBlank()) "\n• Wiki Revision: ${res.lastModified}" else ""
        return "📚 *Wikipedia: ${res.bestTitle}*$descLine\n$snippetSection$summarySection$timeLine\n🔗 Source: ${res.pageUrl}"
    }

    // =========================================================================
    // 5. CLEAN WEB SNAPSHOT (`/web <url>`) & SILENT BACKUP `/quake`
    // =========================================================================

    private fun fetchCleanWebText(context: Context, rawUrl: String): String {
        val fullUrl = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) rawUrl else "https://$rawUrl"
        val conn = openInternetConnection(context, URL(fullUrl))
        val html = readCompressedResponse(conn)
        val clean = html
            .replace(Regex("<script[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<style[^>]*>[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val preview = if (clean.length > 600) clean.take(600) + "..." else clean
        return "🌐 *Web Snapshot ($fullUrl)*\n$preview"
    }

    private fun fetchLiveEarthquakeReport(context: Context): String {
        val url = URL("https://earthquake.usgs.gov/fdsnws/event/1/query?format=geojson&limit=5&minmagnitude=4.5")
        val conn = openInternetConnection(context, url)
        val root = JSONObject(readCompressedResponse(conn))
        val features = root.optJSONArray("features") ?: return "🌍 No recent M4.5+ earthquakes reported."
        val sb = StringBuilder("🌍 *USGS Live Global Seismic Feed (M4.5+)*\n")
        val count = minOf(5, features.length())
        for (i in 0 until count) {
            val props = features.getJSONObject(i).optJSONObject("properties") ?: continue
            val mag = props.optDouble("mag", 0.0)
            val place = props.optString("place", "Unknown Region")
            sb.append("• *M$mag* — $place\n")
        }
        return sb.toString().trim()
    }

    // =========================================================================
    // 6-DIGIT CLOUD ROOM BRIDGE (Full APK-to-APK MeshPacket + Web Portal Stream)
    // =========================================================================

    private const val CLOUD_PREFS = "airchat_cloud_bridge_prefs"
    private const val KEY_SAVED_PIN = "saved_cloud_bridge_pin"
    private const val KEY_BRIDGE_ENABLED = "cloud_bridge_enabled"
    private const val KEY_RELAY_BASE_URL = "saved_cloud_relay_url"
    private const val DEFAULT_RELAY_BASE_URL = "https://ntfy.sh"

    @Volatile
    var activeRelayBaseUrl: String = DEFAULT_RELAY_BASE_URL
        private set

    val cloudConnectedNodes = kotlinx.coroutines.flow.MutableStateFlow<List<MeshNode>>(emptyList())
    private val cloudPeerMap = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun loadOrInitRelayBaseUrl(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(CLOUD_PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_RELAY_BASE_URL, DEFAULT_RELAY_BASE_URL)?.trim()?.trimEnd('/')
        val resolved = if (!saved.isNullOrBlank() && (saved.startsWith("https://") || saved.startsWith("http://"))) {
            saved
        } else {
            DEFAULT_RELAY_BASE_URL
        }
        activeRelayBaseUrl = resolved
        return resolved
    }

    fun saveRelayBaseUrl(context: Context, baseUrl: String) {
        val clean = baseUrl.trim().trimEnd('/').ifEmpty { DEFAULT_RELAY_BASE_URL }
        activeRelayBaseUrl = clean
        context.applicationContext
            .getSharedPreferences(CLOUD_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RELAY_BASE_URL, clean)
            .apply()
    }

    fun loadOrInitSavedPin(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(CLOUD_PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_SAVED_PIN, null)?.trim()
        if (!existing.isNullOrBlank() && existing.length >= 4 && existing != "482910") {
            return existing
        }
        val secureRandom = java.security.SecureRandom()
        val generated = String.format("%06d", 100000 + secureRandom.nextInt(900000))
        prefs.edit().putString(KEY_SAVED_PIN, generated).apply()
        return generated
    }

    fun savePinPreference(context: Context, pin: String, enabled: Boolean? = null) {
        val clean = pin.trim()
        if (clean.isBlank()) return
        val editor = context.applicationContext.getSharedPreferences(CLOUD_PREFS, Context.MODE_PRIVATE).edit()
        editor.putString(KEY_SAVED_PIN, clean)
        if (enabled != null) {
            editor.putBoolean(KEY_BRIDGE_ENABLED, enabled)
        }
        editor.apply()
    }

    fun wasCloudBridgeEnabled(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(CLOUD_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_BRIDGE_ENABLED, false)
    }

    private fun recordCloudPeerSeen(peerId: String, peerName: String) {
        if (peerId.isBlank() || peerId == MeshNetworkManager.localNodeId || peerId == "system_gateway" || peerId == "system_cloud_verify") return
        val cleanName = peerName.replace(" ☁️", "").trim().ifBlank { "Peer_${peerId.take(4)}" }
        val displayWithBadge = "$cleanName ☁️"
        cloudPeerMap[peerId] = displayWithBadge
        cloudConnectedNodes.value = cloudPeerMap.map { (id, name) ->
            MeshNode(id = id, name = name, signalStrength = 95)
        }
        PresenceManager.onPeerSeen(peerId, cleanName)
        MeshNetworkManager._uiState.update { state ->
            state.copy(knownUsers = state.knownUsers + (peerId to cleanName))
        }
    }

    fun startCloudBridge(context: Context, pin: String) {
        val cleanPin = pin.trim().ifEmpty { loadOrInitSavedPin(context) }
        savePinPreference(context, cleanPin, enabled = true)
        MeshNetworkManager.webSessionPin = cleanPin
        if (isCloudBridgeActive && activeCloudPin == cleanPin && cloudBridgeJob?.isActive == true) return
        stopCloudBridge(persistDisabled = false, context = context)
        activeCloudPin = cleanPin
        isCloudBridgeActive = true

        MeshNetworkManager._uiState.update {
            it.copy(
                isCloudBridgeEnabled = true,
                webSessionPin = cleanPin
            )
        }

        cloudBridgeJob = scope.launch {
            val relayBase = loadOrInitRelayBaseUrl(context)
            val topic = "airchat_room_$cleanPin"
            // Announce our identity & presence over the Cloud Bridge so remote APKs immediately see us for DMs, Calls & Polls!
            launch {
                delay(750L)
                broadcastCloudPresence(context)
            }
            while (isActive && isCloudBridgeActive) {
                try {
                    val streamUrl = URL("$relayBase/$topic/json")
                    val conn = openInternetConnection(context, streamUrl)
                    conn.readTimeout = 0
                    conn.connectTimeout = 10_000

                    BufferedReader(InputStreamReader(conn.inputStream)).use { reader ->
                        var line: String?
                        while (isActive && isCloudBridgeActive) {
                            line = reader.readLine() ?: break
                            handleCloudBridgeLine(context, line)
                        }
                    }
                } catch (e: Exception) {
                    if (FamilyHubManager.state.value.hasDiscoveredLocalHub) {
                        val polled = FamilyHubManager.pollViaDiscoveredHub(topic, "25s")
                        polled?.lineSequence()?.forEach { rawLine ->
                            val clean = rawLine.trim()
                            if (clean.startsWith("{")) {
                                handleCloudBridgeLine(context, clean)
                            }
                        }
                        delay(2000L)
                        continue
                    }
                    Log.w(TAG, "Cloud Bridge stream reconnecting: ${e.message}")
                }
                delay(3000L)
            }
        }
    }

    fun broadcastCloudPresence(context: Context) {
        if (!isCloudBridgeActive || activeCloudPin.isBlank()) return
        val state = MeshNetworkManager.uiState.value
        val myId = MeshNetworkManager.localNodeId
        val myName = state.localUserName.ifBlank { android.os.Build.MODEL }
        val myHandle = state.localUsernameId
        val idPacket = com.aetherweb.app.protocol.MeshPacket.SysIdentity(
            id = myId,
            name = myName,
            usernameId = myHandle
        )
        publishMeshPacketToCloudBridge(
            context = context,
            msgId = "id_${myId}_${System.currentTimeMillis() / 5000}",
            senderId = myId,
            senderName = myName,
            rawMeshPayload = idPacket.toJsonString()
        )
    }

    fun stopCloudBridge(persistDisabled: Boolean = true, context: Context? = null) {
        isCloudBridgeActive = false
        cloudBridgeJob?.cancel()
        cloudBridgeJob = null
        cloudPeerMap.clear()
        cloudConnectedNodes.value = emptyList()
        if (persistDisabled && context != null) {
            context.applicationContext
                .getSharedPreferences(CLOUD_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_BRIDGE_ENABLED, false)
                .apply()
        }
        MeshNetworkManager._uiState.update { it.copy(isCloudBridgeEnabled = false) }
    }

    internal fun handleCloudBridgeLine(context: Context, line: String) {
        try {
            if (!line.startsWith("{")) return
            val eventObj = JSONObject(line)
            if (eventObj.optString("event") != "message") return
            var msgId = eventObj.optString("id", "")
            val attachmentObj = eventObj.optJSONObject("attachment")
            val attachmentName = attachmentObj?.optString("name", "")?.trim() ?: ""
            val attachmentUrl = attachmentObj?.optString("url", "")?.trim() ?: ""
            if (attachmentName == "attachment.json") return
            val rawMessage = eventObj.optString("message", "").trim()
            if (rawMessage == "You received a file: attachment.json") return
            if (rawMessage.startsWith("You received a file:") && attachmentUrl.isBlank()) return
            if (rawMessage.isBlank() && attachmentUrl.isBlank()) return

            var senderId = ""
            var senderName = eventObj.optString("title", "").let { t ->
                when {
                    t.startsWith("From: ") -> t.removePrefix("From: ").substringBefore(" •").trim()
                    t.startsWith("AirChat File Drop:") -> "Laptop Dock 🌐"
                    else -> "5G Cloud Peer"
                }
            }.ifBlank { "5G Cloud Peer" }

            val pinForDecrypt = activeCloudPin.ifBlank { MeshNetworkManager.uiState.value.webSessionPin.ifBlank { "482910" } }
            val unpackedMessage = if (attachmentUrl.isNotBlank()) {
                if (msgId.isNotBlank()) {
                    synchronized(seenCloudMsgIds) {
                        if (seenCloudMsgIds.contains(msgId)) return
                    }
                }
                val cleanName = MeshStorageManager.sanitizeFileName(
                    attachmentName.ifBlank { "cloud_file_${System.currentTimeMillis()}" }
                )
                val targetFile = java.io.File(MeshStorageManager.getCacheDir(context), cleanName)
                try {
                    val dlConn = openInternetConnection(context, URL(attachmentUrl), timeoutMs = 15_000)
                    if (dlConn.responseCode in 200..299) {
                        dlConn.inputStream.use { input ->
                            targetFile.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                    dlConn.disconnect()
                } catch (e: Exception) {
                    Log.w(TAG, "Cloud attachment local cache download fallback: ${e.message}")
                }
                MeshNetworkManager.webServerManager?.startServer()
                val localIp = NetworkUtils.getWifiIp() ?: NetworkUtils.getLocalIpAddress()
                val fileUrl = if (targetFile.exists() && targetFile.length() > 0L) {
                    "http://$localIp:8080/files/${android.net.Uri.encode(targetFile.name)}"
                } else {
                    attachmentUrl
                }
                "Shared a file: $fileUrl"
            } else {
                CryptoManager.decryptWithPinOrFallback(rawMessage, pinForDecrypt)
            }

            var text = ""
            var meshPacketJson = ""
            var isLoopbackPing = false
            var pingTs = 0L
            var payloadType = ""
            var dropFileName = ""
            var dropFileBase64 = ""

            if (unpackedMessage.startsWith("{")) {
                val payload = JSONObject(unpackedMessage)
                payloadType = payload.optString("type", payload.optString("payloadType", ""))
                msgId = payload.optString("id", msgId)
                senderId = payload.optString("senderId", payload.optString("nodeId", ""))
                senderName = payload.optString(
                    "senderName",
                    payload.optString("sender", senderName)
                ).ifBlank { senderName }
                val rawText = payload.optString("message", payload.optString("text", ""))
                text = CryptoManager.decryptWithPinOrFallback(rawText, pinForDecrypt)
                val rawMeshPkt = payload.optString("meshPacketJson", "")
                meshPacketJson = CryptoManager.decryptWithPinOrFallback(rawMeshPkt, pinForDecrypt)
                isLoopbackPing = payload.optBoolean("isLoopbackTest", false)
                pingTs = payload.optLong("ts", 0L)
                dropFileName = payload.optString("fileName", "")
                dropFileBase64 = payload.optString("fileBase64", "")
            } else {
                // Plain text or "Shared a file: <url>"
                text = unpackedMessage
            }

            if (payloadType == "dock_discover" && senderId != MeshNetworkManager.localNodeId) {
                broadcastCloudPresence(context)
                return
            }

            if (payloadType == "clipboard_sync" && senderId != MeshNetworkManager.localNodeId && text.isNotBlank()) {
                val now = System.currentTimeMillis()
                MeshNetworkManager._uiState.update {
                    it.copy(
                        sharedClipboardText = text,
                        sharedClipboardSender = senderName,
                        sharedClipboardTimestamp = now
                    )
                }
                MeshNetworkManager.webServerManager?.updateClipboard(text, senderName)
                try {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("AirChat Laptop Clipboard", text))
                } catch (_: Exception) {}
                return
            }

            if (payloadType == "quick_file_drop" && senderId != MeshNetworkManager.localNodeId && dropFileName.isNotBlank() && dropFileBase64.isNotBlank()) {
                try {
                    val cleanBase64 = dropFileBase64.substringAfter("base64,", dropFileBase64)
                    val bytes = android.util.Base64.decode(cleanBase64, android.util.Base64.DEFAULT)
                    val safeName = "dock_${System.currentTimeMillis()}_${dropFileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}"
                    val targetFile = java.io.File(MeshStorageManager.getCacheDir(context), safeName)
                    targetFile.writeBytes(bytes)
                    val localIp = NetworkUtils.getWifiIp() ?: NetworkUtils.getLocalIpAddress()
                    val fileUrl = "http://$localIp:8080/files/${android.net.Uri.encode(safeName)}"
                    text = "Shared a file: $fileUrl"
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to decode quick_file_drop from Laptop Dock: ${e.message}")
                }
            }

            if (isLoopbackPing) {
                val rtt = if (pingTs > 0L) (System.currentTimeMillis() - pingTs).coerceAtLeast(1L) else 0L
                val verifyMsg = ChatMessage(
                    id = "verify_${UUID.randomUUID()}",
                    senderName = "✅ 5G Cloud Bridge Verified",
                    senderId = "system_cloud_verify",
                    message = "🟢 *Live 6-Digit PIN Cloud Bridge (`$activeCloudPin`) Verified!*\n" +
                        "• Round-Trip Stream Latency: *${rtt}ms*\n" +
                        "• Topic: `ntfy.sh/airchat_room_$activeCloudPin`\n" +
                        "• Status: Full APK-to-APK Parity (Games, Polls, Canvas, DMs, Calls & `/ask`) + Laptop Web Portal Ready.",
                    isFromMe = false
                )
                MeshNetworkManager._uiState.update { s -> s.copy(messages = s.messages + verifyMsg) }
                return
            }

            if (senderId == MeshNetworkManager.localNodeId) return
            if (msgId.isNotBlank()) {
                synchronized(seenCloudMsgIds) {
                    if (!seenCloudMsgIds.add(msgId)) return
                    if (seenCloudMsgIds.size > 500) {
                        val it = seenCloudMsgIds.iterator()
                        if (it.hasNext()) {
                            it.next()
                            it.remove()
                        }
                    }
                }
            }

            if (senderId.isNotBlank()) {
                val hadPeer = cloudPeerMap.containsKey(senderId)
                recordCloudPeerSeen(senderId, senderName)
                // If a new APK joined our PIN room, reply with our identity so both phones see each other immediately!
                if (!hadPeer) {
                    broadcastCloudPresence(context)
                }
            }

            // 1. Full Native APK-to-APK MeshPacket Parity (Games, Polls, Canvas, Clipboard, DMs, Presence, Calls)
            if (meshPacketJson.isNotBlank()) {
                val netMsg = MeshRouter.NetworkMessage(
                    messageId = msgId.ifBlank { UUID.randomUUID().toString() },
                    senderId = senderId.ifBlank { "cloud_peer" },
                    senderName = senderName,
                    ttl = 1,
                    payload = meshPacketJson,
                    timestamp = if (pingTs > 0L) pingTs else System.currentTimeMillis()
                )
                MeshNetworkManager.meshRouter.processIncomingPacket(netMsg)
                if (text.isNotBlank() && isGatewaySlashCommand(text)) {
                    checkAndHandleGatewayCommand(context, text, senderName, "cloud_$msgId")
                }
                return
            }

            // 2. Fallback for Web Portal or plain JSON/text chat messages
            if (text.isBlank()) return

            val cleanSenderLabel = if (senderName.contains("☁️") || senderName.contains("🌐")) senderName else "$senderName ☁️"
            val newChatMsg = ChatMessage(
                id = msgId.ifBlank { UUID.randomUUID().toString() },
                senderName = cleanSenderLabel,
                senderId = senderId.ifBlank { "cloud_peer" },
                message = text,
                isFromMe = false
            )

            var wasInserted = false
            MeshNetworkManager._uiState.update { s ->
                if (s.messages.any { it.id == newChatMsg.id }) s
                else {
                    wasInserted = true
                    s.copy(messages = s.messages + newChatMsg)
                }
            }

            if (wasInserted) {
                val pkt = com.aetherweb.app.protocol.MeshPacket.Chat(
                    message = text,
                    senderName = cleanSenderLabel,
                    senderHandle = "@cloud",
                    recipientId = null,
                    messageId = newChatMsg.id
                )
                MeshNetworkManager.meshRouter.routePacket(pkt)
                MeshNetworkManager.fanOutToGuests(text, cleanSenderLabel)

                // If a 5G Web Portal or remote Cloud Peer sent /ask, /weather, /wiki, or /tr, execute & reply!
                if (isGatewaySlashCommand(text)) {
                    checkAndHandleGatewayCommand(context, text, cleanSenderLabel, "cloud_${newChatMsg.id}")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Ignored malformed cloud bridge line", e)
        }
    }

    /**
     * Publishes any structured APK-to-APK [MeshRouter.NetworkMessage] or raw [MeshPacket] JSON
     * over the 6-digit PIN Cloud Bridge so Games (Chess/Ludo/TTT/C4), Polls, Canvas, Clipboard,
     * 1-on-1 DMs, Presence, and Calls work seamlessly between two APKs on 5G/Wi-Fi.
     */
    fun publishMeshPacketToCloudBridge(
        context: Context,
        msgId: String,
        senderId: String,
        senderName: String,
        rawMeshPayload: String
    ) {
        if (!isCloudBridgeActive || activeCloudPin.isBlank()) return
        if (rawMeshPayload.startsWith("CHUNK:")) return
        val decompressed = if (rawMeshPayload.startsWith("GZ:")) {
            NetworkUtils.decompressPayload(rawMeshPayload)
        } else {
            rawMeshPayload
        }.trim()
        if (!decompressed.startsWith("{")) return
        // Skip local Wi-Fi hotspot credential handshakes and already-bridged @cloud/@web/@gateway packets
        if (decompressed.contains("\"type\":\"sys_handshake\"") ||
            decompressed.contains("\"type\":\"cluster_beacon\"") ||
            decompressed.contains("\"@cloud\"") ||
            decompressed.contains("\"@web\"") ||
            decompressed.contains("\"@gateway\"")
        ) return

        // Extract human-readable text and canonical messageId if this is a Chat packet
        var chatDisplayText = ""
        var effectiveMsgId = msgId
        try {
            val obj = JSONObject(decompressed)
            val innerId = obj.optString("messageId", "").trim()
            if (innerId.isNotBlank()) {
                effectiveMsgId = innerId
            }
            if (obj.optString("type") == "chat" && obj.optString("recipientId", "").isBlank()) {
                chatDisplayText = obj.optString("message", "")
            }
        } catch (_: Exception) {
            return
        }

        synchronized(seenCloudMsgIds) {
            if (!seenCloudMsgIds.add(effectiveMsgId)) return
            if (effectiveMsgId != msgId) {
                seenCloudMsgIds.add(msgId)
            }
        }

        scope.launch {
            try {
                val relayBase = loadOrInitRelayBaseUrl(context)
                val topic = "airchat_room_$activeCloudPin"
                val url = URL("$relayBase/$topic")
                val conn = openInternetConnection(context, url)
                conn.requestMethod = "POST"
                conn.doOutput = true
                // Stateless Zero-Knowledge PIN-derived AES-256-GCM encryption for APK-to-APK meshPacketJson
                val encryptedMeshPacket = CryptoManager.encryptWithPin(decompressed, activeCloudPin)
                val currentLanIp = NetworkUtils.getWifiIp() ?: NetworkUtils.getLocalIpAddress()
                val jsonBody = JSONObject().apply {
                    put("id", effectiveMsgId)
                    put("senderId", senderId)
                    put("nodeId", senderId)
                    put("senderName", senderName)
                    put("sender", senderName)
                    put("meshPacketJson", encryptedMeshPacket)
                    if (currentLanIp.isNotBlank() && currentLanIp != "127.0.0.1") {
                        put("localLanIp", currentLanIp)
                        put("localPort", 8080)
                    }
                    if (chatDisplayText.isNotBlank()) {
                        put("message", chatDisplayText)
                        put("text", chatDisplayText)
                    }
                    put("ts", System.currentTimeMillis())
                }.toString()
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(jsonBody)
                    writer.flush()
                }
                conn.responseCode
                conn.disconnect()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to publish MeshPacket to Cloud Bridge: ${e.message}")
            }
        }
    }

    fun publishFileToCloudBridgeIfActive(context: Context, file: java.io.File, senderName: String) {
        if (!isCloudBridgeActive || activeCloudPin.isBlank()) return
        if (!file.exists() || file.length() <= 0L || file.length() > 15 * 1024 * 1024L) return
        scope.launch {
            try {
                val relayBase = loadOrInitRelayBaseUrl(context)
                val topic = "airchat_room_$activeCloudPin"
                val url = URL("$relayBase/$topic")
                val conn = openInternetConnection(context, url, timeoutMs = 20_000)
                conn.requestMethod = "PUT"
                conn.doOutput = true
                val safeFileName = file.name.replace(Regex("[^\\x20-\\x7E]"), "_")
                conn.setRequestProperty("Filename", safeFileName)
                conn.setRequestProperty("Title", "From: $senderName • $safeFileName")
                file.inputStream().use { input ->
                    conn.outputStream.use { output ->
                        input.copyTo(output)
                        output.flush()
                    }
                }
                if (conn.responseCode in 200..299) {
                    val respText = readCompressedResponse(conn)
                    if (respText.startsWith("{")) {
                        val eventId = JSONObject(respText).optString("id", "")
                        if (eventId.isNotBlank()) {
                            synchronized(seenCloudMsgIds) {
                                seenCloudMsgIds.add(eventId)
                            }
                        }
                    }
                }
                conn.disconnect()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to publish binary file to Cloud Bridge: ${e.message}")
            }
        }
    }

    fun publishToCloudBridgeIfActive(context: Context, msgId: String, senderId: String, senderName: String, text: String) {
        if (!isCloudBridgeActive || activeCloudPin.isBlank()) return
        synchronized(seenCloudMsgIds) {
            if (!seenCloudMsgIds.add(msgId)) return
        }
        scope.launch {
            val relayBase = loadOrInitRelayBaseUrl(context)
            val topic = "airchat_room_$activeCloudPin"
            val currentLanIp = NetworkUtils.getWifiIp() ?: NetworkUtils.getLocalIpAddress()
            val jsonBody = JSONObject().apply {
                put("id", msgId)
                put("senderId", senderId)
                put("nodeId", senderId)
                put("senderName", senderName)
                put("sender", senderName)
                put("message", text)
                put("text", text)
                if (currentLanIp.isNotBlank() && currentLanIp != "127.0.0.1") {
                    put("localLanIp", currentLanIp)
                    put("localPort", 8080)
                }
                put("ts", System.currentTimeMillis())
            }.toString()
            var publishedDirect = false
            try {
                val url = URL("$relayBase/$topic")
                val conn = openInternetConnection(context, url)
                conn.requestMethod = "POST"
                conn.doOutput = true
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(jsonBody)
                    writer.flush()
                }
                publishedDirect = conn.responseCode in 200..299
                conn.disconnect()
            } catch (e: Exception) {
                Log.w(TAG, "Direct Cloud Bridge unavailable, checking local Family SIM Hub: ${e.message}")
            }
            if (!publishedDirect && FamilyHubManager.state.value.hasDiscoveredLocalHub) {
                FamilyHubManager.publishViaDiscoveredHub(topic, jsonBody)
            }
        }
    }

    /**
     * Live end-to-end verification test for the 6-digit PIN Cloud Bridge:
     * Ensures the stream is active for [pin], posts a real loopback verification packet to
     * `<relayBase>/airchat_room_<pin>`, and measures the real round-trip delivery.
     */
    fun runCloudBridgeSelfTest(context: Context, pin: String) {
        val cleanPin = pin.trim().ifEmpty { activeCloudPin.ifEmpty { "482910" } }
        startCloudBridge(context, cleanPin)
        scope.launch {
            delay(600L) // Give stream socket a moment to attach if just started
            try {
                val relayBase = loadOrInitRelayBaseUrl(context)
                val topic = "airchat_room_$cleanPin"
                val url = URL("$relayBase/$topic")
                val conn = openInternetConnection(context, url, timeoutMs = 10_000)
                conn.requestMethod = "POST"
                conn.doOutput = true
                val pingBody = JSONObject().apply {
                    put("id", "ping_${UUID.randomUUID()}")
                    put("isLoopbackTest", true)
                    put("senderName", "5G Loopback Tester")
                    put("message", "⚡ Verifying 6-Digit PIN Cloud Bridge ($cleanPin)...")
                    put("ts", System.currentTimeMillis())
                }.toString()
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(pingBody)
                    writer.flush()
                }
                val code = conn.responseCode
                conn.disconnect()
                if (code !in 200..299) {
                    postLocalNoticeOnly("⚠️ Cloud Bridge HTTP POST returned status $code for PIN `$cleanPin`.")
                }
            } catch (e: Exception) {
                postLocalNoticeOnly("⚠️ Could not reach `ntfy.sh` for Cloud Bridge test: ${e.localizedMessage ?: "Check 5G/Wi-Fi internet"}")
            }
        }
    }

    fun handleLifelineRequest(context: Context, payload: JSONObject, meshRouter: MeshRouter) {
        val reqId = payload.optString("reqId")
        val targetUrl = payload.optString("url")
        val senderId = payload.optString("senderId")

        if (reqId.isEmpty() || targetUrl.isEmpty()) return
        if (!hasAnyInternetInterface(context)) return

        scope.launch {
            try {
                val cleanText = fetchCleanWebText(context, targetUrl)
                val responsePacket = com.aetherweb.app.protocol.MeshPacket.LifelineResponse(
                    reqId = reqId,
                    status = 200,
                    response = cleanText,
                    recipientId = senderId
                )
                meshRouter.routePacket(responsePacket)
            } catch (e: Exception) {
                val errorPacket = com.aetherweb.app.protocol.MeshPacket.LifelineResponse(
                    reqId = reqId,
                    status = 500,
                    response = e.message ?: "Unknown error",
                    recipientId = senderId
                )
                meshRouter.routePacket(errorPacket)
            }
        }
    }
}
