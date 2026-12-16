package com.aetherweb.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Base64
import android.util.Log
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.sin

data class IntercomRoomPeer(
    val id: String,
    val roomLabel: String,
    val ip: String,
    val autoHear: Boolean = true,
    val isHub: Boolean = false,
    val lastSeenMs: Long = System.currentTimeMillis(),
    val via: String = "LAN"
)

data class IncomingRoomCall(
    val callId: String,
    val fromId: String,
    val fromRoom: String,
    val hostIp: String,
    val roomSlug: String,
    val isVideo: Boolean,
    val receivedAtMs: Long = System.currentTimeMillis()
)

data class OutgoingRoomCall(
    val callId: String,
    val targetId: String,
    val targetRoom: String,
    val targetIp: String,
    val roomSlug: String,
    val isVideo: Boolean,
    val status: String = "Ringing..."
)

data class IntercomState(
    val isRunning: Boolean = false,
    val roomLabel: String = "Device 1",
    val roomPasscode: String = "",
    val manualHubIp: String = "",
    val isHeadsetConnected: Boolean = false,
    val isAutoHearEnabled: Boolean = true,
    val isBackgroundAlwaysReady: Boolean = true,
    val isTalking: Boolean = false,
    val selectedTargetId: String? = null, // null = Broadcast to All Rooms
    val peers: List<IntercomRoomPeer> = emptyList(),
    val activeIncomingSpeaker: String? = null,
    val activeIncomingRoom: String? = null,
    val incomingCall: IncomingRoomCall? = null,
    val outgoingCall: OutgoingRoomCall? = null,
    val lastActivityNote: String = "Hold to talk over local Wi-Fi • Zero internet"
)

/**
 * AirChat Pure Local-First Walkie-Talkie, Background Intercom & 1-Tap Direct Room Ringing Engine.
 *
 * - Runs 100% locally over Wi-Fi LAN or Hotspot (zero cloud servers, zero SIMs, zero Wi-Fi disruption)
 * - Optional Room Passcode isolates private channels on shared hostel/office/cafe Wi-Fi
 * - Optional Direct Hub IP bypasses strict routers that block UDP multicast
 * - Hardware AcousticEchoCanceler + NoiseSuppressor + Headset-aware audio routing
 */
object IntercomEngine {
    private const val TAG = "IntercomEngine"
    private const val PREFS_NAME = "airchat_intercom_prefs"
    private const val KEY_ROOM_LABEL = "room_label"
    private const val KEY_ROOM_PASSCODE = "room_passcode"
    private const val KEY_MANUAL_HUB_IP = "manual_hub_ip"
    private const val KEY_AUTO_HEAR = "auto_hear"
    private const val KEY_BG_READY = "bg_always_ready"

    private const val MULTICAST_GROUP = "239.255.42.99"
    private const val BEACON_PORT = 50022
    private const val AUDIO_PORT = 50023
    private const val NSD_SERVICE_TYPE = "_airchatptt._udp."

    private const val SAMPLE_RATE = 16000
    private const val FRAME_SAMPLES = 320 // 20 ms at 16 kHz -> ~163 B ADPCM packet

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val _state = MutableStateFlow(IntercomState())
    val state: StateFlow<IntercomState> = _state.asStateFlow()

    // Lightweight audio + presence feed for zero-install browser guests on /video & /ws-intercom
    private val _outboundWebIntercom = MutableSharedFlow<String>(extraBufferCapacity = 96)
    val outboundWebIntercom: SharedFlow<String> = _outboundWebIntercom.asSharedFlow()

    private val discoveredPeers = ConcurrentHashMap<String, IntercomRoomPeer>()
    private var appContext: Context? = null
    private var localId: String = UUID.randomUUID().toString().take(8)

    private var multicastLock: WifiManager.MulticastLock? = null
    private var audioWakeLock: PowerManager.WakeLock? = null
    private var nsdManager: NsdManager? = null
    private var nsdRegListener: NsdManager.RegistrationListener? = null
    private var nsdDiscoveryListener: NsdManager.DiscoveryListener? = null

    private var beaconSocket: MulticastSocket? = null
    private var audioSocket: MulticastSocket? = null
    private var beaconTxJob: Job? = null
    private var beaconRxJob: Job? = null
    private var audioRxJob: Job? = null
    private var pttTxJob: Job? = null
    private var uiResetJob: Job? = null
    private var ringTxJob: Job? = null
    private var ringTimeoutJob: Job? = null

    private var activeRingtone: Ringtone? = null
    private var speakerTrack: AudioTrack? = null
    private val speakerLock = Any()
    @Volatile private var lastIncomingBurstMs = 0L

    fun init(context: Context, fallbackName: String = Build.MODEL) {
        val ctx = context.applicationContext
        if (appContext == null) {
            appContext = ctx
        }
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedRoom = prefs.getString(KEY_ROOM_LABEL, null)?.takeIf { it.isNotBlank() }
            ?: fallbackName.ifBlank { "Device 1" }
        val savedPasscode = prefs.getString(KEY_ROOM_PASSCODE, "")?.trim() ?: ""
        val savedHubIp = prefs.getString(KEY_MANUAL_HUB_IP, "")?.trim() ?: ""
        val savedAutoHear = prefs.getBoolean(KEY_AUTO_HEAR, true)
        val savedBgReady = prefs.getBoolean(KEY_BG_READY, true)
        val headsetOn = detectHeadsetConnected(ctx)
        localId = MeshNetworkManager.localNodeId.ifBlank { localId }.take(12)
        _state.update {
            it.copy(
                roomLabel = savedRoom,
                roomPasscode = savedPasscode,
                manualHubIp = savedHubIp,
                isHeadsetConnected = headsetOn,
                isAutoHearEnabled = savedAutoHear,
                isBackgroundAlwaysReady = savedBgReady
            )
        }
    }

    fun setRoomLabel(context: Context, label: String) {
        val clean = label.trim().take(28).ifBlank { "Device 1" }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_ROOM_LABEL, clean).apply()
        _state.update { it.copy(roomLabel = clean) }
        if (_state.value.isRunning) {
            restartNsdRegistration()
        }
    }

    fun setRoomPasscode(context: Context, passcode: String) {
        val clean = passcode.trim().take(16)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_ROOM_PASSCODE, clean).apply()
        discoveredPeers.clear()
        _state.update {
            it.copy(
                roomPasscode = clean,
                peers = emptyList(),
                selectedTargetId = null,
                lastActivityNote = if (clean.isBlank()) "Open LAN channel (no passcode)"
                else "Private channel locked • only matching passcode peers connect"
            )
        }
    }

    fun setManualHubIp(context: Context, ip: String) {
        val clean = ip.trim().take(45)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_MANUAL_HUB_IP, clean).apply()
        _state.update {
            it.copy(
                manualHubIp = clean,
                lastActivityNote = if (clean.isBlank()) "Auto LAN discovery active"
                else "Direct Hub IP linked: $clean"
            )
        }
        if (clean.isNotBlank()) {
            MeshNetworkManager.wifiSocketManager?.connectToManualPeerIp(clean)
        }
    }

    private fun computeChannelTagBytes(passcode: String = _state.value.roomPasscode): ByteArray {
        val norm = passcode.trim().lowercase()
        if (norm.isEmpty()) return byteArrayOf(0x00, 0x00, 0x00, 0x00)
        return try {
            MessageDigest.getInstance("SHA-256")
                .digest("airchat_ch:$norm".toByteArray(Charsets.UTF_8))
                .copyOfRange(0, 4)
        } catch (_: Exception) {
            byteArrayOf(0x11, 0x22, 0x33, 0x44)
        }
    }

    private fun computeChannelTagHex(passcode: String = _state.value.roomPasscode): String {
        val norm = passcode.trim().lowercase()
        if (norm.isEmpty()) return "open"
        return computeChannelTagBytes(norm).joinToString("") { "%02x".format(it) }
    }

    private fun detectHeadsetConnected(context: Context): Boolean {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            outputs.any { dev ->
                dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    dev.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
        } catch (_: Exception) {
            false
        }
    }

    fun setAutoHearEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_HEAR, enabled).apply()
        _state.update {
            it.copy(
                isAutoHearEnabled = enabled,
                lastActivityNote = if (enabled) "Auto-Hear Speaker ON — incoming voices play immediately"
                else "Auto-Hear Muted — tap to listen"
            )
        }
        if (enabled && !_state.value.isRunning) {
            start(context)
        }
    }

    fun setBackgroundAlwaysReady(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BG_READY, enabled).apply()
        _state.update {
            it.copy(
                isBackgroundAlwaysReady = enabled,
                lastActivityNote = if (enabled) "Always-Ready ON — works even with screen locked"
                else "Foreground-only mode — saves extra Wi-Fi battery"
            )
        }
        if (enabled && !_state.value.isRunning) {
            start(context)
        }
    }

    fun selectTarget(peerId: String?) {
        _state.update { it.copy(selectedTargetId = peerId) }
    }

    fun start(context: Context) {
        init(context)
        if (_state.value.isRunning) return
        _state.update {
            it.copy(
                isRunning = true,
                lastActivityNote = "Intercom ready on Wi-Fi LAN & Hotspot"
            )
        }

        acquireMulticastLock(context.applicationContext)
        initSpeakerTrack()
        startSocketsAndDiscovery(context.applicationContext)
    }

    fun stop() {
        stopTalking()
        stopRingtoneAndVibration()
        ringTxJob?.cancel()
        ringTimeoutJob?.cancel()
        beaconTxJob?.cancel()
        beaconRxJob?.cancel()
        audioRxJob?.cancel()
        uiResetJob?.cancel()
        try { beaconSocket?.close() } catch (_: Exception) {}
        try { audioSocket?.close() } catch (_: Exception) {}
        beaconSocket = null
        audioSocket = null
        stopNsd()
        releaseSpeakerTrack()
        releaseMulticastLock()
        _state.update {
            it.copy(
                isRunning = false,
                isTalking = false,
                activeIncomingSpeaker = null,
                activeIncomingRoom = null,
                incomingCall = null,
                outgoingCall = null
            )
        }
    }

    // =========================================================================
    // 1-TAP DIRECT ROOM RINGING -> AUTO-JOIN HD WEBRTC VIDEO OR AUDIO
    // =========================================================================

    fun ringPeer(context: Context, peer: IntercomRoomPeer, isVideo: Boolean): OutgoingRoomCall {
        if (!_state.value.isRunning) start(context)
        MeshNetworkManager.webServerManager?.startServer(8080)

        val callId = UUID.randomUUID().toString().replace("-", "").take(10)
        val roomSlug = "room_${callId.take(6)}"
        val myIp = getBestLanIp()
        val outgoing = OutgoingRoomCall(
            callId = callId,
            targetId = peer.id,
            targetRoom = peer.roomLabel,
            targetIp = peer.ip,
            roomSlug = roomSlug,
            isVideo = isVideo,
            status = "Ringing ${peer.roomLabel}..."
        )
        _state.update { it.copy(outgoingCall = outgoing) }

        ringTxJob?.cancel()
        ringTxJob = scope.launch {
            val inviteJson = JSONObject().apply {
                put("ring", "invite")
                put("callId", callId)
                put("fromId", localId)
                put("fromRoom", _state.value.roomLabel)
                put("toId", peer.id)
                put("hostIp", myIp)
                put("roomSlug", roomSlug)
                put("isVideo", isVideo)
                put("ch", computeChannelTagHex())
            }.toString()

            repeat(18) {
                if (!isActive || _state.value.outgoingCall?.callId != callId) return@launch
                if (_state.value.outgoingCall?.status?.startsWith("Connected") == true) return@launch
                sendControlPacket(inviteJson, peer.ip)
                delay(1200L)
            }
            if (_state.value.outgoingCall?.callId == callId &&
                _state.value.outgoingCall?.status?.startsWith("Ringing") == true
            ) {
                _state.update {
                    it.copy(
                        outgoingCall = it.outgoingCall?.copy(status = "No answer from ${peer.roomLabel}")
                    )
                }
            }
        }
        return outgoing
    }

    fun acceptIncomingCall(context: Context): IncomingRoomCall? {
        val incoming = _state.value.incomingCall ?: return null
        stopRingtoneAndVibration()
        ringTimeoutJob?.cancel()
        NotificationHelper.cancelCallNotification(context)

        val acceptJson = JSONObject().apply {
            put("ring", "accept")
            put("callId", incoming.callId)
            put("fromId", localId)
            put("fromRoom", _state.value.roomLabel)
            put("toId", incoming.fromId)
        }.toString()
        scope.launch { sendControlPacket(acceptJson, incoming.hostIp) }

        _state.update {
            it.copy(
                incomingCall = null,
                lastActivityNote = "Joined ${if (incoming.isVideo) "HD Video" else "Voice"} with ${incoming.fromRoom}"
            )
        }
        return incoming
    }

    fun declineIncomingCall(context: Context) {
        val incoming = _state.value.incomingCall ?: return
        stopRingtoneAndVibration()
        ringTimeoutJob?.cancel()
        NotificationHelper.cancelCallNotification(context)

        val declineJson = JSONObject().apply {
            put("ring", "decline")
            put("callId", incoming.callId)
            put("fromId", localId)
            put("fromRoom", _state.value.roomLabel)
            put("toId", incoming.fromId)
        }.toString()
        scope.launch { sendControlPacket(declineJson, incoming.hostIp) }

        _state.update {
            it.copy(
                incomingCall = null,
                lastActivityNote = "Declined call from ${incoming.fromRoom}"
            )
        }
    }

    fun cancelOutgoingCall() {
        val outgoing = _state.value.outgoingCall
        ringTxJob?.cancel()
        if (outgoing != null) {
            val cancelJson = JSONObject().apply {
                put("ring", "cancel")
                put("callId", outgoing.callId)
                put("fromId", localId)
                put("toId", outgoing.targetId)
            }.toString()
            scope.launch { sendControlPacket(cancelJson, outgoing.targetIp) }
        }
        _state.update { it.copy(outgoingCall = null) }
    }

    private fun handleRingControl(obj: JSONObject, senderIp: String) {
        val action = obj.optString("ring")
        val callId = obj.optString("callId")
        val fromId = obj.optString("fromId")
        val toId = obj.optString("toId")
        val remoteCh = obj.optString("ch", "open")
        val localCh = computeChannelTagHex()
        if (localCh != "open" && remoteCh != localCh) return
        if (fromId.isBlank() || fromId == localId) return
        if (toId.isNotBlank() && toId != "ALL" && toId != localId) return

        when (action) {
            "invite" -> {
                val existing = _state.value.incomingCall
                if (existing?.callId == callId) return
                val fromRoom = obj.optString("fromRoom", "Nearby Room").ifBlank { "Nearby Room" }
                val hostIp = obj.optString("hostIp").ifBlank { senderIp }
                val roomSlug = obj.optString("roomSlug", "home").ifBlank { "home" }
                val isVideo = obj.optBoolean("isVideo", true)

                val incoming = IncomingRoomCall(
                    callId = callId,
                    fromId = fromId,
                    fromRoom = fromRoom,
                    hostIp = hostIp,
                    roomSlug = roomSlug,
                    isVideo = isVideo
                )
                _state.update {
                    it.copy(
                        incomingCall = incoming,
                        lastActivityNote = "📞 $fromRoom is calling (${if (isVideo) "HD Video" else "Voice"})"
                    )
                }
                acquireBriefAudioWakeLock(22_000L)
                startRingtoneAndVibration()

                appContext?.let { ctx ->
                    if (!MainActivity.isAppInForeground) {
                        NotificationHelper.showIncomingCallNotification(
                            context = ctx,
                            callerName = "$fromRoom (${if (isVideo) "HD Video" else "Voice"})",
                            callerId = fromId
                        )
                    }
                }

                ringTimeoutJob?.cancel()
                ringTimeoutJob = scope.launch {
                    delay(22_000L)
                    if (_state.value.incomingCall?.callId == callId) {
                        stopRingtoneAndVibration()
                        appContext?.let { NotificationHelper.cancelCallNotification(it) }
                        _state.update {
                            it.copy(
                                incomingCall = null,
                                lastActivityNote = "Missed call from $fromRoom"
                            )
                        }
                    }
                }
            }
            "accept" -> {
                val out = _state.value.outgoingCall
                if (out != null && out.callId == callId) {
                    ringTxJob?.cancel()
                    _state.update {
                        it.copy(outgoingCall = out.copy(status = "Connected • ${out.targetRoom} joined"))
                    }
                }
            }
            "decline" -> {
                val out = _state.value.outgoingCall
                if (out != null && out.callId == callId) {
                    ringTxJob?.cancel()
                    _state.update {
                        it.copy(
                            outgoingCall = out.copy(status = "Declined by ${out.targetRoom}"),
                            lastActivityNote = "${out.targetRoom} declined the call"
                        )
                    }
                }
            }
            "cancel" -> {
                if (_state.value.incomingCall?.callId == callId) {
                    stopRingtoneAndVibration()
                    ringTimeoutJob?.cancel()
                    appContext?.let { NotificationHelper.cancelCallNotification(it) }
                    _state.update { it.copy(incomingCall = null) }
                }
            }
        }
    }

    private fun sendControlPacket(json: String, targetIp: String?) {
        val sock = beaconSocket ?: return
        val bytes = json.toByteArray(Charsets.UTF_8)
        try {
            if (!targetIp.isNullOrBlank() && targetIp != "127.0.0.1") {
                sock.send(DatagramPacket(bytes, bytes.size, InetAddress.getByName(targetIp), BEACON_PORT))
            }
        } catch (_: Exception) {}
        try {
            val group = InetAddress.getByName(MULTICAST_GROUP)
            sock.send(DatagramPacket(bytes, bytes.size, group, BEACON_PORT))
        } catch (_: Exception) {}
    }

    private fun startRingtoneAndVibration() {
        val ctx = appContext ?: return
        try {
            stopRingtoneAndVibration()
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            activeRingtone = RingtoneManager.getRingtone(ctx, uri)?.apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    isLooping = true
                }
                play()
            }
        } catch (_: Exception) {}
        try {
            val pattern = longArrayOf(0, 600, 500, 600, 900)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v?.vibrate(VibrationEffect.createWaveform(pattern, 0))
                } else {
                    @Suppress("DEPRECATION")
                    v?.vibrate(pattern, 0)
                }
            }
        } catch (_: Exception) {}
    }

    private fun stopRingtoneAndVibration() {
        try { activeRingtone?.stop() } catch (_: Exception) {}
        activeRingtone = null
        val ctx = appContext ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.cancel()
            } else {
                @Suppress("DEPRECATION")
                val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                v?.cancel()
            }
        } catch (_: Exception) {}
    }

    // =========================================================================
    // 0.2s INSTANT PUSH-TO-TALK (PTT) TRANSMITTER + BROWSER INTERCOM BRIDGE
    // =========================================================================

    @SuppressLint("MissingPermission")
    fun startTalking(context: Context) {
        if (!_state.value.isRunning) start(context)
        if (_state.value.isTalking) return

        _state.update {
            val targetName = it.peers.firstOrNull { p -> p.id == it.selectedTargetId }?.roomLabel ?: "All Rooms"
            it.copy(isTalking = true, lastActivityNote = "Transmitting to $targetName...")
        }
        playChirp(highPitch = true)

        pttTxJob?.cancel()
        pttTxJob = scope.launch {
            var recorder: AudioRecord? = null
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            val adpcmState = AdpcmState()

            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(FRAME_SAMPLES * 4)

                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    _state.update { it.copy(isTalking = false, lastActivityNote = "Mic permission required") }
                    return@launch
                }

                try {
                    if (AcousticEchoCanceler.isAvailable()) {
                        aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                    }
                    if (NoiseSuppressor.isAvailable()) {
                        ns = NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
                    }
                } catch (_: Exception) {}

                recorder.startRecording()
                val pcm = ShortArray(FRAME_SAMPLES)
                val targetId = _state.value.selectedTargetId ?: "ALL"
                val senderLabel = _state.value.roomLabel

                while (isActive && _state.value.isTalking) {
                    val read = recorder.read(pcm, 0, FRAME_SAMPLES)
                    if (read <= 0) continue

                    val adpcm = encodeAdpcm(pcm, read, adpcmState)
                    val packetBytes = buildBinaryAudioPacket(localId, senderLabel, targetId, adpcm)
                    dispatchAudioPacket(packetBytes, targetId)

                    if (_outboundWebIntercom.subscriptionCount.value > 0) {
                        val half = read / 2
                        val pcm8 = ByteArray(half)
                        for (i in 0 until half) {
                            pcm8[i] = ((pcm[i * 2].toInt() shr 8) + 128).coerceIn(0, 255).toByte()
                        }
                        _outboundWebIntercom.tryEmit(
                            JSONObject().apply {
                                put("t", "ptt")
                                put("room", senderLabel)
                                put("d", Base64.encodeToString(pcm8, Base64.NO_WRAP))
                            }.toString()
                        )
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "PTT transmit ended: ${e.message}")
            } finally {
                try { aec?.release() } catch (_: Exception) {}
                try { ns?.release() } catch (_: Exception) {}
                try { recorder?.stop() } catch (_: Exception) {}
                try { recorder?.release() } catch (_: Exception) {}
                _state.update { it.copy(isTalking = false) }
            }
        }
    }

    fun stopTalking() {
        val wasTalking = _state.value.isTalking
        _state.update {
            it.copy(
                isTalking = false,
                lastActivityNote = if (wasTalking) "Over & out — listening" else it.lastActivityNote
            )
        }
        pttTxJob?.cancel()
        pttTxJob = null
        if (wasTalking) {
            playChirp(highPitch = false)
        }
    }

    /**
     * Allows a zero-install iPhone/Laptop browser connected to `/video` or `/ws-intercom`
     * to speak live into the Android 3-floor Intercom speakers AND rebroadcast across floors!
     */
    fun injectBrowserIntercomPcm8(senderRoom: String, pcm8Base64: String) {
        if (!_state.value.isRunning) return
        try {
            val pcm8 = Base64.decode(pcm8Base64, Base64.NO_WRAP)
            if (pcm8.isEmpty()) return
            // Upsample 8 kHz 8-bit unsigned -> 16 kHz 16-bit signed PCM
            val pcm16 = ShortArray(pcm8.size * 2)
            for (i in pcm8.indices) {
                val sample = (((pcm8[i].toInt() and 0xFF) - 128) shl 8).toShort()
                pcm16[i * 2] = sample
                pcm16[i * 2 + 1] = sample
            }
            if (_state.value.isAutoHearEnabled && !_state.value.isTalking) {
                val now = System.currentTimeMillis()
                if (now - lastIncomingBurstMs > 850L) {
                    acquireBriefAudioWakeLock()
                    playChirp(highPitch = true)
                }
                lastIncomingBurstMs = now
                synchronized(speakerLock) {
                    speakerTrack?.write(pcm16, 0, pcm16.size)
                }
                updateSpeakingUi("browser", "$senderRoom 🌐")
            }
            // Also rebroadcast over LAN multicast so other Android floors hear the browser guest!
            val adpcm = encodeAdpcm(pcm16, pcm16.size, AdpcmState())
            val packet = buildBinaryAudioPacket("web_$localId", "$senderRoom 🌐", "ALL", adpcm)
            dispatchAudioPacket(packet, "ALL")
        } catch (_: Exception) {}
    }

    private fun dispatchAudioPacket(packetBytes: ByteArray, targetId: String) {
        val sock = audioSocket ?: return
        try {
            if (targetId == "ALL") {
                val groupAddr = InetAddress.getByName(MULTICAST_GROUP)
                sock.send(DatagramPacket(packetBytes, packetBytes.size, groupAddr, AUDIO_PORT))
            }

            val unicastTargets = LinkedHashSet<String>()
            if (targetId == "ALL") {
                discoveredPeers.values.forEach { if (it.ip.isNotBlank()) unicastTargets.add(it.ip) }
                _state.value.manualHubIp.takeIf { it.isNotBlank() }?.let { unicastTargets.add(it) }
                MeshNetworkManager.wifiSocketManager?.activeConnections?.keys?.forEach { unicastTargets.add(it) }
                MeshNetworkManager.uiState.value.discoveredHostIp?.takeIf { it.isNotBlank() }?.let { unicastTargets.add(it) }
                MeshNetworkManager.uiState.value.favoriteDeviceIps.forEach { unicastTargets.add(it) }
            } else {
                discoveredPeers[targetId]?.ip?.takeIf { it.isNotBlank() }?.let { unicastTargets.add(it) }
            }

            val myIp = NetworkUtils.getLocalIpAddress()
            for (ip in unicastTargets) {
                if (ip == myIp || ip == "127.0.0.1") continue
                try {
                    val addr = InetAddress.getByName(ip)
                    sock.send(DatagramPacket(packetBytes, packetBytes.size, addr, AUDIO_PORT))
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }

    // =========================================================================
    // MULTI-LAYER LAN DISCOVERY (mDNS NsdManager + UDP Multicast + Direct Peers)
    // =========================================================================

    private fun startSocketsAndDiscovery(context: Context) {
        val group = InetAddress.getByName(MULTICAST_GROUP)

        // 1. Presence Beacon & Direct Ring Socket (:50022)
        beaconRxJob = scope.launch {
            try {
                val sock = MulticastSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(BEACON_PORT))
                    try { joinGroup(group) } catch (_: Exception) {}
                    try { broadcast = true } catch (_: Exception) {}
                }
                beaconSocket = sock
                val buf = ByteArray(2048)
                while (isActive) {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                    val senderIp = pkt.address?.hostAddress ?: ""
                    handleBeaconOrRing(text, senderIp)
                }
            } catch (e: Exception) {
                if (isActive) Log.w(TAG, "Intercom beacon RX stopped: ${e.message}")
            }
        }

        // 2. Presence Beacon Transmitter (every 2.5s)
        beaconTxJob = scope.launch {
            while (isActive) {
                try {
                    val myIp = getBestLanIp()
                    appContext?.let { ctx ->
                        val headset = detectHeadsetConnected(ctx)
                        if (headset != _state.value.isHeadsetConnected) {
                            _state.update { it.copy(isHeadsetConnected = headset) }
                            initSpeakerTrack()
                        }
                    }
                    val json = JSONObject().apply {
                        put("id", localId)
                        put("room", _state.value.roomLabel)
                        put("ip", myIp)
                        put("hear", _state.value.isAutoHearEnabled)
                        put("ch", computeChannelTagHex())
                    }.toString()
                    val data = json.toByteArray(Charsets.UTF_8)
                    beaconSocket?.let { sock ->
                        try {
                            sock.send(DatagramPacket(data, data.size, group, BEACON_PORT))
                        } catch (_: Exception) {}
                        try {
                            sock.send(DatagramPacket(data, data.size, InetAddress.getByName("255.255.255.255"), BEACON_PORT))
                        } catch (_: Exception) {}
                        val directIps = LinkedHashSet<String>()
                        _state.value.manualHubIp.takeIf { it.isNotBlank() }?.let { directIps.add(it) }
                        MeshNetworkManager.wifiSocketManager?.activeConnections?.keys?.forEach { directIps.add(it) }
                        MeshNetworkManager.uiState.value.discoveredHostIp?.takeIf { it.isNotBlank() }?.let { directIps.add(it) }
                        MeshNetworkManager.uiState.value.favoriteDeviceIps.forEach { directIps.add(it) }
                        for (ip in directIps) {
                            if (ip != myIp && ip.isNotBlank()) {
                                try {
                                    sock.send(DatagramPacket(data, data.size, InetAddress.getByName(ip), BEACON_PORT))
                                } catch (_: Exception) {}
                            }
                        }
                    }

                    val now = System.currentTimeMillis()
                    var changed = false
                    val it = discoveredPeers.entries.iterator()
                    while (it.hasNext()) {
                        if (now - it.next().value.lastSeenMs > 18_000L) {
                            it.remove()
                            changed = true
                        }
                    }
                    if (changed) publishPeers()
                } catch (_: Exception) {}
                delay(2500L)
            }
        }

        // 3. Real-Time Audio Receiver Socket (:50023)
        audioRxJob = scope.launch {
            try {
                val sock = MulticastSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(AUDIO_PORT))
                    try { joinGroup(group) } catch (_: Exception) {}
                }
                audioSocket = sock
                val buf = ByteArray(2048)
                while (isActive) {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    handleIncomingAudioPacket(pkt.data, pkt.length, pkt.address?.hostAddress ?: "")
                }
            } catch (e: Exception) {
                if (isActive) Log.w(TAG, "Intercom audio RX stopped: ${e.message}")
            }
        }

        // 4. Android NsdManager (mDNS / Zeroconf across multi-floor Wi-Fi routers)
        startNsd(context)
    }

    private fun handleBeaconOrRing(rawJson: String, packetIp: String) {
        try {
            val obj = JSONObject(rawJson)
            if (obj.has("ring")) {
                handleRingControl(obj, packetIp)
                return
            }
            val id = obj.optString("id")
            if (id.isBlank() || id == localId) return
            val remoteCh = obj.optString("ch", "open")
            val localCh = computeChannelTagHex()
            if (remoteCh != localCh) return
            val room = obj.optString("room", "Nearby Device").ifBlank { "Nearby Device" }
            val ip = packetIp.ifBlank { obj.optString("ip") }
            val hear = obj.optBoolean("hear", true)
            discoveredPeers[id] = IntercomRoomPeer(
                id = id,
                roomLabel = room,
                ip = ip,
                autoHear = hear,
                isHub = false,
                lastSeenMs = System.currentTimeMillis(),
                via = "Wi-Fi LAN"
            )
            publishPeers()
        } catch (_: Exception) {}
    }

    private fun handleIncomingAudioPacket(data: ByteArray, length: Int, senderIp: String) {
        if (length < 12) return
        val version = data[0]
        if (version != 0xA1.toByte() && version != 0xA2.toByte()) return
        if (!_state.value.isAutoHearEnabled || _state.value.isTalking) return

        var offset = 1
        val expectedTag = computeChannelTagBytes()
        val hasPasscode = _state.value.roomPasscode.isNotBlank()
        if (version == 0xA2.toByte()) {
            if (offset + 4 >= length) return
            for (i in 0 until 4) {
                if (data[offset + i] != expectedTag[i]) return
            }
            offset += 4
        } else if (hasPasscode) {
            return
        }

        val idLen = data[offset++].toInt() and 0xFF
        if (offset + idLen >= length) return
        val senderId = String(data, offset, idLen, Charsets.UTF_8)
        offset += idLen
        if (senderId == localId || senderId == "web_$localId") return

        val roomLen = data[offset++].toInt() and 0xFF
        if (offset + roomLen >= length) return
        val senderRoom = String(data, offset, roomLen, Charsets.UTF_8)
        offset += roomLen

        val targetLen = data[offset++].toInt() and 0xFF
        if (offset + targetLen >= length) return
        val targetId = String(data, offset, targetLen, Charsets.UTF_8)
        offset += targetLen

        if (targetId != "ALL" && targetId != localId) return

        if (senderIp.isNotBlank() && !discoveredPeers.containsKey(senderId)) {
            discoveredPeers[senderId] = IntercomRoomPeer(
                id = senderId,
                roomLabel = senderRoom,
                ip = senderIp,
                autoHear = true,
                lastSeenMs = System.currentTimeMillis(),
                via = "Direct"
            )
            publishPeers()
        }

        val now = System.currentTimeMillis()
        if (now - lastIncomingBurstMs > 850L) {
            acquireBriefAudioWakeLock()
            playChirp(highPitch = true)
        }
        lastIncomingBurstMs = now

        val adpcm = data.copyOfRange(offset, length)
        val pcm = decodeAdpcm(adpcm)
        synchronized(speakerLock) {
            speakerTrack?.write(pcm, 0, pcm.size)
        }

        // Mirror incoming floor voice to any connected browser guests on /video or /ws-intercom
        if (_outboundWebIntercom.subscriptionCount.value > 0 && pcm.size >= 2) {
            val half = pcm.size / 2
            val pcm8 = ByteArray(half)
            for (i in 0 until half) {
                pcm8[i] = ((pcm[i * 2].toInt() shr 8) + 128).coerceIn(0, 255).toByte()
            }
            _outboundWebIntercom.tryEmit(
                JSONObject().apply {
                    put("t", "ptt")
                    put("room", senderRoom)
                    put("d", Base64.encodeToString(pcm8, Base64.NO_WRAP))
                }.toString()
            )
        }

        updateSpeakingUi(senderId, senderRoom)
    }

    private fun updateSpeakingUi(senderId: String, senderRoom: String) {
        if (_state.value.activeIncomingRoom != senderRoom) {
            _state.update {
                it.copy(
                    activeIncomingSpeaker = senderId,
                    activeIncomingRoom = senderRoom,
                    lastActivityNote = "🔊 $senderRoom is speaking live"
                )
            }
        }
        uiResetJob?.cancel()
        uiResetJob = scope.launch {
            delay(750L)
            _state.update {
                it.copy(
                    activeIncomingSpeaker = null,
                    activeIncomingRoom = null,
                    lastActivityNote = "Last heard from $senderRoom"
                )
            }
        }
    }

    private fun getBestLanIp(): String {
        return NetworkUtils.getHotspotIp()?.takeIf { it.isNotBlank() }
            ?: NetworkUtils.getWifiIp()?.takeIf { it.isNotBlank() }
            ?: NetworkUtils.getLocalIpAddress()
    }

    private fun startNsd(context: Context) {
        try {
            val mgr = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = mgr
            registerNsdService(mgr)

            val discListener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {}
                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (serviceInfo.serviceName.endsWith("_$localId")) return
                    try {
                        @Suppress("DEPRECATION")
                        mgr.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(si: NsdServiceInfo, errorCode: Int) {}
                            override fun onServiceResolved(si: NsdServiceInfo) {
                                @Suppress("DEPRECATION")
                                val hostIp = si.host?.hostAddress ?: return
                                val parts = si.serviceName.split("_")
                                val peerId = parts.lastOrNull()?.takeIf { it.isNotBlank() } ?: hostIp
                                if (peerId == localId) return
                                val roomName = si.serviceName.removeSuffix("_$peerId").ifBlank { "Nearby Room" }
                                val existing = discoveredPeers[peerId]
                                discoveredPeers[peerId] = IntercomRoomPeer(
                                    id = peerId,
                                    roomLabel = roomName,
                                    ip = hostIp,
                                    autoHear = existing?.autoHear ?: true,
                                    isHub = existing?.isHub ?: false,
                                    lastSeenMs = System.currentTimeMillis(),
                                    via = "Router mDNS"
                                )
                                publishPeers()
                            }
                        })
                    } catch (_: Exception) {}
                }
                override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            }
            nsdDiscoveryListener = discListener
            mgr.discoverServices(NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discListener)
        } catch (e: Exception) {
            Log.w(TAG, "NSD init notice: ${e.message}")
        }
    }

    private fun registerNsdService(mgr: NsdManager) {
        try {
            val safeRoom = _state.value.roomLabel.replace(Regex("[^A-Za-z0-9 -]"), "").take(20).ifBlank { "Room" }
            val info = NsdServiceInfo().apply {
                serviceName = "${safeRoom}_$localId"
                serviceType = NSD_SERVICE_TYPE
                port = AUDIO_PORT
            }
            val regListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(nsdServiceInfo: NsdServiceInfo) {}
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceUnregistered(arg0: NsdServiceInfo) {}
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            }
            nsdRegListener = regListener
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, regListener)
        } catch (_: Exception) {}
    }

    private fun restartNsdRegistration() {
        val mgr = nsdManager ?: return
        try { nsdRegListener?.let { mgr.unregisterService(it) } } catch (_: Exception) {}
        registerNsdService(mgr)
    }

    private fun stopNsd() {
        val mgr = nsdManager ?: return
        try { nsdRegListener?.let { mgr.unregisterService(it) } } catch (_: Exception) {}
        try { nsdDiscoveryListener?.let { mgr.stopServiceDiscovery(it) } } catch (_: Exception) {}
        nsdRegListener = null
        nsdDiscoveryListener = null
    }

    private fun publishPeers() {
        val sorted = discoveredPeers.values.sortedBy { it.roomLabel.lowercase() }
        _state.update { it.copy(peers = sorted) }
    }

    private fun initSpeakerTrack() {
        synchronized(speakerLock) {
            releaseSpeakerTrackLocked()
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(FRAME_SAMPLES * 4)

                val audioUsage = if (_state.value.isHeadsetConnected) {
                    AudioAttributes.USAGE_VOICE_COMMUNICATION
                } else {
                    AudioAttributes.USAGE_MEDIA
                }

                speakerTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(audioUsage)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build().apply { play() }
            } catch (e: Exception) {
                Log.w(TAG, "Speaker track init notice: ${e.message}")
            }
        }
    }

    private fun releaseSpeakerTrack() {
        synchronized(speakerLock) { releaseSpeakerTrackLocked() }
    }

    private fun releaseSpeakerTrackLocked() {
        try { speakerTrack?.stop() } catch (_: Exception) {}
        try { speakerTrack?.release() } catch (_: Exception) {}
        speakerTrack = null
    }

    private fun playChirp(highPitch: Boolean) {
        scope.launch {
            try {
                val samples = (SAMPLE_RATE * 0.055).toInt()
                val buf = ShortArray(samples)
                val freq = if (highPitch) 1180.0 else 780.0
                for (i in 0 until samples) {
                    val env = if (i < 80) i / 80.0 else if (i > samples - 80) (samples - i) / 80.0 else 1.0
                    buf[i] = (sin(2.0 * PI * freq * i / SAMPLE_RATE) * 9000.0 * env).toInt().toShort()
                }
                synchronized(speakerLock) {
                    speakerTrack?.write(buf, 0, buf.size)
                }
            } catch (_: Exception) {}
        }
    }

    private fun acquireMulticastLock(context: Context) {
        try {
            val wm = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            if (multicastLock == null) {
                multicastLock = wm.createMulticastLock("AirChat:IntercomMulticast").apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) multicastLock?.acquire()
        } catch (e: Exception) {
            Log.w(TAG, "MulticastLock notice: ${e.message}")
        }
    }

    private fun releaseMulticastLock() {
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Exception) {}
    }

    private fun acquireBriefAudioWakeLock(durationMs: Long = 6000L) {
        try {
            val ctx = appContext ?: return
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (audioWakeLock == null) {
                audioWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AirChat:IntercomAudio")
            }
            audioWakeLock?.acquire(durationMs)
        } catch (_: Exception) {}
    }

    private fun buildBinaryAudioPacket(
        senderId: String,
        roomLabel: String,
        targetId: String,
        adpcm: ByteArray
    ): ByteArray {
        val tag = computeChannelTagBytes()
        val idB = senderId.toByteArray(Charsets.UTF_8).take(40).toByteArray()
        val rmB = roomLabel.toByteArray(Charsets.UTF_8).take(40).toByteArray()
        val tgB = targetId.toByteArray(Charsets.UTF_8).take(40).toByteArray()
        val out = ByteArray(1 + 4 + 1 + idB.size + 1 + rmB.size + 1 + tgB.size + adpcm.size)
        var pos = 0
        out[pos++] = 0xA2.toByte()
        System.arraycopy(tag, 0, out, pos, 4); pos += 4
        out[pos++] = idB.size.toByte()
        System.arraycopy(idB, 0, out, pos, idB.size); pos += idB.size
        out[pos++] = rmB.size.toByte()
        System.arraycopy(rmB, 0, out, pos, rmB.size); pos += rmB.size
        out[pos++] = tgB.size.toByte()
        System.arraycopy(tgB, 0, out, pos, tgB.size); pos += tgB.size
        System.arraycopy(adpcm, 0, out, pos, adpcm.size)
        return out
    }

    private class AdpcmState(var predictor: Int = 0, var index: Int = 0)
    private val INDEX_TABLE = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8)
    private val STEP_TABLE = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
        50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307,
        337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
        2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
        15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    )

    private fun encodeAdpcm(pcm: ShortArray, count: Int, state: AdpcmState): ByteArray {
        val out = ByteArray(3 + (count + 1) / 2)
        out[0] = (state.predictor and 0xFF).toByte()
        out[1] = ((state.predictor shr 8) and 0xFF).toByte()
        out[2] = state.index.toByte()
        var outPos = 3
        var high = false
        var cur = 0
        for (i in 0 until count) {
            var step = STEP_TABLE[state.index]
            var diff = pcm[i].toInt() - state.predictor
            var code = 0
            if (diff < 0) { code = 8; diff = -diff }
            var delta = step shr 3
            if (diff >= step) { code = code or 4; diff -= step; delta += step }
            step = step shr 1
            if (diff >= step) { code = code or 2; diff -= step; delta += step }
            step = step shr 1
            if (diff >= step) { code = code or 1; delta += step }
            state.predictor = (if ((code and 8) != 0) state.predictor - delta else state.predictor + delta).coerceIn(-32768, 32767)
            state.index = (state.index + INDEX_TABLE[code]).coerceIn(0, 88)
            if (!high) { cur = code and 0x0F; high = true }
            else { out[outPos++] = (cur or ((code and 0x0F) shl 4)).toByte(); high = false }
        }
        if (high && outPos < out.size) out[outPos] = cur.toByte()
        return out
    }

    private fun decodeAdpcm(data: ByteArray): ShortArray {
        if (data.size < 4) return ShortArray(0)
        var predictor = (data[0].toInt() and 0xFF) or (data[1].toInt() shl 8)
        var index = (data[2].toInt() and 0xFF).coerceIn(0, 88)
        val out = ShortArray((data.size - 3) * 2)
        var pos = 0
        for (i in 3 until data.size) {
            val b = data[i].toInt() and 0xFF
            for (shift in intArrayOf(0, 4)) {
                val code = (b ushr shift) and 0x0F
                val step = STEP_TABLE[index]
                var delta = step shr 3
                if ((code and 4) != 0) delta += step
                if ((code and 2) != 0) delta += step shr 1
                if ((code and 1) != 0) delta += step shr 2
                predictor = (if ((code and 8) != 0) predictor - delta else predictor + delta).coerceIn(-32768, 32767)
                index = (index + INDEX_TABLE[code]).coerceIn(0, 88)
                out[pos++] = predictor.toShort()
            }
        }
        return out
    }
}
