package com.aetherweb.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

enum class AssistTransportMode {
    LOCAL_OFFLINE,
    GLOBAL_LOW_BAR
}

data class AssistPoint(val x: Float, val y: Float)

data class AssistStroke(
    val id: String = UUID.randomUUID().toString().take(8),
    val colorHex: String = "#00E676",
    val strokeWidthNorm: Float = 0.008f,
    val points: List<AssistPoint> = emptyList()
)

data class AssistLaser(
    val x: Float,
    val y: Float,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class VisualAssistState(
    val isActive: Boolean = false,
    val isMicEnabled: Boolean = false,
    val isSpeaking: Boolean = false,
    val isRemoteSpeaking: Boolean = false,
    val transportMode: AssistTransportMode = AssistTransportMode.LOCAL_OFFLINE,
    val roomCode: String = "",
    val photoBitmap: Bitmap? = null,
    val photoBase64: String? = null,
    val photoSizeKb: Int = 0,
    val strokes: List<AssistStroke> = emptyList(),
    val remoteLaser: AssistLaser? = null,
    val liveKbps: Float = 0f,
    val sessionTotalKb: Float = 0f,
    val codecLabel: String = "AMR-NB 5.9k",
    val connectedWebViewers: Int = 0,
    val statusNote: String = "Ready — Share a 25 KB photo & talk at 10 kbps"
)

/**
 * AirChat 10 kbps Voice + 25 KB Photo Visual Assist Engine (Zero External Dependencies).
 *
 * Replaces broken pixel-video streams in dead zones & 1-bar cellular areas:
 * 1. Voice: Native Android MediaCodec AMR-NB (audio/3gpp, 8 kHz, 5.9 kbps, 15 B/20 ms) +
 *    energy VAD (1-byte silence frames -> 0.4 kbps idle), with built-in IMA-ADPCM fallback.
 * 2. Visuals: Zero-permission PickVisualMedia photo downscaled & compressed to ~20-35 KB WebP
 *    sent once (chunked for UDP & Relay reliability), plus 2 kbps live vector ink & laser pointer.
 * 3. Transports: Dual-mode — Local Offline Wi-Fi UDP (:50014) + Zero-Install Browser (/assist)
 *    OR 1-Bar Global Relay (6-digit Room Code over CellularBridgeClient).
 */
object VisualAssistEngine {
    private const val TAG = "VisualAssistEngine"
    private const val UDP_PORT = 50014
    private const val SAMPLE_RATE = 8000
    private const val FRAME_SAMPLES = 160 // 20 ms at 8 kHz
    private const val AMR_BITRATE = 5900
    private const val MAX_PHOTO_DIM = 960
    private const val TARGET_PHOTO_BYTES = 34 * 1024

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val _state = MutableStateFlow(VisualAssistState())
    val state: StateFlow<VisualAssistState> = _state.asStateFlow()

    // Outbound JSON events pushed to connected /ws-assist browser viewers
    private val _outboundWebEvents = MutableSharedFlow<String>(extraBufferCapacity = 160)
    val outboundWebEvents: SharedFlow<String> = _outboundWebEvents.asSharedFlow()

    // Real byte telemetry counters
    private val windowBytes = AtomicLong(0L)
    private val sessionBytes = AtomicLong(0L)
    private val webViewerCount = AtomicInteger(0)

    private var udpSocket: DatagramSocket? = null
    private var udpListenJob: Job? = null
    private var relayCollectJob: Job? = null
    private var meterJob: Job? = null
    private var micJob: Job? = null

    private var audioTrack: AudioTrack? = null
    private var amrDecoder: MediaCodec? = null
    private val decoderLock = Any()

    // Reassembly buffer for chunked photos over UDP / Global Relay
    private data class PhotoAssembly(
        val totalChunks: Int,
        val chunks: Array<String?>,
        val createdAt: Long = System.currentTimeMillis()
    )
    private val photoAssemblies = ConcurrentHashMap<String, PhotoAssembly>()

    private val localClientId = UUID.randomUUID().toString().take(8)
    @Volatile private var remoteSpeechTimestamp = 0L

    // 400ms batched voice buffer for 1-bar Global Relay (~2.5 packets/sec instead of 50/sec!)
    private val voiceBatchLock = Any()
    private val voiceBatchFrames = mutableListOf<String>()
    @Volatile private var lastBatchFlushMs = 0L
    private const val NTFY_BASE_URL = "https://ntfy.sh"
    private val fallbackHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // streaming JSON SSE
        .retryOnConnectionFailure(true)
        .build()

    fun startSession(
        mode: AssistTransportMode,
        roomCode: String
    ) {
        val cleanCode = roomCode.trim().ifBlank {
            (100000..999999).random().toString()
        }
        stopSession(preservePhoto = true)

        windowBytes.set(0L)
        sessionBytes.set(0L)

        _state.update {
            it.copy(
                isActive = true,
                transportMode = mode,
                roomCode = cleanCode,
                statusNote = if (mode == AssistTransportMode.LOCAL_OFFLINE) {
                    "Offline Wi-Fi + /assist Browser Portal active"
                } else {
                    "1-Bar Global Room #$cleanCode active (400ms batched voice)"
                }
            )
        }

        initAudioPlayback()
        startBitrateMeter()

        if (mode == AssistTransportMode.LOCAL_OFFLINE) {
            startUdpListener()
        } else {
            startReliableNtfyCollector(cleanCode)
        }
    }

    fun stopSession(preservePhoto: Boolean = false) {
        stopMic()
        meterJob?.cancel()
        meterJob = null
        udpListenJob?.cancel()
        udpListenJob = null
        relayCollectJob?.cancel()
        relayCollectJob = null
        try { udpSocket?.close() } catch (_: Exception) {}
        udpSocket = null

        synchronized(voiceBatchLock) { voiceBatchFrames.clear() }
        releaseAudioPlayback()

        _state.update { prev ->
            prev.copy(
                isActive = false,
                isMicEnabled = false,
                isSpeaking = false,
                isRemoteSpeaking = false,
                liveKbps = 0f,
                remoteLaser = null,
                photoBitmap = if (preservePhoto) prev.photoBitmap else null,
                photoBase64 = if (preservePhoto) prev.photoBase64 else null,
                photoSizeKb = if (preservePhoto) prev.photoSizeKb else 0,
                strokes = if (preservePhoto) prev.strokes else emptyList(),
                statusNote = "Session ended"
            )
        }
    }

    fun updateConnectedWebViewers(count: Int) {
        val safe = count.coerceAtLeast(0)
        webViewerCount.set(safe)
        _state.update { it.copy(connectedWebViewers = safe) }
    }

    fun exportCatchupEvents(): List<String> {
        val st = _state.value
        val events = mutableListOf<String>()
        st.photoBase64?.let { b64 ->
            events.add(
                JSONObject().apply {
                    put("t", "photo")
                    put("b64", b64)
                    put("kb", st.photoSizeKb)
                }.toString()
            )
        }
        st.strokes.forEach { stroke ->
            events.add(strokeToJson(stroke).toString())
        }
        return events
    }

    /**
     * Handles interactive annotations or photo snapshots coming back from a connected
     * zero-install browser client on `/ws-assist`.
     */
    fun onBrowserClientMessage(rawJson: String) {
        try {
            val obj = JSONObject(rawJson)
            recordBytes(rawJson.length.toLong())
            applyIncomingControlJson(obj, reBroadcastToWeb = true, reBroadcastToPeers = true)
        } catch (_: Exception) {}
    }

    /**
     * Compresses a user-selected photo via Android's zero-permission Photo Picker into
     * a crisp ~20–35 KB WebP snapshot and syncs it to peers & browsers.
     */
    fun sharePhotoFromUri(context: Context, uri: Uri) {
        scope.launch {
            try {
                val resolver = context.contentResolver
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }

                val rawW = boundsOpts.outWidth.coerceAtLeast(1)
                val rawH = boundsOpts.outHeight.coerceAtLeast(1)
                var sample = 1
                while (rawW / (sample * 2) >= MAX_PHOTO_DIM || rawH / (sample * 2) >= MAX_PHOTO_DIM) {
                    sample *= 2
                }

                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val decoded = resolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, decodeOpts)
                } ?: return@launch

                val maxSide = maxOf(decoded.width, decoded.height)
                val scaled = if (maxSide > MAX_PHOTO_DIM) {
                    val ratio = MAX_PHOTO_DIM.toFloat() / maxSide.toFloat()
                    Bitmap.createScaledBitmap(
                        decoded,
                        (decoded.width * ratio).toInt().coerceAtLeast(1),
                        (decoded.height * ratio).toInt().coerceAtLeast(1),
                        true
                    ).also { if (it !== decoded) decoded.recycle() }
                } else {
                    decoded
                }

                @Suppress("DEPRECATION")
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    Bitmap.CompressFormat.WEBP
                }

                var bestBytes = ByteArray(0)
                for (q in listOf(56, 44, 34, 24, 16)) {
                    val baos = ByteArrayOutputStream()
                    scaled.compress(format, q, baos)
                    bestBytes = baos.toByteArray()
                    if (bestBytes.size <= TARGET_PHOTO_BYTES) break
                }

                val b64 = Base64.encodeToString(bestBytes, Base64.NO_WRAP)
                val kb = ((bestBytes.size + 1023) / 1024).coerceAtLeast(1)
                val displayBmp = BitmapFactory.decodeByteArray(bestBytes, 0, bestBytes.size) ?: scaled

                _state.update {
                    it.copy(
                        photoBitmap = displayBmp,
                        photoBase64 = b64,
                        photoSizeKb = kb,
                        strokes = emptyList(),
                        remoteLaser = null,
                        statusNote = "Synced $kb KB WebP photo — draw or point live"
                    )
                }

                // Emit full photo to browser viewers over WebSocket
                val webEvent = JSONObject().apply {
                    put("t", "photo")
                    put("b64", b64)
                    put("kb", kb)
                }.toString()
                _outboundWebEvents.tryEmit(webEvent)
                recordBytes(bestBytes.size.toLong())

                // Broadcast chunked photo to UDP or 1-Bar Global Relay peers
                broadcastPhotoChunks(b64, kb)
            } catch (e: Exception) {
                Log.w(TAG, "Photo compression error: ${e.message}")
                _state.update { it.copy(statusNote = "Could not load photo") }
            }
        }
    }

    fun sendLocalStroke(stroke: AssistStroke) {
        if (stroke.points.isEmpty()) return
        _state.update { it.copy(strokes = it.strokes + stroke) }
        val json = strokeToJson(stroke)
        broadcastControlJson(json)
    }

    fun sendLaser(x: Float, y: Float, active: Boolean) {
        val json = JSONObject().apply {
            put("t", "l")
            put("x", round3(x))
            put("y", round3(y))
            put("on", active)
        }
        broadcastControlJson(json)
    }

    fun undoLastStroke() {
        _state.update {
            if (it.strokes.isEmpty()) it else it.copy(strokes = it.strokes.dropLast(1))
        }
        broadcastControlJson(JSONObject().apply { put("t", "u") })
    }

    fun clearAllStrokes() {
        _state.update { it.copy(strokes = emptyList(), remoteLaser = null) }
        broadcastControlJson(JSONObject().apply { put("t", "c") })
    }

    // =========================================================================
    // 10 kbps VOICE PIPELINE (Built-in Android MediaCodec AMR-NB 5.9k + VAD)
    // =========================================================================

    @SuppressLint("MissingPermission")
    fun setMicEnabled(enabled: Boolean) {
        if (!enabled) {
            stopMic()
            return
        }
        if (micJob?.isActive == true) return
        _state.update { it.copy(isMicEnabled = true) }

        micJob = scope.launch {
            var recorder: AudioRecord? = null
            var encoder: MediaCodec? = null
            var useAmr = false
            var adpcmState = AdpcmState()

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
                    _state.update { it.copy(isMicEnabled = false, statusNote = "Microphone busy or permission needed") }
                    return@launch
                }

                // Try native hardware/platform AMR-NB encoder (5.9 kbps -> 15 bytes per 20ms!)
                try {
                    val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AMR_NB, SAMPLE_RATE, 1).apply {
                        setInteger(MediaFormat.KEY_BIT_RATE, AMR_BITRATE)
                        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME_SAMPLES * 2)
                    }
                    encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AMR_NB).apply {
                        configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        start()
                    }
                    useAmr = true
                    _state.update { it.copy(codecLabel = "AMR-NB 5.9k") }
                } catch (e: Exception) {
                    Log.w(TAG, "AMR-NB encoder unavailable, using ADPCM-8k fallback: ${e.message}")
                    encoder?.release()
                    encoder = null
                    useAmr = false
                    _state.update { it.copy(codecLabel = "ADPCM-8k VAD") }
                }

                recorder.startRecording()
                val pcmShort = ShortArray(FRAME_SAMPLES)
                val pcmBytes = ByteArray(FRAME_SAMPLES * 2)
                val bufferInfo = MediaCodec.BufferInfo()
                var hangoverFrames = 0
                var silentCounter = 0

                while (isActive && _state.value.isMicEnabled) {
                    val read = recorder.read(pcmShort, 0, FRAME_SAMPLES)
                    if (read <= 0) continue

                    // Energy-based Voice Activity Detection (VAD)
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = pcmShort[i].toDouble()
                        sumSq += s * s
                    }
                    val rms = sqrt(sumSq / read)
                    val activeSpeech = rms > 340.0
                    if (activeSpeech) {
                        hangoverFrames = 10 // 200 ms tail preservation
                    } else if (hangoverFrames > 0) {
                        hangoverFrames--
                    }
                    val speakingNow = hangoverFrames > 0
                    if (_state.value.isSpeaking != speakingNow) {
                        _state.update { it.copy(isSpeaking = speakingNow) }
                    }

                    if (!speakingNow) {
                        silentCounter++
                        // Send 1-byte comfort-silence heartbeat every 5 frames (~0.4 kbps)
                        if (silentCounter % 5 == 0) {
                            sendVoiceFrame(byteArrayOf(0x00))
                        }
                        continue
                    }

                    // Convert short PCM -> little-endian bytes
                    for (i in 0 until read) {
                        val v = pcmShort[i].toInt()
                        pcmBytes[i * 2] = (v and 0xFF).toByte()
                        pcmBytes[i * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
                    }

                    // If local browser viewers are connected on /ws-assist, also push ultra-light 8-bit PCM
                    if (webViewerCount.get() > 0) {
                        val pcm8 = ByteArray(read)
                        for (i in 0 until read) {
                            pcm8[i] = ((pcmShort[i].toInt() shr 8) + 128).coerceIn(0, 255).toByte()
                        }
                        val b64Web = Base64.encodeToString(pcm8, Base64.NO_WRAP)
                        _outboundWebEvents.tryEmit(
                            JSONObject().apply {
                                put("t", "a8")
                                put("d", b64Web)
                            }.toString()
                        )
                    }

                    if (useAmr && encoder != null) {
                        val inIdx = encoder.dequeueInputBuffer(5000L)
                        if (inIdx >= 0) {
                            val inBuf = encoder.getInputBuffer(inIdx)
                            inBuf?.clear()
                            inBuf?.put(pcmBytes, 0, read * 2)
                            encoder.queueInputBuffer(inIdx, 0, read * 2, System.nanoTime() / 1000L, 0)
                        }
                        var outIdx = encoder.dequeueOutputBuffer(bufferInfo, 5000L)
                        while (outIdx >= 0) {
                            val outBuf = encoder.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size > 0) {
                                val framed = ByteArray(bufferInfo.size + 1)
                                framed[0] = 0x01 // AMR-NB tag
                                outBuf.position(bufferInfo.offset)
                                outBuf.get(framed, 1, bufferInfo.size)
                                sendVoiceFrame(framed)
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                            outIdx = encoder.dequeueOutputBuffer(bufferInfo, 0L)
                        }
                    } else {
                        val encoded = encodeAdpcm(pcmShort, read, adpcmState)
                        val framed = ByteArray(encoded.size + 1)
                        framed[0] = 0x02 // ADPCM tag
                        System.arraycopy(encoded, 0, framed, 1, encoded.size)
                        sendVoiceFrame(framed)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Mic loop ended: ${e.message}")
            } finally {
                try { recorder?.stop() } catch (_: Exception) {}
                try { recorder?.release() } catch (_: Exception) {}
                try { encoder?.stop() } catch (_: Exception) {}
                try { encoder?.release() } catch (_: Exception) {}
                _state.update { it.copy(isMicEnabled = false, isSpeaking = false) }
            }
        }
    }

    fun stopMic() {
        _state.update { it.copy(isMicEnabled = false, isSpeaking = false) }
        micJob?.cancel()
        micJob = null
    }

    private fun initAudioPlayback() {
        synchronized(decoderLock) {
            releaseAudioPlaybackLocked()
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(FRAME_SAMPLES * 4)

                audioTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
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

                val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AMR_NB, SAMPLE_RATE, 1)
                amrDecoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AMR_NB).apply {
                    configure(fmt, null, null, 0)
                    start()
                }
            } catch (e: Exception) {
                Log.w(TAG, "AudioTrack / AMR decoder init notice: ${e.message}")
            }
        }
    }

    private fun releaseAudioPlayback() {
        synchronized(decoderLock) {
            releaseAudioPlaybackLocked()
        }
    }

    private fun releaseAudioPlaybackLocked() {
        try { amrDecoder?.stop() } catch (_: Exception) {}
        try { amrDecoder?.release() } catch (_: Exception) {}
        amrDecoder = null
        try { audioTrack?.stop() } catch (_: Exception) {}
        try { audioTrack?.release() } catch (_: Exception) {}
        audioTrack = null
    }

    private fun playDecodedVoiceFrame(framed: ByteArray) {
        if (framed.isEmpty()) return
        val tag = framed[0].toInt()
        if (tag == 0x00) {
            return // 1-byte VAD comfort silence
        }
        remoteSpeechTimestamp = System.currentTimeMillis()
        if (!_state.value.isRemoteSpeaking) {
            _state.update { it.copy(isRemoteSpeaking = true) }
        }

        synchronized(decoderLock) {
            val track = audioTrack ?: return
            if (tag == 0x01) {
                val dec = amrDecoder ?: return
                try {
                    val inIdx = dec.dequeueInputBuffer(4000L)
                    if (inIdx >= 0) {
                        val inBuf = dec.getInputBuffer(inIdx)
                        inBuf?.clear()
                        inBuf?.put(framed, 1, framed.size - 1)
                        dec.queueInputBuffer(inIdx, 0, framed.size - 1, System.nanoTime() / 1000L, 0)
                    }
                    val info = MediaCodec.BufferInfo()
                    var outIdx = dec.dequeueOutputBuffer(info, 4000L)
                    while (outIdx >= 0) {
                        val outBuf = dec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            val pcm = ByteArray(info.size)
                            outBuf.position(info.offset)
                            outBuf.get(pcm)
                            track.write(pcm, 0, pcm.size)
                        }
                        dec.releaseOutputBuffer(outIdx, false)
                        outIdx = dec.dequeueOutputBuffer(info, 0L)
                    }
                } catch (_: Exception) {}
            } else if (tag == 0x02 && framed.size > 4) {
                val pcm = decodeAdpcm(framed.copyOfRange(1, framed.size))
                track.write(pcm, 0, pcm.size)
            }
        }
    }

    // =========================================================================
    // DUAL TRANSPORT DISPATCH (Local Offline UDP :50014 + 1-Bar Global Relay)
    // =========================================================================

    private fun sendVoiceFrame(framed: ByteArray) {
        recordBytes(framed.size.toLong())
        val st = _state.value
        if (!st.isActive) return

        val b64 = Base64.encodeToString(framed, Base64.NO_WRAP)
        if (st.transportMode == AssistTransportMode.GLOBAL_LOW_BAR) {
            // Skip 1-byte silence frames on HTTP batch; flush speech in 400ms bursts (~20 frames = ~300 B)
            if (framed.size == 1 && framed[0] == 0x00.toByte()) {
                flushVoiceBatchIfReady(st.roomCode, force = true)
                return
            }
            val shouldFlush: Boolean
            synchronized(voiceBatchLock) {
                voiceBatchFrames.add(b64)
                val now = System.currentTimeMillis()
                shouldFlush = voiceBatchFrames.size >= 20 || (now - lastBatchFlushMs >= 420L && voiceBatchFrames.size >= 5)
            }
            if (shouldFlush) {
                flushVoiceBatchIfReady(st.roomCode, force = true)
            }
        } else {
            val pkt = JSONObject().apply {
                put("f", localClientId)
                put("t", "aud")
                put("d", b64)
            }.toString()
            sendUdpBroadcast(pkt)
        }
    }

    private fun flushVoiceBatchIfReady(roomCode: String, force: Boolean) {
        val batch: List<String>
        synchronized(voiceBatchLock) {
            if (voiceBatchFrames.isEmpty()) return
            if (!force && voiceBatchFrames.size < 20) return
            batch = voiceBatchFrames.toList()
            voiceBatchFrames.clear()
            lastBatchFlushMs = System.currentTimeMillis()
        }
        val payload = JSONObject().apply {
            put("f", localClientId)
            put("t", "audb")
            put("frames", JSONArray(batch))
        }.toString()
        publishToNtfyTopic(roomCode, payload)
    }

    private fun broadcastControlJson(json: JSONObject) {
        val raw = json.toString()
        recordBytes(raw.length.toLong())
        _outboundWebEvents.tryEmit(raw)

        val st = _state.value
        if (!st.isActive) return

        val wrapped = JSONObject(raw).apply { put("f", localClientId) }.toString()
        if (st.transportMode == AssistTransportMode.GLOBAL_LOW_BAR) {
            publishToNtfyTopic(st.roomCode, wrapped)
        } else {
            sendUdpBroadcast(wrapped)
        }
    }

    private fun broadcastPhotoChunks(base64: String, kb: Int) {
        val st = _state.value
        if (!st.isActive) return
        val photoId = UUID.randomUUID().toString().take(6)
        val chunkSize = if (st.transportMode == AssistTransportMode.GLOBAL_LOW_BAR) 12_000 else 1_100
        val chunks = base64.chunked(chunkSize)
        val total = chunks.size

        scope.launch {
            chunks.forEachIndexed { idx, part ->
                val obj = JSONObject().apply {
                    put("f", localClientId)
                    put("t", "pc")
                    put("id", photoId)
                    put("i", idx)
                    put("n", total)
                    put("kb", kb)
                    put("d", part)
                }
                val raw = obj.toString()
                if (st.transportMode == AssistTransportMode.GLOBAL_LOW_BAR) {
                    publishToNtfyTopic(st.roomCode, raw)
                    delay(120L)
                } else {
                    sendUdpBroadcast(raw)
                    delay(8L)
                }
            }
        }
    }

    private fun publishToNtfyTopic(roomCode: String, jsonBody: String) {
        scope.launch {
            val topic = "airchat_va_$roomCode"
            var delivered = false
            try {
                val url = "$NTFY_BASE_URL/$topic"
                val req = Request.Builder()
                    .url(url)
                    .post(jsonBody.toRequestBody("text/plain; charset=utf-8".toMediaType()))
                    .build()
                CellularBridgeClient.getOkHttpClient(fallbackHttpClient).newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        delivered = true
                        CellularBridgeClient.recordServedBytes(jsonBody.length.toLong(), isGuestRequest = false)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Direct ntfy unavailable, checking local Family SIM Hub: ${e.message}")
            }
            if (!delivered && FamilyHubManager.state.value.hasDiscoveredLocalHub) {
                FamilyHubManager.publishViaDiscoveredHub(topic, jsonBody)
            }
        }
    }

    private fun startReliableNtfyCollector(roomCode: String) {
        relayCollectJob?.cancel()
        val seenMsgIds = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
        relayCollectJob = scope.launch {
            val topic = "airchat_va_$roomCode"
            val url = "$NTFY_BASE_URL/$topic/json"
            fun processNtfyJsonLine(rawLine: String) {
                if (!rawLine.startsWith("{")) return
                try {
                    val outer = JSONObject(rawLine)
                    if (outer.optString("event") != "message") return
                    val ntfyId = outer.optString("id")
                    if (ntfyId.isNotBlank() && !seenMsgIds.add(ntfyId)) return
                    if (seenMsgIds.size > 400) seenMsgIds.clear()
                    val msgStr = outer.optString("message")
                    if (!msgStr.startsWith("{")) return
                    val inner = JSONObject(msgStr)
                    if (inner.optString("f") == localClientId) return
                    recordBytes(msgStr.length.toLong())
                    if (inner.optString("t") == "audb") {
                        val arr = inner.optJSONArray("frames") ?: return
                        for (i in 0 until arr.length()) {
                            val fB64 = arr.optString(i)
                            if (fB64.isNotEmpty()) {
                                playDecodedVoiceFrame(Base64.decode(fB64, Base64.NO_WRAP))
                            }
                        }
                    } else {
                        handleInboundEnvelope(inner)
                    }
                } catch (_: Exception) {}
            }

            while (isActive && _state.value.isActive && _state.value.transportMode == AssistTransportMode.GLOBAL_LOW_BAR) {
                try {
                    val req = Request.Builder().url(url).get().build()
                    val httpClient = CellularBridgeClient.getOkHttpClient(fallbackHttpClient)
                        .newBuilder()
                        .readTimeout(0, TimeUnit.MILLISECONDS)
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val body = resp.body ?: return@use
                        BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                            var line: String? = null
                            while (isActive && reader.readLine().also { line = it } != null) {
                                val rawLine = line?.trim() ?: continue
                                processNtfyJsonLine(rawLine)
                            }
                        }
                    }
                } catch (e: Exception) {
                    // Fallback for ₹0-SIM phones: poll through the 1-SIM Family Hub on home Wi-Fi!
                    if (FamilyHubManager.state.value.hasDiscoveredLocalHub) {
                        val polled = FamilyHubManager.pollViaDiscoveredHub(topic, "15s")
                        polled?.lineSequence()?.forEach { processNtfyJsonLine(it.trim()) }
                        delay(1600L)
                    } else {
                        Log.w(TAG, "1-bar ntfy stream reconnecting: ${e.message}")
                        delay(2000L)
                    }
                }
            }
        }
    }

    private fun startUdpListener() {
        udpListenJob = scope.launch {
            try {
                val sock = DatagramSocket(UDP_PORT).apply {
                    reuseAddress = true
                    broadcast = true
                }
                udpSocket = sock
                val buf = ByteArray(2048)
                while (isActive) {
                    val packet = DatagramPacket(buf, buf.size)
                    sock.receive(packet)
                    val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val obj = JSONObject(text)
                    if (obj.optString("f") == localClientId) continue
                    recordBytes(packet.length.toLong())
                    handleInboundEnvelope(obj)
                }
            } catch (e: Exception) {
                if (isActive) Log.w(TAG, "UDP Visual Assist listener stopped: ${e.message}")
            }
        }
    }

    private fun sendUdpBroadcast(payload: String) {
        scope.launch {
            try {
                val bytes = payload.toByteArray(Charsets.UTF_8)
                val sock = udpSocket ?: return@launch
                val targets = linkedSetOf("255.255.255.255")
                MeshNetworkManager.wifiSocketManager?.activeConnections?.keys?.forEach { targets.add(it) }
                MeshNetworkManager.uiState.value.discoveredHostIp?.takeIf { it.isNotBlank() }?.let { targets.add(it) }
                for (ip in targets) {
                    try {
                        val addr = InetAddress.getByName(ip)
                        sock.send(DatagramPacket(bytes, bytes.size, addr, UDP_PORT))
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }
    }

    private fun handleInboundEnvelope(obj: JSONObject) {
        when (obj.optString("t")) {
            "aud" -> {
                val data = obj.optString("d")
                if (data.isNotEmpty()) {
                    playDecodedVoiceFrame(Base64.decode(data, Base64.NO_WRAP))
                }
            }
            "pc" -> handlePhotoChunk(obj)
            else -> applyIncomingControlJson(obj, reBroadcastToWeb = true, reBroadcastToPeers = false)
        }
    }

    private fun handlePhotoChunk(obj: JSONObject) {
        val id = obj.optString("id")
        val idx = obj.optInt("i", -1)
        val total = obj.optInt("n", 0)
        val kb = obj.optInt("kb", 25)
        val part = obj.optString("d")
        if (id.isEmpty() || idx < 0 || total <= 0 || idx >= total) return

        val assembly = photoAssemblies.computeIfAbsent(id) {
            PhotoAssembly(total, arrayOfNulls(total))
        }
        assembly.chunks[idx] = part
        if (assembly.chunks.all { it != null }) {
            photoAssemblies.remove(id)
            val fullB64 = assembly.chunks.joinToString("") { it ?: "" }
            try {
                val bytes = Base64.decode(fullB64, Base64.NO_WRAP)
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
                val actualKb = ((bytes.size + 1023) / 1024).coerceAtLeast(1)
                _state.update {
                    it.copy(
                        photoBitmap = bmp,
                        photoBase64 = fullB64,
                        photoSizeKb = actualKb,
                        strokes = emptyList(),
                        remoteLaser = null,
                        statusNote = "Received $actualKb KB WebP photo"
                    )
                }
                _outboundWebEvents.tryEmit(
                    JSONObject().apply {
                        put("t", "photo")
                        put("b64", fullB64)
                        put("kb", actualKb)
                    }.toString()
                )
            } catch (_: Exception) {}
        }
    }

    private fun applyIncomingControlJson(
        obj: JSONObject,
        reBroadcastToWeb: Boolean,
        reBroadcastToPeers: Boolean
    ) {
        when (obj.optString("t")) {
            "s" -> {
                val id = obj.optString("id", UUID.randomUUID().toString().take(8))
                val color = obj.optString("c", "#00E676")
                val w = obj.optDouble("w", 0.008).toFloat()
                val ptsArr = obj.optJSONArray("pts") ?: return
                val pts = mutableListOf<AssistPoint>()
                for (i in 0 until ptsArr.length()) {
                    val p = ptsArr.optJSONArray(i) ?: continue
                    pts.add(AssistPoint(p.optDouble(0).toFloat(), p.optDouble(1).toFloat()))
                }
                if (pts.isNotEmpty()) {
                    val stroke = AssistStroke(id = id, colorHex = color, strokeWidthNorm = w, points = pts)
                    _state.update { prev ->
                        if (prev.strokes.any { it.id == id }) prev
                        else prev.copy(strokes = prev.strokes + stroke)
                    }
                    if (reBroadcastToWeb) _outboundWebEvents.tryEmit(obj.toString())
                    if (reBroadcastToPeers) broadcastControlJson(obj)
                }
            }
            "l" -> {
                val on = obj.optBoolean("on", true)
                val x = obj.optDouble("x", 0.5).toFloat()
                val y = obj.optDouble("y", 0.5).toFloat()
                _state.update {
                    it.copy(remoteLaser = if (on) AssistLaser(x, y) else null)
                }
                if (reBroadcastToWeb) _outboundWebEvents.tryEmit(obj.toString())
                if (reBroadcastToPeers) broadcastControlJson(obj)
            }
            "u" -> {
                _state.update { if (it.strokes.isEmpty()) it else it.copy(strokes = it.strokes.dropLast(1)) }
                if (reBroadcastToWeb) _outboundWebEvents.tryEmit(obj.toString())
                if (reBroadcastToPeers) broadcastControlJson(obj)
            }
            "c" -> {
                _state.update { it.copy(strokes = emptyList(), remoteLaser = null) }
                if (reBroadcastToWeb) _outboundWebEvents.tryEmit(obj.toString())
                if (reBroadcastToPeers) broadcastControlJson(obj)
            }
        }
    }

    private fun startBitrateMeter() {
        meterJob?.cancel()
        meterJob = scope.launch {
            while (isActive) {
                delay(1000L)
                val bytes = windowBytes.getAndSet(0L)
                val kbps = (bytes * 8f) / 1000f
                val totalKb = sessionBytes.get() / 1024f
                val now = System.currentTimeMillis()
                val remoteTalking = (now - remoteSpeechTimestamp) < 450L
                val laserExpired = _state.value.remoteLaser?.let { (now - it.updatedAtMs) > 1500L } == true
                _state.update {
                    it.copy(
                        liveKbps = kbps,
                        sessionTotalKb = totalKb,
                        isRemoteSpeaking = remoteTalking,
                        remoteLaser = if (laserExpired) null else it.remoteLaser
                    )
                }
            }
        }
    }

    private fun recordBytes(bytes: Long) {
        if (bytes <= 0L) return
        windowBytes.addAndGet(bytes)
        sessionBytes.addAndGet(bytes)
    }

    private fun strokeToJson(stroke: AssistStroke): JSONObject {
        val ptsArr = JSONArray()
        stroke.points.forEach { pt ->
            ptsArr.put(JSONArray().apply {
                put(round3(pt.x))
                put(round3(pt.y))
            })
        }
        return JSONObject().apply {
            put("t", "s")
            put("id", stroke.id)
            put("c", stroke.colorHex)
            put("w", round3(stroke.strokeWidthNorm))
            put("pts", ptsArr)
        }
    }

    private fun round3(v: Float): Double = kotlin.math.round(v * 1000.0) / 1000.0

    // =========================================================================
    // Built-in IMA-ADPCM Fallback Codec (0 External Dependencies)
    // =========================================================================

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
        var highNibble = false
        var currentByte = 0

        for (i in 0 until count) {
            val sample = pcm[i].toInt()
            var step = STEP_TABLE[state.index]
            var diff = sample - state.predictor
            var code = 0
            if (diff < 0) {
                code = 8
                diff = -diff
            }
            var delta = step shr 3
            if (diff >= step) { code = code or 4; diff -= step; delta += step }
            step = step shr 1
            if (diff >= step) { code = code or 2; diff -= step; delta += step }
            step = step shr 1
            if (diff >= step) { code = code or 1; delta += step }

            state.predictor = (if ((code and 8) != 0) state.predictor - delta else state.predictor + delta).coerceIn(-32768, 32767)
            state.index = (state.index + INDEX_TABLE[code]).coerceIn(0, 88)

            if (!highNibble) {
                currentByte = code and 0x0F
                highNibble = true
            } else {
                out[outPos++] = (currentByte or ((code and 0x0F) shl 4)).toByte()
                highNibble = false
            }
        }
        if (highNibble && outPos < out.size) {
            out[outPos] = currentByte.toByte()
        }
        return out
    }

    private fun decodeAdpcm(data: ByteArray): ShortArray {
        if (data.size < 4) return ShortArray(0)
        var predictor = (data[0].toInt() and 0xFF) or (data[1].toInt() shl 8)
        var index = (data[2].toInt() and 0xFF).coerceIn(0, 88)
        val nibbleCount = (data.size - 3) * 2
        val out = ShortArray(nibbleCount)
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
