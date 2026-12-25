package com.aetherweb.app

import io.ktor.utils.io.*

import kotlinx.coroutines.isActive

import kotlinx.coroutines.Dispatchers

import kotlinx.coroutines.withContext

import io.ktor.server.request.receiveMultipart

import io.ktor.server.request.*

import android.content.Context

import android.util.Log

import io.ktor.http.*

import io.ktor.server.application.*
import io.ktor.server.plugins.origin

import io.ktor.server.engine.*

import io.ktor.server.netty.*

import io.ktor.server.response.*

import io.ktor.server.routing.*

import io.ktor.server.request.*

import io.ktor.http.content.*

import io.ktor.server.websocket.*

import io.ktor.websocket.*

import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.withPermit

import kotlinx.coroutines.flow.*

import kotlinx.coroutines.withTimeoutOrNull

import kotlinx.coroutines.TimeoutCancellationException

import kotlinx.coroutines.sync.Mutex

import kotlinx.coroutines.sync.withLock

import java.io.File

import java.util.Collections

class WebServerManager(
    private val context: Context, 
    private val onClientConnected: (String) -> Unit = {},
    private val isApproved: (String) -> Boolean = { true },
    private val getChatHistory: () -> List<Pair<String, String>> = { emptyList() },
    private val onMessageReceived: (String, String) -> Unit,
    // Voice Room Phase 1: profile enrichment + voice-join requests from web guests.
    private val onProfileUpdated: (SpectatorRequest) -> Unit = {},
    private val onVoiceJoinRequested: (SpectatorRequest) -> Unit = {},
    // Voice Room Phase 3: voice-approval gate for the /ws-voice SFU.
    private val isVoiceApproved: (String) -> Boolean = { false },
    private val isRoomFullOrSealed: (String) -> Boolean = { false },
    private val isKicked: (String) -> Boolean = { false }
) {
    private var server: io.ktor.server.engine.EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>? = null
    private val pinRateLimiter = com.aetherweb.app.hybrid.PinRateLimiter(maxAttempts = 6, windowMs = 60_000L)

    data class WebMessage(val id: Int, val sender: String, val message: String, val isHistory: Boolean)
    private var messageCounter = 0
    private val newMessagesFlow = MutableSharedFlow<WebMessage>(extraBufferCapacity = 100)

    private val _httpsReady = kotlinx.coroutines.flow.MutableStateFlow(false)
    val httpsReady: kotlinx.coroutines.flow.StateFlow<Boolean> = _httpsReady

    private val _httpsError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val httpsError: kotlinx.coroutines.flow.StateFlow<String?> = _httpsError

    private var activeCertIp: String = ""
    private val activeWebSockets = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CopyOnWriteArraySet<io.ktor.server.websocket.WebSocketServerSession>>()

    private data class RtcPeerSession(
        val peerId: String,
        val name: String,
        val session: io.ktor.server.websocket.WebSocketServerSession
    )
    private val rtcRooms = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentHashMap<String, RtcPeerSession>>()

    fun hasActiveClients(): Boolean {
        return activeWebSockets.values.any { it.isNotEmpty() }
    }

    private val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun disconnectClient(ip: String) {
        val sessions = activeWebSockets.remove(ip)
        kickVoiceMember(ip)
        serverScope.launch {
            sessions?.forEach { wsSession ->
                try {
                    wsSession.close(io.ktor.websocket.CloseReason(io.ktor.websocket.CloseReason.Codes.VIOLATED_POLICY, "Kicked by host"))
                } catch (_: Exception) {}
            }
        }
    }

    private val downloadSemaphore = kotlinx.coroutines.sync.Semaphore(2)

    // ------------------------------------------------------------------
    // Voice Room Phase 3: host-side SFU (Selective Forwarding Unit).
    //
    // Binary audio frame format (all multi-byte fields little-endian):
    //   byte 0      : frame type (0x01 = PCM audio)
    //   byte 1      : senderId length N (0..255)
    //   bytes 2..N+1: senderId UTF-8
    //   rest        : PCM16 mono 16kHz audio payload (20ms = 640 bytes typical)
    //
    // Text frames are JSON control: {"type":"join"|"leave", ...} and the
    // server broadcasts {"type":"voice_state","members":[...]} (debounced).
    // WiFi-only by design — voice never touches BLE.
    // ------------------------------------------------------------------
    private data class VoiceSession(
        val ip: String,
        val senderId: String,
        var name: String,
        var emoji: String,
        var kind: String, // "host" | "member" | "temp"
        val session: io.ktor.server.websocket.WebSocketServerSession,
        @Volatile var lastFrameAt: Long = 0L,
        @Volatile var speaking: Boolean = false,
        @Volatile var micOn: Boolean = false
    )

    private val voiceSessions = java.util.concurrent.ConcurrentHashMap<String, VoiceSession>()
    private val voiceMutedIps = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val voiceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var lastVoiceStateBroadcast = 0L

    companion object {
        const val VOICE_FRAME_TYPE_AUDIO: Byte = 0x01
        const val VOICE_VAD_THRESHOLD = 600 // PCM RMS energy for "speaking"
        const val VOICE_STATE_DEBOUNCE_MS = 300L
        const val VOICE_SPEAKING_TIMEOUT_MS = 700L
        private const val PASSCODE_COOKIE = "airchat_passcode"
    }

    private fun activeRoomPasscode(): String = IntercomEngine.state.value.roomPasscode.trim()

    private fun isPasscodeAuthorized(call: ApplicationCall): Boolean {
        val required = activeRoomPasscode()
        if (required.isEmpty()) return true
        val provided = call.request.queryParameters["passcode"]?.trim()
            ?: call.request.queryParameters["pin"]?.trim()
            ?: call.request.headers["X-Room-Passcode"]?.trim()
            ?: call.request.cookies[PASSCODE_COOKIE]?.trim()
        return !provided.isNullOrEmpty() && provided == required
    }

    private fun buildPasscodeGateHtml(redirectPath: String = "/"): String {
        val safeRedirect = redirectPath.replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>AirChat · Private Room</title>
<style>
  body{margin:0;min-height:100vh;background:#0b141a;color:#eef3f6;font-family:system-ui,-apple-system,sans-serif;display:flex;align-items:center;justify-content:center;padding:20px;box-sizing:border-box;}
  .card{width:100%;max-width:340px;background:#131c21;border:1px solid #23333d;border-radius:18px;padding:22px;text-align:center;box-shadow:0 12px 32px rgba(0,0,0,0.45);}
  h2{margin:8px 0 6px;font-size:18px;}
  p{margin:0 0 14px;color:#8b9fa9;font-size:13px;line-height:1.45;}
  input{width:100%;box-sizing:border-box;padding:12px;border-radius:12px;border:1px solid #2a3942;background:#0b141a;color:#fff;font-size:15px;text-align:center;margin-bottom:10px;outline:none;}
  input:focus{border-color:#25d366;}
  button{width:100%;padding:12px;border-radius:12px;border:none;background:#25d366;color:#052010;font-weight:800;font-size:14px;cursor:pointer;}
  #err{color:#f87171;font-size:12px;margin-top:8px;min-height:16px;}
  .apk{display:inline-block;margin-top:12px;color:#7dd3fc;font-size:12px;text-decoration:none;font-weight:700;}
</style>
</head>
<body>
<div class="card">
  <div style="font-size:34px;">🔒</div>
  <h2>Private Room Locked</h2>
  <p>Enter the room passcode shown on the host phone to unlock chat, files, clipboard, and video.</p>
  <form id="f">
    <input id="p" type="password" placeholder="Room passcode" autocomplete="off" autofocus>
    <button type="submit">Unlock Room</button>
  </form>
  <div id="err"></div>
  <a class="apk" href="/download-apk" download="AirChat.apk">Need the Android app? Download APK offline</a>
</div>
<script>
document.getElementById('f').onsubmit = async (e) => {
  e.preventDefault();
  const code = document.getElementById('p').value.trim();
  const err = document.getElementById('err');
  err.textContent = '';
  try {
    const res = await fetch('/api/unlock', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ passcode: code })
    });
    const data = await res.json();
    if (data.ok) location.href = "$safeRedirect";
    else err.textContent = data.error || 'Incorrect passcode';
  } catch (_) {
    err.textContent = 'Could not reach host phone';
  }
};
</script>
</body>
</html>"""
    }

    /** Phase 4 hook: host mutes/unmutes a guest (server drops their frames). */
    fun setVoiceMemberMuted(ip: String, muted: Boolean) {
        if (muted) voiceMutedIps.add(ip) else voiceMutedIps.remove(ip)
        voiceScope.launch { broadcastVoiceState(force = true) }
    }

    /** Phase 4 hook: host kicks a guest from voice (their socket is closed). */
    fun kickVoiceMember(ip: String) {
        val doomed = voiceSessions.values.filter { it.ip == ip }
        voiceScope.launch {
            doomed.forEach { sess ->
                voiceSessions.remove(sess.senderId, sess)
                try {
                    sess.session.close(
                        io.ktor.websocket.CloseReason(
                            io.ktor.websocket.CloseReason.Codes.VIOLATED_POLICY, "Kicked by host"
                        )
                    )
                } catch (e: Exception) { /* already gone */ }
            }
            broadcastVoiceState(force = true)
        }
    }

    fun isVoiceMemberMuted(ip: String): Boolean = voiceMutedIps.contains(ip)

    /** Phase 4: host mutes by member id (dashboard key) instead of raw IP. */
    fun setVoiceMemberMutedById(senderId: String, muted: Boolean) {
        voiceSessions[senderId]?.let { setVoiceMemberMuted(it.ip, muted) }
    }

    /** Phase 4: host kicks by member id. */
    fun kickVoiceMemberById(senderId: String) {
        voiceSessions[senderId]?.let { kickVoiceMember(it.ip) }
    }

    private fun pcmRms(pcm: ByteArray): Int {
        if (pcm.size < 2) return 0
        var sum = 0L
        var n = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val s = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)
            sum += (s * s).toLong()
            n++
            i += 2
        }
        return if (n == 0) 0 else kotlin.math.sqrt(sum.toDouble() / n).toInt()
    }

    private suspend fun broadcastVoiceState(force: Boolean = false) {
        val now = System.currentTimeMillis()
        voiceSessions.values.forEach { sess ->
            if (sess.speaking && now - sess.lastFrameAt > VOICE_SPEAKING_TIMEOUT_MS) {
                sess.speaking = false
            }
        }
        if (!force && now - lastVoiceStateBroadcast < VOICE_STATE_DEBOUNCE_MS) return
        lastVoiceStateBroadcast = now
        val arr = org.json.JSONArray()
        voiceSessions.values.forEach { sess ->
            arr.put(org.json.JSONObject().apply {
                put("id", sess.senderId)
                put("name", sess.name)
                put("emoji", sess.emoji)
                put("kind", sess.kind)
                put("speaking", sess.speaking)
                put("micOn", sess.micOn)
                put("mutedByHost", voiceMutedIps.contains(sess.ip))
            })
        }
        val msg = org.json.JSONObject().apply {
            put("type", "voice_state")
            put("members", arr)
        }.toString()
        voiceSessions.values.forEach { sess ->
            try {
                sess.session.send(io.ktor.websocket.Frame.Text(msg))
            } catch (e: Exception) { /* drop dead sessions on next frame */ }
        }
    }

    var sharedClipboardText: String = ""
        private set
    var sharedClipboardSender: String = ""
        private set
    var sharedClipboardTimestamp: Long = 0L
        private set

    fun updateClipboard(text: String, sender: String) {
        sharedClipboardText = text
        sharedClipboardSender = sender
        sharedClipboardTimestamp = System.currentTimeMillis()
        val clipPacket = com.aetherweb.app.protocol.MeshPacket.ClipboardSync(
            text = text,
            sender = sender,
            timestamp = sharedClipboardTimestamp
        )
        broadcastMessage(clipPacket.toJsonString(), sender)
    }

    @Synchronized
    fun startServer(port: Int = 8080) {
        val currentCertIp = try {
            NetworkUtils.getHotspotIp()?.takeIf { it.isNotBlank() && it != "127.0.0.1" }
                ?: NetworkUtils.getWifiIp()?.takeIf { it.isNotBlank() && it != "127.0.0.1" }
                ?: NetworkUtils.getLocalIpAddress().takeIf { it.isNotBlank() && it != "127.0.0.1" }
                ?: ""
        } catch (_: Exception) { "" }

        if (server != null) {
            val certIpChanged = currentCertIp.isNotEmpty() && activeCertIp.isNotEmpty() && currentCertIp != activeCertIp
            val retryBrokenHttps = !_httpsReady.value
            if (!certIpChanged && !retryBrokenHttps) return
            Log.i("WebServer", "Restarting server (ipChanged=$certIpChanged, retryHttps=$retryBrokenHttps, $activeCertIp -> $currentCertIp)")
            stopServer()
        }
        DiagnosticLogger.log("WebServer", "Starting", "Starting web server on port $port & HTTPS :${PortalCertManager.HTTPS_PORT}", EventStatus.PENDING)
        
        try {
            System.setProperty("io.netty.noUnsafe", "true")
            System.setProperty("io.netty.transport.noNative", "true")
            // Plain HTTP on :8080 stays warning-free for Side-Rail chat, files, clipboard & APK seeding.
            // Self-signed HTTPS on :8443 unlocks browser camera/mic & WSS for local WebRTC audio/video calls.
            val httpPort = port
            val engineConnectors = mutableListOf<io.ktor.server.engine.EngineConnectorConfig>()
            engineConnectors += io.ktor.server.engine.EngineConnectorBuilder().apply {
                this.port = httpPort
                this.host = "0.0.0.0"
            }
            var httpsConnectorAdded = false
            try {
                val certIp = currentCertIp.ifBlank { "192.168.43.1" }
                val ks = PortalCertManager.getOrCreateKeyStore(certIp)
                activeCertIp = currentCertIp
                engineConnectors += io.ktor.server.engine.EngineSSLConnectorBuilder(
                    keyStore = ks,
                    keyAlias = PortalCertManager.KEY_ALIAS,
                    keyStorePassword = { PortalCertManager.keyStorePassword() },
                    privateKeyPassword = { PortalCertManager.keyStorePassword() }
                ).apply {
                    this.port = PortalCertManager.HTTPS_PORT
                    this.host = "0.0.0.0"
                }
                httpsConnectorAdded = true
                _httpsReady.value = true
                _httpsError.value = null
                android.util.Log.d("WebServer", "HTTPS audio/video connector enabled on port ${PortalCertManager.HTTPS_PORT} (cert IP: $certIp)")
            } catch (e: Exception) {
                _httpsReady.value = false
                _httpsError.value = e.message ?: e.javaClass.simpleName
                android.util.Log.e("WebServer", "HTTPS connector unavailable (video/audio over WSS disabled this session)", e)
                DiagnosticLogger.log("WebServer", "HTTPS Failed", _httpsError.value ?: "Unknown TLS error", EventStatus.ERROR)
            }
            if (!httpsConnectorAdded) {
                _httpsReady.value = false
            }
            server = serverScope.embeddedServer(Netty, *engineConnectors.toTypedArray()) {
                install(io.ktor.server.plugins.cors.routing.CORS) {
                    anyHost()
                    allowHeader(io.ktor.http.HttpHeaders.ContentType)
                    allowHeader(io.ktor.http.HttpHeaders.Authorization)
                    allowMethod(io.ktor.http.HttpMethod.Options)
                    allowMethod(io.ktor.http.HttpMethod.Put)
                    allowMethod(io.ktor.http.HttpMethod.Patch)
                    allowMethod(io.ktor.http.HttpMethod.Delete)
                }
                install(io.ktor.server.websocket.WebSockets) {
                    pingPeriod = kotlin.time.Duration.parse("15s")
                    timeout = kotlin.time.Duration.parse("30s")
                    maxFrameSize = Long.MAX_VALUE
                    masking = false
                }
                install(io.ktor.server.plugins.statuspages.StatusPages) {
                    exception<Throwable> { call, cause ->
                        call.respondText(text = "500: $cause", status = io.ktor.http.HttpStatusCode.InternalServerError)
                        DiagnosticLogger.log("WebServer", "StatusPages 500", cause.stackTraceToString().take(200), EventStatus.ERROR)
                    }
                }
                
                routing {
                    // Self-hosted zero-CDN Offline PWA shell routes
                    get("/manifest.webmanifest") {
                        call.response.header("Access-Control-Allow-Origin", "*")
                        call.response.header("Cache-Control", "public, max-age=86400")
                        call.respondText(
                            OfflinePwaAssets.buildManifestJson("AirChat"),
                            io.ktor.http.ContentType.parse("application/manifest+json")
                        )
                    }
                    get("/pwa-icon.svg") {
                        call.response.header("Access-Control-Allow-Origin", "*")
                        call.response.header("Cache-Control", "public, max-age=604800")
                        call.respondText(
                            OfflinePwaAssets.buildIconSvg(),
                            io.ktor.http.ContentType.parse("image/svg+xml")
                        )
                    }
                    get("/sw.js") {
                        call.response.header("Cache-Control", "no-cache, no-store, must-revalidate")
                        call.response.header("Service-Worker-Allowed", "/")
                        call.respondText(
                            OfflinePwaAssets.buildServiceWorkerJs(),
                            io.ktor.http.ContentType.parse("application/javascript")
                        )
                    }
                    get("/offline.html") {
                        call.response.header("Cache-Control", "public, max-age=86400")
                        call.respondText(
                            OfflinePwaAssets.buildOfflineFallbackHtml(),
                            io.ktor.http.ContentType.Text.Html
                        )
                    }
                    // AirChat Swarm Engine endpoints (parallel multi-peer chunk fetching)
                    get("/swarm/list") {
                        call.response.header("Access-Control-Allow-Origin", "*")
                        val arr = org.json.JSONArray()
                        com.aetherweb.app.swarm.SwarmTransferEngine.listManifests().forEach { m ->
                            arr.put(org.json.JSONObject().apply {
                                put("dropId", m.dropId)
                                put("fileName", m.fileName)
                                put("totalSize", m.totalSize)
                                put("rootHashHex", m.rootHashHex)
                                put("chunkCount", m.chunks.size)
                            })
                        }
                        call.respondText(arr.toString(), io.ktor.http.ContentType.Application.Json)
                    }
                    get("/swarm/manifest/{id}") {
                        call.response.header("Access-Control-Allow-Origin", "*")
                        val id = call.parameters["id"] ?: return@get call.respond(io.ktor.http.HttpStatusCode.BadRequest)
                        val m = com.aetherweb.app.swarm.SwarmTransferEngine.getManifest(id)
                            ?: return@get call.respond(io.ktor.http.HttpStatusCode.NotFound)
                        val chunksArr = org.json.JSONArray()
                        m.chunks.forEach { c ->
                            chunksArr.put(org.json.JSONObject().apply {
                                put("index", c.index)
                                put("offset", c.offset)
                                put("length", c.length)
                                put("sha256Hex", c.sha256Hex)
                            })
                        }
                        val body = org.json.JSONObject().apply {
                            put("dropId", m.dropId)
                            put("fileName", m.fileName)
                            put("mimeType", m.mimeType)
                            put("totalSize", m.totalSize)
                            put("rootHashHex", m.rootHashHex)
                            put("chunkingMode", m.chunkingMode)
                            put("chunks", chunksArr)
                        }.toString()
                        call.respondText(body, io.ktor.http.ContentType.Application.Json)
                    }
                    get("/swarm/chunk/{id}/{index}") {
                        call.response.header("Access-Control-Allow-Origin", "*")
                        val id = call.parameters["id"] ?: return@get call.respond(io.ktor.http.HttpStatusCode.BadRequest)
                        val idx = call.parameters["index"]?.toIntOrNull()
                            ?: return@get call.respond(io.ktor.http.HttpStatusCode.BadRequest)
                        val bytes = com.aetherweb.app.swarm.SwarmTransferEngine.readChunk(id, idx)
                            ?: return@get call.respond(io.ktor.http.HttpStatusCode.NotFound)
                        call.response.header("Cache-Control", "public, max-age=3600")
                        call.respondBytes(bytes, io.ktor.http.ContentType.Application.OctetStream)
                    }
                    get("/swarm/bitfield/{id}") {
                        call.response.header("Access-Control-Allow-Origin", "*")
                        val id = call.parameters["id"] ?: return@get call.respond(io.ktor.http.HttpStatusCode.BadRequest)
                        val body = com.aetherweb.app.swarm.SwarmTransferEngine.buildBitfieldJson(id)
                            ?: return@get call.respond(io.ktor.http.HttpStatusCode.NotFound)
                        call.respondText(body, io.ktor.http.ContentType.Application.Json)
                    }
                    get("/swarm/download/{id}") {
                        call.response.header("Access-Control-Allow-Origin", "*")
                        val id = call.parameters["id"] ?: return@get call.respond(io.ktor.http.HttpStatusCode.BadRequest)
                        val m = com.aetherweb.app.swarm.SwarmTransferEngine.getManifest(id)
                            ?: return@get call.respond(io.ktor.http.HttpStatusCode.NotFound)
                        val safeName = m.fileName.replace("\"", "_")
                        call.response.header("Content-Disposition", "attachment; filename=\"$safeName\"")
                        call.response.header("Accept-Ranges", "bytes")
                        val file = com.aetherweb.app.swarm.SwarmTransferEngine.getLocalFile(id)
                        val memBytes = com.aetherweb.app.swarm.SwarmTransferEngine.getLocalBytes(id)
                        val totalLen = file?.length() ?: memBytes?.size?.toLong() ?: m.totalSize
                        val rangeHeader = call.request.headers["Range"]
                        val range = com.aetherweb.app.ResumableTransferProtocol.parseHttpRange(rangeHeader, totalLen)
                        if (range != null) {
                            call.response.header("Content-Range", "bytes ${range.start}-${range.endInclusive}/$totalLen")
                            val len = (range.endInclusive - range.start + 1).toInt()
                            val slice = if (file != null) {
                                java.io.RandomAccessFile(file, "r").use { raf ->
                                    val buf = ByteArray(len); raf.seek(range.start); raf.readFully(buf); buf
                                }
                            } else {
                                memBytes!!.copyOfRange(range.start.toInt(), range.endInclusive.toInt() + 1)
                            }
                            call.respondBytes(slice, io.ktor.http.ContentType.parse(m.mimeType), io.ktor.http.HttpStatusCode.PartialContent)
                        } else if (file != null) {
                            call.respondFile(file)
                        } else if (memBytes != null) {
                            call.respondBytes(memBytes, io.ktor.http.ContentType.parse(m.mimeType))
                        } else {
                            call.respond(io.ktor.http.HttpStatusCode.NotFound)
                        }
                    }
                    get("/drop/{id}") {
                        val id = call.parameters["id"] ?: return@get call.respond(io.ktor.http.HttpStatusCode.BadRequest)
                        val m = com.aetherweb.app.swarm.SwarmTransferEngine.getManifest(id)
                        if (m == null) {
                            call.respondText(
                                "<!doctype html><html><body style='background:#0f172a;color:#f8fafc;font-family:sans-serif;padding:32px;text-align:center'><h2>AirChat Drop not found</h2><p style='color:#94a3b8'>This drop may have expired or been cleared on the host device.</p><a href='/' style='color:#10b981'>Open AirChat Portal</a></body></html>",
                                io.ktor.http.ContentType.Text.Html,
                                io.ktor.http.HttpStatusCode.NotFound
                            )
                            return@get
                        }
                        val kb = (m.totalSize / 1024L).coerceAtLeast(1L)
                        val escName = m.fileName
                            .replace("&", "&amp;")
                            .replace("<", "&lt;")
                            .replace(">", "&gt;")
                            .replace("\"", "&quot;")
                            .replace("'", "&#39;")
                        val html = """<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>AirChat Drop • $escName</title></head>
<body style='margin:0;background:#0f172a;color:#f8fafc;font-family:system-ui,sans-serif;display:flex;min-height:100vh;align-items:center;justify-content:center;padding:20px'>
<div style='background:#1e293b;border:1px solid #334155;border-radius:18px;max-width:420px;width:100%;padding:24px;box-sizing:border-box'>
  <div style='color:#10b981;font-weight:700;font-size:12px;letter-spacing:.08em;text-transform:uppercase'>AirChat Direct Drop</div>
  <h2 style='margin:8px 0 6px;font-size:20px;word-break:break-word'>$escName</h2>
  <p style='margin:0 0 14px;color:#94a3b8;font-size:13px'>$kb KB • ${m.chunks.size} FastCDC chunks • SHA-256 ${m.rootHashHex.take(12)}…</p>
  <a href='/swarm/download/${m.dropId}' style='display:block;text-align:center;background:#10b981;color:#fff;text-decoration:none;font-weight:700;padding:14px;border-radius:12px;margin-bottom:10px'>Download File (Resumable)</a>
  <div style='display:flex;gap:8px'>
    <a href='/' style='flex:1;text-align:center;background:#0f172a;color:#f8fafc;text-decoration:none;border:1px solid #334155;padding:10px;border-radius:10px;font-size:13px'>Open Chat</a>
    <a href='javascript:location.href="https://"+location.hostname+":${PortalCertManager.HTTPS_PORT}/video?mode=local&room=airchat"' style='flex:1;text-align:center;background:#0f172a;color:#3b82f6;text-decoration:none;border:1px solid #334155;padding:10px;border-radius:10px;font-size:13px'>Video Call (:8443)</a>
  </div>
</div></body></html>"""
                        call.respondText(html, io.ktor.http.ContentType.Text.Html)
                    }
                    post("/api/unlock") {
                        val clientIp = call.request.origin.remoteHost
                        if (pinRateLimiter.isBlocked(clientIp)) {
                            call.respondText(
                                "{\"ok\":false,\"error\":\"Too many attempts. Wait 60 seconds.\"}",
                                io.ktor.http.ContentType.Application.Json,
                                io.ktor.http.HttpStatusCode.TooManyRequests
                            )
                            return@post
                        }
                        try {
                            val obj = org.json.JSONObject(call.receiveText())
                            val code = obj.optString("passcode", obj.optString("pin", "")).trim()
                            val required = activeRoomPasscode()
                            if (required.isEmpty() || code == required) {
                                pinRateLimiter.recordSuccess(clientIp)
                                call.response.cookies.append(
                                    name = PASSCODE_COOKIE,
                                    value = required,
                                    path = "/",
                                    httpOnly = true,
                                    maxAge = 86400L,
                                    extensions = mapOf("SameSite" to "Lax")
                                )
                                call.respondText("{\"ok\":true}", io.ktor.http.ContentType.Application.Json)
                            } else {
                                val blocked = pinRateLimiter.recordFailure(clientIp)
                                val status = if (blocked) io.ktor.http.HttpStatusCode.TooManyRequests else io.ktor.http.HttpStatusCode.Unauthorized
                                val msg = if (blocked) "Too many attempts. Wait 60 seconds." else "Incorrect room passcode"
                                call.respondText(
                                    "{\"ok\":false,\"error\":\"$msg\"}",
                                    io.ktor.http.ContentType.Application.Json,
                                    status
                                )
                            }
                        } catch (e: Exception) {
                            call.respondText(
                                "{\"ok\":false,\"error\":\"Invalid request\"}",
                                io.ktor.http.ContentType.Application.Json,
                                io.ktor.http.HttpStatusCode.BadRequest
                            )
                        }
                    }
                    webSocket("/ws") {
                        val ip = call.request.origin.remoteHost
                        if (isKicked(ip)) {
                            close(io.ktor.websocket.CloseReason(io.ktor.websocket.CloseReason.Codes.VIOLATED_POLICY, "Kicked from room"))
                            return@webSocket
                        }
                        if (!isPasscodeAuthorized(call)) {
                            close(io.ktor.websocket.CloseReason(io.ktor.websocket.CloseReason.Codes.VIOLATED_POLICY, "Room passcode required"))
                            return@webSocket
                        }
                        // Support multiple simultaneous WebSockets per IP (e.g., main chat + arcade iframe)
                        val sessionSet = activeWebSockets.computeIfAbsent(ip) { java.util.concurrent.CopyOnWriteArraySet() }
                        sessionSet.add(this)
                        try {
                            val sender = call.request.queryParameters["sender"] ?: "Web Client"
                            android.util.Log.d("WebServer", "WS Handshake successful, connected: $sender from $ip")
                            DiagnosticLogger.log("Web Client", "WS Connected", "WebSocket client connected: $sender ($ip)", EventStatus.SUCCESS)
                            onClientConnected(ip)
                            
                            val job = launch {
                                newMessagesFlow.collect { webMsg ->
                                    val obj = org.json.JSONObject().apply {
                                        put("id", webMsg.id)
                                        put("sender", webMsg.sender)
                                        put("message", webMsg.message)
                                        put("isHistory", webMsg.isHistory)
                                    }
                                    val json = obj.toString()
                                    try {
                                        send(io.ktor.websocket.Frame.Text(json))
                                        android.util.Log.d("WebServer", "WS Message Delivered to $sender: $json")
                                    } catch (e: Exception) {
                                        android.util.Log.w("WebServer", "Failed to deliver frame to $sender: ${e.message}")
                                    }
                                }
                            }
                            
                            for (frame in incoming) {
                                if (frame is io.ktor.websocket.Frame.Text) {
                                    val text = frame.readText()
                                    try {
                                        val obj = org.json.JSONObject(text)
                                        var handled = false
                                        if (obj.optString("type") == "e2ee") {
                                            val encPayload = obj.optString("payload", "")
                                            val sessionKey = MeshNetworkManager.webSessionKey
                                            if (sessionKey != null && encPayload.isNotEmpty() && encPayload != "null") {
                                                try {
                                                    val decrypted = CryptoManager.decryptAES(encPayload, sessionKey)
                                                    val inner = org.json.JSONObject(decrypted)
                                                    val msgSender = inner.optString("sender", sender)
                                                    val message = inner.optString("message", "")
                                                    if (msgSender.isNotEmpty() && message.isNotEmpty()) {
                                                        android.util.Log.d("WebServer", "WS E2EE Message Received from $msgSender: $message")
                                                        onMessageReceived(message, msgSender)
                                                        handled = true
                                                    }
                                                } catch (decErr: Exception) {
                                                    android.util.Log.w("WebServer", "Failed to decrypt E2EE message, checking fallback plain: ${decErr.message}")
                                                }
                                            }
                                        }
                                        if (!handled) {
                                            val msgSender = obj.optString("sender", if (sender.isNotEmpty()) sender else "Web Client")
                                            val message = obj.optString("message", "")
                                            if (message.isNotEmpty()) {
                                                android.util.Log.d("WebServer", "WS Plain Message Received from $msgSender: $message")
                                                onMessageReceived(message, msgSender)
                                            } else if (obj.has("type")) {
                                                android.util.Log.d("WebServer", "WS Protocol Packet Received from $msgSender: $text")
                                                onMessageReceived(text, msgSender)
                                            }
                                        }
                                    } catch(e: Exception) {
                                        // Raw string fallback
                                        if (text.isNotBlank()) {
                                            onMessageReceived(text, sender)
                                        }
                                    }
                                }
                            }
                            job.cancel()
                        } catch (e: Exception) {
                            Log.e("WebServer", "WebSocket session error", e)
                        } finally {
                            sessionSet.remove(this)
                            if (sessionSet.isEmpty()) {
                                activeWebSockets.remove(ip, sessionSet)
                            }
                        }
                    }
                    val serveOfflineApk: suspend (io.ktor.server.application.ApplicationCall) -> Unit = { call ->
                        try {
                            val apkFile = java.io.File(this@WebServerManager.context.applicationInfo.sourceDir)
                            if (apkFile.exists()) {
                                val totalLen = apkFile.length()
                                call.response.header("Access-Control-Allow-Origin", "*")
                                call.response.header("Cache-Control", "no-cache, no-store, must-revalidate")
                                call.response.header("Accept-Ranges", "bytes")
                                call.response.header(
                                    io.ktor.http.HttpHeaders.ContentDisposition,
                                    "attachment; filename=\"AirChat.apk\""
                                )
                                val range = ResumableTransferProtocol.parseHttpRange(
                                    rangeHeader = call.request.headers["Range"],
                                    totalLength = totalLen,
                                    maxOpenEndedChunkBytes = totalLen
                                )
                                if (range != null) {
                                    call.response.header("Content-Range", "bytes ${range.start}-${range.endInclusive}/$totalLen")
                                    call.response.header(io.ktor.http.HttpHeaders.ContentLength, range.length.toString())
                                    call.respondBytesWriter(
                                        contentType = io.ktor.http.ContentType.parse("application/vnd.android.package-archive"),
                                        status = io.ktor.http.HttpStatusCode.PartialContent
                                    ) {
                                        java.io.RandomAccessFile(apkFile, "r").use { raf ->
                                            raf.seek(range.start)
                                            val buf = ByteArray(64 * 1024)
                                            var remaining = range.length
                                            while (remaining > 0L) {
                                                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                                                val read = raf.read(buf, 0, toRead)
                                                if (read <= 0) break
                                                writeFully(buf, 0, read)
                                                remaining -= read
                                            }
                                        }
                                    }
                                } else {
                                    call.response.header(io.ktor.http.HttpHeaders.ContentType, "application/vnd.android.package-archive")
                                    call.response.header(io.ktor.http.HttpHeaders.ContentLength, totalLen.toString())
                                    call.respondFile(apkFile)
                                }
                            } else {
                                call.respondText("APK file not found on device", status = io.ktor.http.HttpStatusCode.NotFound)
                            }
                        } catch (e: Exception) {
                            call.respondText("Error serving APK: ${e.message}", status = io.ktor.http.HttpStatusCode.InternalServerError)
                        }
                    }
                    get("/apk") { serveOfflineApk(call) }
                    get("/download-apk") { serveOfflineApk(call) }
                    // Pure Local-First HD WebRTC P2P Video Room
                    get("/video") {
                        if (!isPasscodeAuthorized(call)) {
                            val q = call.request.queryString().let { if (it.isNotBlank()) "?$it" else "" }
                            call.respondText(buildPasscodeGateHtml("/video$q"), io.ktor.http.ContentType.Text.Html, io.ktor.http.HttpStatusCode.Unauthorized)
                            return@get
                        }
                        call.respondText(
                            WebRtcVideoPortal.buildVideoRoomHtml(
                                defaultHostName = IntercomEngine.state.value.roomLabel
                                    .ifBlank { MeshNetworkManager.uiState.value.localUserName.ifBlank { "AirChat Room" } }
                            ),
                            io.ktor.http.ContentType.Text.Html
                        )
                    }
                    webSocket("/ws-rtc") {
                        if (!isPasscodeAuthorized(call)) {
                            close(io.ktor.websocket.CloseReason(io.ktor.websocket.CloseReason.Codes.VIOLATED_POLICY, "Room passcode required"))
                            return@webSocket
                        }
                        val roomId = call.request.queryParameters["room"]?.ifBlank { "airchat" } ?: "airchat"
                        val peerId = call.request.queryParameters["id"]?.ifBlank { java.util.UUID.randomUUID().toString().take(8) }
                            ?: java.util.UUID.randomUUID().toString().take(8)
                        val peerName = call.request.queryParameters["name"]?.ifBlank { "Room Peer" } ?: "Room Peer"
                        val roomMap = rtcRooms.computeIfAbsent(roomId) { java.util.concurrent.ConcurrentHashMap() }
                        val existingPeers = roomMap.values.map { p ->
                            org.json.JSONObject().apply { put("id", p.peerId); put("name", p.name) }
                        }
                        roomMap[peerId] = RtcPeerSession(peerId, peerName, this)
                        try {
                            val rosterJson = org.json.JSONObject().apply {
                                put("type", "peers")
                                put("peers", org.json.JSONArray(existingPeers))
                            }.toString()
                            send(io.ktor.websocket.Frame.Text(rosterJson))

                            for (frame in incoming) {
                                if (frame is io.ktor.websocket.Frame.Text) {
                                    val raw = frame.readText()
                                    val msg = try { org.json.JSONObject(raw) } catch (_: Exception) { continue }
                                    val targetId = msg.optString("to")
                                    if (targetId.isNotBlank()) {
                                        roomMap[targetId]?.session?.let { targetSession ->
                                            try { targetSession.send(io.ktor.websocket.Frame.Text(raw)) } catch (_: Exception) {}
                                        }
                                    } else {
                                        roomMap.values.forEach { peer ->
                                            if (peer.peerId != peerId) {
                                                try { peer.session.send(io.ktor.websocket.Frame.Text(raw)) } catch (_: Exception) {}
                                            }
                                        }
                                    }
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            roomMap.remove(peerId)
                            val leaveJson = org.json.JSONObject().apply {
                                put("type", "leave")
                                put("from", peerId)
                            }.toString()
                            roomMap.values.forEach { peer ->
                                try { peer.session.send(io.ktor.websocket.Frame.Text(leaveJson)) } catch (_: Exception) {}
                            }
                            if (roomMap.isEmpty()) rtcRooms.remove(roomId)
                        }
                    }
                    // Bidirectional Browser <-> Android Intercom Bridge
                    webSocket("/ws-intercom") {
                        if (!isPasscodeAuthorized(call)) {
                            close(io.ktor.websocket.CloseReason(io.ktor.websocket.CloseReason.Codes.VIOLATED_POLICY, "Room passcode required"))
                            return@webSocket
                        }
                        val guestName = call.request.queryParameters["name"]?.take(28)?.ifBlank { "Browser" } ?: "Browser"
                        val txJob = launch {
                            IntercomEngine.outboundWebIntercom.collect { pttJson ->
                                try {
                                    send(io.ktor.websocket.Frame.Text(pttJson))
                                } catch (_: Exception) {}
                            }
                        }
                        try {
                            for (frame in incoming) {
                                if (frame is io.ktor.websocket.Frame.Text) {
                                    val obj = try { org.json.JSONObject(frame.readText()) } catch (_: Exception) { continue }
                                    if (obj.optString("t") == "ptt") {
                                        val d = obj.optString("d")
                                        val room = obj.optString("room", guestName).ifBlank { guestName }
                                        if (d.isNotEmpty()) {
                                            IntercomEngine.injectBrowserIntercomPcm8(room, d)
                                        }
                                    }
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            txJob.cancel()
                        }
                    }
                    options("/{...}") {
                        call.response.header("Access-Control-Allow-Origin", "*")
                        call.response.header("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS")
                        call.response.header("Access-Control-Allow-Headers", "*")
                        call.response.header("Access-Control-Allow-Private-Network", "true")
                        call.respond(io.ktor.http.HttpStatusCode.OK)
                    }
                    // Captive Portal Auto-Popup Routes for iPhone (Apple CNA), Android, Windows & Chrome
                    val captiveHandler: suspend (io.ktor.server.application.ApplicationCall) -> Unit = { call ->
                        try {
                            val ip = call.request.origin.remoteHost
                            onClientConnected(ip)
                            DiagnosticLogger.log("CaptivePortal", "Detection", "Captive probe from $ip -> Auto-redirecting to /", EventStatus.SUCCESS)
                            call.respondRedirect("/", permanent = false)
                        } catch (e: Exception) {
                            call.respondRedirect("/", permanent = false)
                        }
                    }

                    get("/hotspot-detect.html") { captiveHandler(call) } // Apple iOS / macOS captive portal detection
                    get("/canonical.html") { captiveHandler(call) }      // Apple fallback
                    get("/success.txt") { captiveHandler(call) }         // Firefox captive portal detection
                    get("/generate_204") { captiveHandler(call) }        // Android / Chrome captive portal detection
                    get("/gen_204") { captiveHandler(call) }             // Android fallback
                    get("/ncsi.txt") { captiveHandler(call) }            // Windows Network Connectivity Status Indicator
                    get("/connecttest.txt") { captiveHandler(call) }     // Windows 10/11 connectivity test

                    get("/") {
                        try {
                            val ip = call.request.origin.remoteHost
                            if (isKicked(ip)) {
                                call.respondText("""
                                    <!DOCTYPE html><html>
                                    <head><title>Access Denied</title><meta name="viewport" content="width=device-width, initial-scale=1"></head>
                                    <body style="background:#111b21;color:#ff5252;display:flex;align-items:center;justify-content:center;min-height:100vh;font-family:sans-serif;margin:0;text-align:center;padding:24px;">
                                    <div style="max-width:340px;background:#202c33;padding:32px 24px;border-radius:16px;border:1px solid #ef5350;">
                                      <div style="font-size:48px;margin-bottom:12px;">🚫</div>
                                      <h2 style="font-size:20px;color:#ff5252;margin:0 0 10px 0;">Access Denied</h2>
                                      <p style="color:#8696a0;font-size:14px;line-height:1.5;margin:0;">You have been removed and blocked from this private mesh room by the host.</p>
                                    </div>
                                    </body></html>
                                """.trimIndent(), io.ktor.http.ContentType.Text.Html, io.ktor.http.HttpStatusCode.Forbidden)
                                return@get
                            }
                            // Auto-admit all local network clients to the portal
                            if (false && !isApproved(ip)) {
                                if (isRoomFullOrSealed(ip)) {
                                    call.respondText("""
                                        <!DOCTYPE html><html>
                                        <head><title>Room Sealed &amp; Full</title><meta name="viewport" content="width=device-width, initial-scale=1"></head>
                                        <body style="background:#111b21;color:#e9edef;display:flex;align-items:center;justify-content:center;min-height:100vh;font-family:sans-serif;margin:0;text-align:center;padding:24px;">
                                        <div style="max-width:360px;background:#202c33;padding:32px 24px;border-radius:16px;border:1px solid #00a884;box-shadow:0 8px 32px rgba(0,0,0,0.5);">
                                          <div style="font-size:52px;margin-bottom:12px;">🔒</div>
                                          <h2 style="font-size:22px;color:#00a884;margin:0 0 10px 0;">Room Sealed &amp; Locked</h2>
                                          <div style="display:inline-block;background:#111b21;color:#25d366;padding:6px 14px;border-radius:20px;font-weight:bold;font-size:13px;border:1px solid #25d366;margin-bottom:16px;">
                                            Capacity Limit Reached
                                          </div>
                                          <p style="color:#8696a0;font-size:14px;line-height:1.5;margin:0 0 20px 0;">
                                            This mesh room has reached its maximum participant limit and is cryptographically locked against any new connections or external surveillance.
                                          </p>
                                          <div style="font-size:12px;color:#607d8b;border-top:1px solid #2a3942;padding-top:14px;">
                                            🛡️ AirChat Anti-Infiltration Mesh Shield
                                          </div>
                                        </div>
                                        </body></html>
                                    """.trimIndent(), io.ktor.http.ContentType.Text.Html, io.ktor.http.HttpStatusCode.Forbidden)
                                    return@get
                                }
                                onClientConnected(ip)
                                call.respondText("""
                                    <!DOCTYPE html><html>
                                    <head><title>Waiting for Approval</title><meta name="viewport" content="width=device-width, initial-scale=1"><meta http-equiv="refresh" content="30"></head>
                                    <body style="background:#222;color:white;display:flex;align-items:center;justify-content:center;min-height:100vh;font-family:sans-serif;margin:0;">
                                    <div style="text-align:center;max-width:340px;padding:20px;">
                                    <h1 style="font-size:22px;">Waiting for Host Approval...</h1>
                                    <p style="color:#aaa;font-size:14px;">Tell the host who you are so they recognize your request:</p>
                                    <div id="emoji-row" style="display:flex;gap:6px;justify-content:center;margin:12px 0;flex-wrap:wrap;"></div>
                                    <input id="pname" placeholder="Your name" maxlength="24" style="padding:10px;border-radius:8px;border:1px solid #555;background:#333;color:#fff;width:100%;font-size:15px;box-sizing:border-box;">
                                    <button onclick="saveProfile()" style="margin-top:10px;padding:10px 24px;border-radius:8px;border:none;background:#25d366;color:#fff;font-weight:bold;font-size:15px;cursor:pointer;">Save &amp; Identify Me</button>
                                    <p id="psaved" style="color:#25d366;font-size:13px;display:none;">Saved! The host can now see your name.</p>
                                    </div>
                                    <script>
                                    var EMOJIS=['\uD83D\uDE00','\uD83D\uDCA7','\uD83D\uDCAE','\uD83D\uDCBB','\uD83D\uDCB5','\u26BD','\uD83D\uDE80','\uD83D\uDE1F'];
                                    var picked=EMOJIS[1];
                                    var pid=localStorage.getItem('aether_pid');
                                    if(!pid){pid='web-'+Math.random().toString(36).slice(2,10);localStorage.setItem('aether_pid',pid);}
                                    var row=document.getElementById('emoji-row');
                                    EMOJIS.forEach(function(e){
                                      var b=document.createElement('button');
                                      b.innerText=e;
                                      b.style.cssText='font-size:24px;background:#333;border:2px solid transparent;border-radius:8px;padding:4px;cursor:pointer;';
                                      b.onclick=function(){picked=e;for(var i=0;i<row.children.length;i++){row.children[i].style.borderColor='transparent';}b.style.borderColor='#25d366';};
                                      row.appendChild(b);
                                    });
                                    try{var sv=localStorage.getItem('aether_profile');if(sv){var p=JSON.parse(sv);document.getElementById('pname').value=p.name||'';if(p.emoji)picked=p.emoji;}}catch(err){}
                                    function saveProfile(){
                                      var name=document.getElementById('pname').value.trim()||'Web guest';
                                      var prof={name:name,emoji:picked,pid:pid};
                                      try{localStorage.setItem('aether_profile',JSON.stringify(prof));}catch(err){}
                                      fetch('/api/profile',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(prof)});
                                      document.getElementById('psaved').style.display='block';
                                    }
                                    </script>
                                    </body></html>
                                """, io.ktor.http.ContentType.Text.Html)
                                return@get
                            }
                            if (!isPasscodeAuthorized(call)) {
                                call.respondText(buildPasscodeGateHtml("/"), io.ktor.http.ContentType.Text.Html, io.ktor.http.HttpStatusCode.Unauthorized)
                                return@get
                            }
                            DiagnosticLogger.log("Web Client", "Page Load", "Client requested root HTML", EventStatus.SUCCESS)
                            call.response.header("Cache-Control", "no-cache, no-store, must-revalidate")
                            call.response.header("Pragma", "no-cache")
                            call.response.header("Expires", "0")
                            call.respondText(
                                SideRailWebPortal.buildHtml(
                                    hostName = IntercomEngine.state.value.roomLabel
                                        .ifBlank { MeshNetworkManager.uiState.value.localUserName.ifBlank { "AirChat" } },
                                    roomPasscodeActive = activeRoomPasscode().isNotBlank()
                                ),
                                io.ktor.http.ContentType.Text.Html,
                                io.ktor.http.HttpStatusCode.OK
                            )
                        } catch (e: Exception) {
                            Log.e("WebServer", "Error in / route", e)
                            DiagnosticLogger.log("WebServer", "Error /", e.stackTraceToString().take(200), EventStatus.ERROR)
                        }
                    }
                    // Voice Room Phase 1: web-guest profile + voice-join request.
                    // Callable WITHOUT approval — this is how a guest identifies / asks.
                    post("/api/profile") {
                        try {
                            val ip = call.request.origin.remoteHost
                            val obj = org.json.JSONObject(call.receiveText())
                            val name = obj.optString("name", "Web guest").take(32).ifBlank { "Web guest" }
                            val emoji = obj.optString("emoji", "").take(8)
                            val pid = obj.optString("pid", ip).take(64).ifBlank { ip }
                            onProfileUpdated(SpectatorRequest(ip = ip, name = name, emoji = emoji, pid = pid))
                            call.respondText("{\"ok\":true}", io.ktor.http.ContentType.Application.Json)
                        } catch (e: Exception) {
                            call.respondText("{\"ok\":false}", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.BadRequest)
                        }
                    }
                    post("/api/voice/request") {
                        try {
                            val ip = call.request.origin.remoteHost
                            onClientConnected(ip)
                            val obj = org.json.JSONObject(call.receiveText())
                            val name = obj.optString("name", "Web guest").take(32).ifBlank { "Web guest" }
                            val emoji = obj.optString("emoji", "").take(8)
                            val pid = obj.optString("pid", ip).take(64).ifBlank { ip }
                            onVoiceJoinRequested(SpectatorRequest(ip = ip, name = name, emoji = emoji, pid = pid, request = "voice"))
                            call.respondText("{\"ok\":true,\"approved\":true}", io.ktor.http.ContentType.Application.Json)
                        } catch (e: Exception) {
                            call.respondText("{\"ok\":false}", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.BadRequest)
                        }
                    }
                    // Voice Room Phase 3: polled by web guests waiting for voice approval.
                    get("/api/voice/status") {
                        try {
                            val ip = call.request.origin.remoteHost
                            val obj = org.json.JSONObject().apply {
                                put("approved", !isKicked(ip))
                                put("inRoom", voiceSessions.values.any { it.ip == ip })
                                put("count", voiceSessions.size)
                            }
                            call.respondText(obj.toString(), io.ktor.http.ContentType.Application.Json)
                        } catch (e: Exception) {
                            call.respondText("{\"approved\":true}", io.ktor.http.ContentType.Application.Json)
                        }
                    }
                    // Voice Room Phase 3: the SFU. Host forwards (never mixes) 16kHz PCM16
                    // frames between voice-approved members. App peers and web guests use the
                    // same socket; the host phone itself connects as a client to 127.0.0.1.
                    webSocket("/ws-voice") {
                        val ip = call.request.origin.remoteHost
                        val isSelf = ip == "127.0.0.1" || ip == "::1"
                        if (isKicked(ip)) {
                            close(io.ktor.websocket.CloseReason(io.ktor.websocket.CloseReason.Codes.VIOLATED_POLICY, "Kicked from room"))
                            return@webSocket
                        }
                        if (!isSelf && isRoomFullOrSealed(ip)) {
                            close(
                                io.ktor.websocket.CloseReason(
                                    io.ktor.websocket.CloseReason.Codes.VIOLATED_POLICY,
                                    "Room sealed"
                                )
                            )
                            return@webSocket
                        }
                        val params = call.request.queryParameters
                        val senderId = (params["pid"] ?: params["sender"] ?: ip).take(64)
                        val sess = VoiceSession(
                            ip = ip,
                            senderId = senderId,
                            name = (params["sender"] ?: "Guest").take(32),
                            emoji = (params["emoji"] ?: "").take(8),
                            kind = (params["kind"] ?: if (isSelf) "host" else "temp").take(8),
                            session = this
                        )
                        voiceSessions[senderId] = sess
                        android.util.Log.d("WebServer", "Voice member joined: ${sess.name} ($senderId)")
                        try {
                            broadcastVoiceState(force = true)
                            for (frame in incoming) {
                                when (frame) {
                                    is io.ktor.websocket.Frame.Text -> {
                                        try {
                                            val obj = org.json.JSONObject(frame.readText())
                                            when (obj.optString("type")) {
                                                "join" -> {
                                                    sess.name = obj.optString("name", sess.name).take(32)
                                                    sess.emoji = obj.optString("emoji", sess.emoji).take(8)
                                                    broadcastVoiceState(force = true)
                                                }
                                                "leave" -> {
                                                    voiceSessions.remove(senderId, sess)
                                                    broadcastVoiceState(force = true)
                                                }
                                                "mic" -> {
                                                    sess.micOn = obj.optBoolean("on", false)
                                                    broadcastVoiceState(force = true)
                                                }
                                            }
                                        } catch (e: Exception) { /* ignore malformed control */ }
                                    }
                                    is io.ktor.websocket.Frame.Binary -> {
                                        val data = frame.readBytes()
                                        if (data.size < 3 || data[0] != VOICE_FRAME_TYPE_AUDIO) continue
                                        val idLen = data[1].toInt() and 0xFF
                                        if (data.size < 2 + idLen) continue
                                        val fromId = String(data, 2, idLen, Charsets.UTF_8)
                                        if (fromId != sess.senderId) continue // anti-spoof
                                        if (voiceMutedIps.contains(sess.ip)) continue // host mute
                                        val pcm = data.copyOfRange(2 + idLen, data.size)
                                        sess.lastFrameAt = System.currentTimeMillis()
                                        sess.speaking = pcmRms(pcm) > VOICE_VAD_THRESHOLD
                                        // Selective forwarding: everyone except the sender.
                                        voiceSessions.values.forEach { target ->
                                            if (target.senderId != sess.senderId) {
                                                try {
                                                    target.session.send(
                                                        io.ktor.websocket.Frame.Binary(true, data)
                                                    )
                                                } catch (e: Exception) { /* dead session */ }
                                            }
                                        }
                                        broadcastVoiceState()
                                    }
                                    else -> { /* ping/pong handled by Ktor */ }
                                }
                            }
                        } catch (e: Exception) {
                            android.util.Log.d("WebServer", "Voice session ended: $senderId")
                        } finally {
                            voiceSessions.remove(senderId, sess)
                            voiceScope.launch { broadcastVoiceState(force = true) }
                        }
                    }
                    get("/api/files") {
                        if (!isPasscodeAuthorized(call)) {
                            call.respondText("[]", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.Unauthorized)
                            return@get
                        }
                        try {
                            call.response.header("Access-Control-Allow-Origin", "*")
                            call.response.header("Cache-Control", "no-cache, no-store, must-revalidate")
                            val files = MeshStorageManager.getAllSharedFiles(this@WebServerManager.context)
                            val array = org.json.JSONArray()
                            for (f in files) {
                                val obj = org.json.JSONObject().apply {
                                    put("name", f.name)
                                    put("size", f.size)
                                    put("formattedSize", f.formattedSize)
                                    put("lastModified", f.lastModified)
                                    put("isImage", f.isImage)
                                    put("isAudio", f.isAudio)
                                    put("isVideo", f.isVideo)
                                    put("url", "/files/${android.net.Uri.encode(f.name)}")
                                    put("downloadUrl", "/files/${android.net.Uri.encode(f.name)}?download=true")
                                }
                                array.put(obj)
                            }
                            call.respondText(array.toString(), io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.OK)
                        } catch (e: Exception) {
                            call.respondText("[]", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.OK)
                        }
                    }
                    get("/download") {
                        try {
                            call.response.header("Access-Control-Allow-Origin", "*")
                            call.response.header("Cache-Control", "no-cache, no-store, must-revalidate")
                            val apkFile = File(this@WebServerManager.context.applicationInfo.sourceDir)
                            val dlName = if (BuildConfig.FLAVOR == "lite") "AirChat-lite.apk" else "AirChat.apk"
                            if (apkFile.exists()) {
                                val totalLen = apkFile.length()
                                call.response.header(io.ktor.http.HttpHeaders.ContentDisposition, "attachment; filename=\"$dlName\"")
                                call.response.header("Accept-Ranges", "bytes")
                                val range = ResumableTransferProtocol.parseHttpRange(
                                    rangeHeader = call.request.headers["Range"],
                                    totalLength = totalLen,
                                    maxOpenEndedChunkBytes = totalLen
                                )
                                if (range != null) {
                                    call.response.header("Content-Range", "bytes ${range.start}-${range.endInclusive}/$totalLen")
                                    call.response.header(io.ktor.http.HttpHeaders.ContentLength, range.length.toString())
                                    call.respondBytesWriter(
                                        contentType = io.ktor.http.ContentType.parse("application/vnd.android.package-archive"),
                                        status = io.ktor.http.HttpStatusCode.PartialContent
                                    ) {
                                        java.io.RandomAccessFile(apkFile, "r").use { raf ->
                                            raf.seek(range.start)
                                            val buf = ByteArray(64 * 1024)
                                            var remaining = range.length
                                            while (remaining > 0L) {
                                                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                                                val read = raf.read(buf, 0, toRead)
                                                if (read <= 0) break
                                                writeFully(buf, 0, read)
                                                remaining -= read
                                            }
                                        }
                                    }
                                } else {
                                    call.response.header(io.ktor.http.HttpHeaders.ContentType, "application/vnd.android.package-archive")
                                    call.response.header(io.ktor.http.HttpHeaders.ContentLength, totalLen.toString())
                                    call.respondFile(apkFile)
                                }
                            } else {
                                call.respondText("APK not found", status = io.ktor.http.HttpStatusCode.NotFound)
                            }
                        } catch (e: Exception) {
                            Log.e("WebServer", "Error in /download route", e)
                            call.respondText(e.message ?: "Unknown Error", status = io.ktor.http.HttpStatusCode.InternalServerError)
                        }
                    }
                    get("/files/{name}") {
                        if (!isPasscodeAuthorized(call)) {
                            call.respondText("Room passcode required", status = io.ktor.http.HttpStatusCode.Unauthorized)
                            return@get
                        }
                        try {
                            val fileName = call.parameters["name"]
                            if (fileName != null) {
                                val file = MeshStorageManager.findLocalFile(this@WebServerManager.context, fileName)
                                if (file != null && file.exists()) {
                                    val mimeType = MeshStorageManager.getMimeType(file.name)
                                    val isDownloadParam = call.request.queryParameters["download"] == "true"
                                    val isImageOrMedia = MeshStorageManager.isImageFile(file.name) || MeshStorageManager.isAudioFile(file.name) || MeshStorageManager.isVideoFile(file.name)
                                    val dispositionType = if (isDownloadParam || !isImageOrMedia) "attachment" else "inline"
                                    val totalLength = file.length()
                                    val rangeHeader = call.request.headers["Range"]

                                    call.response.header("Access-Control-Allow-Origin", "*")
                                    call.response.header("Access-Control-Allow-Private-Network", "true")
                                    call.response.header("Access-Control-Allow-Methods", "GET, POST, OPTIONS, HEAD")
                                    call.response.header("Access-Control-Allow-Headers", "*")
                                    call.response.header("Accept-Ranges", "bytes")
                                    call.response.header("Cache-Control", "public, max-age=86400")
                                    call.response.header(io.ktor.http.HttpHeaders.ContentDisposition, "$dispositionType; filename=\"${file.name}\"")

                                    val parsedRange = ResumableTransferProtocol.parseHttpRange(
                                        rangeHeader = rangeHeader,
                                        totalLength = totalLength,
                                        maxOpenEndedChunkBytes = if (isDownloadParam) totalLength else 2L * 1024L * 1024L
                                    )
                                    if (parsedRange != null) {
                                        val safeStart = parsedRange.start
                                        val safeEnd = parsedRange.endInclusive
                                        val chunkLen = parsedRange.length

                                        call.response.header("Content-Range", "bytes $safeStart-$safeEnd/$totalLength")
                                        call.response.header(io.ktor.http.HttpHeaders.ContentLength, chunkLen.toString())
                                        call.respondBytesWriter(
                                            contentType = io.ktor.http.ContentType.parse(mimeType),
                                            status = io.ktor.http.HttpStatusCode.PartialContent
                                        ) {
                                            java.io.RandomAccessFile(file, "r").use { raf ->
                                                raf.seek(safeStart)
                                                val buf = ByteArray(64 * 1024)
                                                var remaining = chunkLen
                                                while (remaining > 0) {
                                                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                                                    val read = raf.read(buf, 0, toRead)
                                                    if (read <= 0) break
                                                    writeFully(buf, 0, read)
                                                    remaining -= read
                                                }
                                            }
                                        }
                                    } else {
                                        call.response.header(io.ktor.http.HttpHeaders.ContentLength, totalLength.toString())
                                        call.response.header(io.ktor.http.HttpHeaders.ContentType, mimeType)
                                        downloadSemaphore.withPermit { call.respondFile(file) }
                                    }
                                } else {
                                    call.respondText("File not found", status = io.ktor.http.HttpStatusCode.NotFound)
                                }
                            } else {
                                call.respondText("File name required", status = io.ktor.http.HttpStatusCode.BadRequest)
                            }
                        } catch (e: Exception) {
                            Log.e("WebServer", "Error in /files route", e)
                            call.respondText(e.message ?: "Unknown Error", status = io.ktor.http.HttpStatusCode.InternalServerError)
                        }
                    }
                    options("/upload") {
                        call.response.header("Access-Control-Allow-Origin", "*")
                        call.response.header("Access-Control-Allow-Methods", "POST, OPTIONS")
                        call.response.header("Access-Control-Allow-Headers", "Content-Type")
                        call.response.header("Access-Control-Allow-Private-Network", "true")
                        call.respondText("", io.ktor.http.ContentType.Text.Plain, io.ktor.http.HttpStatusCode.NoContent)
                    }
                    post("/upload") {
                        if (!isPasscodeAuthorized(call)) {
                            call.respondText("Room passcode required", status = io.ktor.http.HttpStatusCode.Unauthorized)
                            return@post
                        }
                        try {
                            call.response.header("Access-Control-Allow-Origin", "*")
                            call.response.header("Access-Control-Allow-Private-Network", "true")
                            val multipart = call.receiveMultipart()
                            var fileName = ""
                            var savedFile: File? = null
                            var uploadSender = "Web Client"
                            multipart.forEachPart { part ->
                                if (part is io.ktor.http.content.PartData.FormItem) {
                                    if (part.name == "sender" && part.value.isNotBlank()) {
                                        uploadSender = part.value
                                    }
                                } else if (part is io.ktor.http.content.PartData.FileItem) {
                                    val originalName = part.originalFileName ?: "unknown"
                                    val ct = part.contentType?.toString() ?: ""
                                    val isAudio = ct.contains("audio") || originalName.contains("audio") || originalName.endsWith(".webm") || originalName.endsWith(".wav") || originalName.endsWith(".m4a") || originalName.endsWith(".mp3")
                                    val ext = File(originalName).extension.let { 
                                        if (it.isNotEmpty()) ".$it" 
                                        else if (isAudio) ".webm"
                                        else if (ct.contains("image/png")) ".png" 
                                        else if (ct.contains("image/")) ".jpg" 
                                        else "" 
                                    }
                                    val cleanOrig = MeshStorageManager.sanitizeFileName(originalName)
                                        .replace(Regex("[^a-zA-Z0-9._()\\- ]"), "_")
                                        .trim()
                                    fileName = when {
                                        isAudio && (cleanOrig.isBlank() || cleanOrig == "unknown" || cleanOrig == "blob" || cleanOrig.startsWith("audio.")) ->
                                            "web_audio_${System.currentTimeMillis()}$ext"
                                        cleanOrig.isNotBlank() && cleanOrig != "unknown" && cleanOrig != "blob" ->
                                            if (cleanOrig.contains(".")) cleanOrig else "$cleanOrig$ext"
                                        else ->
                                            "shared_${System.currentTimeMillis()}$ext"
                                    }
                                    savedFile = withContext(Dispatchers.IO) {
                                        part.streamProvider().use { its ->
                                            MeshStorageManager.saveStreamToCache(this@WebServerManager.context, fileName, its)
                                        }
                                    }
                                }
                                part.dispose()
                            }
                            if (fileName.isNotEmpty() && savedFile != null) {
                                val activeIp = NetworkUtils.getWifiIp() ?: NetworkUtils.getLocalIpAddress()
                                val downloadUrl = "http://$activeIp:8080/files/${android.net.Uri.encode(fileName)}"
                                val msg = "Shared a file: $downloadUrl"
                                onMessageReceived(msg, uploadSender)
                                call.respondText(downloadUrl, io.ktor.http.ContentType.Text.Plain, io.ktor.http.HttpStatusCode.OK)
                            } else {
                                call.respondText("Empty", io.ktor.http.ContentType.Text.Plain, io.ktor.http.HttpStatusCode.BadRequest)
                            }
                        } catch (e: Exception) {
                            Log.e("WebServer", "Error in /upload route", e)
                            call.respondText(e.message ?: "Error", io.ktor.http.ContentType.Text.Plain, io.ktor.http.HttpStatusCode.InternalServerError)
                        }
                    }
                    options("/api/clipboard") {
                        call.response.header("Access-Control-Allow-Origin", "*")
                        call.response.header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
                        call.response.header("Access-Control-Allow-Headers", "Content-Type")
                        call.response.header("Access-Control-Allow-Private-Network", "true")
                        call.respondText("", io.ktor.http.ContentType.Text.Plain, io.ktor.http.HttpStatusCode.NoContent)
                    }
                    get("/api/clipboard") {
                        if (!isPasscodeAuthorized(call)) {
                            call.respondText("{\"error\":\"passcode_required\"}", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.Unauthorized)
                            return@get
                        }
                        try {
                            call.response.header("Access-Control-Allow-Origin", "*")
                            call.response.header("Access-Control-Allow-Private-Network", "true")
                            val obj = org.json.JSONObject().apply {
                                put("text", sharedClipboardText)
                                put("sender", sharedClipboardSender)
                                put("timestamp", sharedClipboardTimestamp)
                                put("localLanIp", NetworkUtils.getWifiIp() ?: NetworkUtils.getLocalIpAddress())
                                put("roomPin", MeshNetworkManager._uiState.value.webSessionPin)
                            }
                            call.respondText(obj.toString(), io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.OK)
                        } catch (e: Exception) {
                            call.respondText("{}", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.InternalServerError)
                        }
                    }
                    post("/api/clipboard") {
                        if (!isPasscodeAuthorized(call)) {
                            call.respondText("{\"status\":\"unauthorized\"}", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.Unauthorized)
                            return@post
                        }
                        try {
                            call.response.header("Access-Control-Allow-Origin", "*")
                            call.response.header("Access-Control-Allow-Private-Network", "true")
                            val text = call.receiveText()
                            val obj = org.json.JSONObject(text)
                            val clipText = obj.optString("text", "")
                            val sender = obj.optString("sender", "Web Client")
                            updateClipboard(clipText, sender)
                            
                            MeshNetworkManager._uiState.update { it.copy(
                                sharedClipboardText = clipText,
                                sharedClipboardSender = sender,
                                sharedClipboardTimestamp = sharedClipboardTimestamp
                            )}
                            val clipPacket = com.aetherweb.app.protocol.MeshPacket.ClipboardSync(
                                text = clipText,
                                sender = sender,
                                timestamp = sharedClipboardTimestamp
                            )
                            MeshNetworkManager.meshRouter.routePacket(clipPacket)
                            call.respondText("{\"status\":\"ok\"}", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.OK)
                        } catch (e: Exception) {
                            call.respondText("{\"status\":\"error\"}", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.BadRequest)
                        }
                    }

                    get("/api/speed_test") {
                        try {
                            val isHotspot = MeshNetworkManager._uiState.value.isHotspotActive
                            val isWifi = MeshNetworkManager._uiState.value.isWifiConnected
                            val linkType = when {
                                isHotspot -> "Wi-Fi 5GHz AP Direct"
                                isWifi -> "Wi-Fi Socket Link"
                                else -> "Bluetooth Mesh Relay"
                            }
                            val maxSpeed = when {
                                isHotspot -> "480 Mbps"
                                isWifi -> "150 Mbps"
                                else -> "2 Mbps PHY"
                            }
                            val obj = org.json.JSONObject().apply {
                                put("status", "ok")
                                put("linkType", linkType)
                                put("maxSpeed", maxSpeed)
                                put("serverTime", System.currentTimeMillis())
                            }
                            call.respondText(obj.toString(), io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.OK)
                        } catch (e: Exception) {
                            call.respondText("{}", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.InternalServerError)
                        }
                    }
                    // Door 4: service worker so the portal shell loads with WiFi
                    // off (BLE-only chat). Scope "/" via Service-Worker-Allowed.
                    get("/sw.js") {
                        call.response.header("Service-Worker-Allowed", "/")
                        call.response.header("Cache-Control", "no-cache, no-store, must-revalidate")
                        call.respondText(
                            """
                            // AirChat portal shell service worker (v4 - network-first, always fresh UI)
                            const SW_VERSION = 'airchat-sw-v4';
                            self.addEventListener('install', (e) => { e.waitUntil(self.skipWaiting()); });
                            self.addEventListener('activate', (e) => {
                                e.waitUntil(
                                    caches.keys()
                                        .then((ks) => Promise.all(ks.map((k) => caches.delete(k))))
                                        .then(() => self.clients.claim())
                                );
                            });
                            self.addEventListener('fetch', (e) => {
                                if (e.request.method !== 'GET') return;
                                e.respondWith(
                                    fetch(e.request).catch(() => caches.match(e.request))
                                );
                            });
                            """.trimIndent(),
                            io.ktor.http.ContentType.Application.JavaScript
                        )
                    }
                    get("/chat") {
                        if (!isPasscodeAuthorized(call)) {
                            call.respondText(buildPasscodeGateHtml("/chat"), io.ktor.http.ContentType.Text.Html, io.ktor.http.HttpStatusCode.Unauthorized)
                            return@get
                        }
                        try {
                            DiagnosticLogger.log("Web Client", "Page Load", "Client requested chat HTML", EventStatus.SUCCESS)
                            call.response.header("Cache-Control", "no-cache, no-store, must-revalidate")
                            call.response.header("Pragma", "no-cache")
                            call.response.header("Expires", "0")
                            call.respondText(
                                SideRailWebPortal.buildHtml(
                                    hostName = IntercomEngine.state.value.roomLabel
                                        .ifBlank { MeshNetworkManager.uiState.value.localUserName.ifBlank { "AirChat" } },
                                    roomPasscodeActive = activeRoomPasscode().isNotBlank()
                                ),
                                io.ktor.http.ContentType.Text.Html,
                                io.ktor.http.HttpStatusCode.OK
                            )
                        } catch (e: Exception) {
                            Log.e("WebServer", "Error in /chat route", e)
                            DiagnosticLogger.log("WebServer", "Error /chat", e.stackTraceToString().take(200), EventStatus.ERROR)
                        }
                    }
                    get("/api/history") {
                        if (!isPasscodeAuthorized(call)) {
                            call.respondText("[]", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.Unauthorized)
                            return@get
                        }
                        try {
                            call.response.header("Access-Control-Allow-Origin", "*")
                            call.response.header("Access-Control-Allow-Private-Network", "true")
                            call.response.header("Cache-Control", "no-cache, no-store, must-revalidate")
                            call.response.header("Pragma", "no-cache")
                            call.response.header("Expires", "0")
                            val jsonArray = org.json.JSONArray()
                            getChatHistory().forEachIndexed { index, (sender, msg) ->
                                val obj = org.json.JSONObject()
                                obj.put("id", index + 1)
                                obj.put("isHistory", true)
                                obj.put("sender", sender)
                                obj.put("message", msg)
                                jsonArray.put(obj)
                            }
                            call.respondText(jsonArray.toString(), io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.OK)
                        } catch (e: Exception) {
                            Log.e("WebServer", "Error in /api/history route", e)
                        }
                    }
                    post("/api/send") {
                        if (!isPasscodeAuthorized(call)) {
                            call.respondText("{\"status\":\"unauthorized\"}", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.Unauthorized)
                            return@post
                        }
                        try {
                            call.response.header("Access-Control-Allow-Origin", "*")
                            call.response.header("Access-Control-Allow-Private-Network", "true")
                            val text = call.receiveText()
                            val obj = org.json.JSONObject(text)
                            val sender: String
                            val message: String
                            if (obj.optString("type") == "e2ee") {
                                val encPayload = obj.optString("payload", "")
                                val sessionKey = MeshNetworkManager.webSessionKey
                                var decSender: String? = null
                                var decMsg: String? = null
                                if (sessionKey != null && encPayload.isNotEmpty() && encPayload != "null") {
                                    try {
                                        val decrypted = CryptoManager.decryptAES(encPayload, sessionKey)
                                        val inner = org.json.JSONObject(decrypted)
                                        decSender = inner.optString("sender", "Web Client")
                                        decMsg = inner.optString("message", "")
                                    } catch (e: Exception) {
                                        Log.w("WebServer", "Failed to decrypt /api/send payload: ${e.message}")
                                    }
                                }
                                sender = decSender ?: obj.optString("sender", "Web Client")
                                message = decMsg ?: obj.optString("message", "")
                            } else {
                                sender = obj.optString("sender", "Web Client")
                                message = obj.optString("message", "")
                            }
                            if (message.isNotEmpty()) {
                                DiagnosticLogger.log("Message Lifecycle", "Origin", "Message created by Web Client ($sender)", EventStatus.SUCCESS)
                                DiagnosticLogger.logHop("WebClient -> WebServer", "N/A", "Received message: $message from $sender")
                                onMessageReceived(message, sender)
                                call.respondText("{\"status\":\"ok\"}", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.OK)
                            } else {
                                call.respondText("{\"status\":\"empty\"}", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.OK)
                            }
                        } catch (e: Exception) {
                            call.respondText("{\"status\":\"error\"}", io.ktor.http.ContentType.Application.Json, io.ktor.http.HttpStatusCode.BadRequest)
                        }
                    }
                }
            }
            server?.start(wait = false)
            Log.i("WebServer", "Server started on port $port")
            DiagnosticLogger.log("WebServer", "Started", "Running on port $port", EventStatus.SUCCESS)
        } catch (e: Exception) {
            server = null
            Log.e("WebServer", "Failed to start server", e)
            DiagnosticLogger.log("WebServer", "Start Failed", e.message ?: "Unknown Error", EventStatus.ERROR)
        }
    }

    @Synchronized
    fun stopServer() {
        val s = server
        server = null
        activeCertIp = ""
        _httpsReady.value = false
        try {
            s?.stop(500, 1000)
        } catch (_: Exception) {}
        Log.i("WebServer", "Server stopped")
        DiagnosticLogger.log("WebServer", "Stopped", "Server shutdown", EventStatus.INFO)
    }

    fun broadcastMessage(message: String, sender: String) {
        val webMsg = WebMessage(++messageCounter, sender, message, false)
        serverScope.launch {
            newMessagesFlow.emit(webMsg)
        }
        Log.d("WebServer", "Broadcasting message to web clients")
        DiagnosticLogger.log("Message Lifecycle", "Web Broadcast", "Attempting to broadcast message to connected Web browsers", EventStatus.SUCCESS)
    }
}
