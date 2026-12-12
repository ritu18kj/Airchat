package com.semstream.sdk

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/**
 * Transport callback interface so any Android app (EdTech, Telemedicine, Rural Telecom, Disaster)
 * can plug :semstream-sdk into its own WebSocket, Nostr Relay, UDP Mesh, or BLE layer.
 */
interface SemStreamTransport {
    fun sendFacePacket(packetBytes: ByteArray, webJson: String)
    fun sendAudioPacket(packetBytes: ByteArray, pcm16ForBrowser: ByteArray?)
    fun sendLectureEvent(event: LectureEvent)
}

enum class SemanticCallMode(val label: String) {
    LOOPBACK_LAB("Solo Proof Loopback"),
    LOCAL_MESH("Local Wi-Fi / Browser"),
    GLOBAL_RELAY_1BAR("1-Bar Global Relay")
}

data class SemanticCallState(
    val isActive: Boolean = false,
    val mode: SemanticCallMode = SemanticCallMode.LOOPBACK_LAB,
    val roomCode: String = "",
    val peerName: String = "Local Loopback",
    val isMicMuted: Boolean = false,
    val isCameraEnabled: Boolean = true,
    val simulatedPacketLossPercent: Int = 0, // 0%, 15%, 30% real drop test
    val avatarStyle: Int = 0,
    val paletteId: Int = 0,
    val localFaceFrame: SemanticFaceFrame = SemanticFaceFrame(),
    val remoteFaceFrame: SemanticFaceFrame = SemanticFaceFrame(),
    val lastPacketHexPreview: String = "",
    val metrics: BandwidthProofSnapshot = BandwidthProofSnapshot()
)

data class ClassroomBroadcastState(
    val isLive: Boolean = false,
    val isRecording: Boolean = false,
    val isMicEnabled: Boolean = true,
    val isTeacherFacePipEnabled: Boolean = false,
    val lectureTitle: String = "Physics — Chapter 1",
    val subject: String = "Science",
    val elapsedMs: Long = 0L,
    val connectedWebStudents: Int = 0,
    val boardState: VectorBoardState = VectorBoardState(),
    val metrics: BandwidthProofSnapshot = BandwidthProofSnapshot(),
    val savedLectures: List<AirLecMetadata> = emptyList(),
    val lastSavedLecture: AirLecMetadata? = null
)

/**
 * Public Entry-Point Facade for `:semstream-sdk`.
 *
 * Orchestrates:
 * 1. 10 kbps Semantic Video Calling (28B ML Kit face vectors + 5.9 kbps AMR-NB audio)
 * 2. 2.5 MB/hr Semantic Vector Classroom Live Streamer + `.airlec` Disk Recorder
 * 3. Real Byte-Level Bandwidth Proof Metering
 */
class SemStreamEngine(
    private val context: Context,
    private val transport: SemStreamTransport? = null
) {
    companion object {
        const val SEMANTIC_UDP_PORT = 50012
        const val MAGIC_UDP_FACE: Byte = 0x53 // 'S'
        const val MAGIC_UDP_AUDIO: Byte = 0x41 // 'A'
    }

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val callMeter = BandwidthProofMeter()
    private val classMeter = BandwidthProofMeter()
    private val callAudio = SemanticAudioPipeline()
    private val classAudio = SemanticAudioPipeline()
    private val browserDecodeCodec = SemanticAudioCodec()

    private val _callState = MutableStateFlow(SemanticCallState())
    val callState: StateFlow<SemanticCallState> = _callState.asStateFlow()

    private val _classroomState = MutableStateFlow(ClassroomBroadcastState())
    val classroomState: StateFlow<ClassroomBroadcastState> = _classroomState.asStateFlow()

    private val _outboundWebEvents = MutableSharedFlow<String>(extraBufferCapacity = 128)
    val outboundWebEvents: SharedFlow<String> = _outboundWebEvents.asSharedFlow()

    private var metricsJob: Job? = null
    private var udpRxJob: Job? = null
    private var udpSocket: DatagramSocket? = null
    private val isUdpRunning = AtomicBoolean(false)

    // Recording buffer for `.airlec` lectures
    private val recordedEvents = CopyOnWriteArrayList<LectureEvent>()
    private var classStartTimeMs = 0L
    private var nextStrokeId = 1
    @Volatile private var currentVoiceRms = 0f

    private val lecturesDir: File
        get() = File(context.filesDir, "airlec_lectures").apply { mkdirs() }

    init {
        refreshSavedLectures()
        startMetricsTicker()
    }

    private fun startMetricsTicker() {
        metricsJob?.cancel()
        metricsJob = scope.launch {
            while (isActive) {
                delay(1000L)
                if (_callState.value.isActive) {
                    callMeter.tick()
                    _callState.value = _callState.value.copy(metrics = callMeter.snapshot.value)
                }
                if (_classroomState.value.isLive) {
                    classMeter.tick()
                    val elapsed = (System.currentTimeMillis() - classStartTimeMs).coerceAtLeast(0L)
                    _classroomState.value = _classroomState.value.copy(
                        elapsedMs = elapsed,
                        metrics = classMeter.snapshot.value
                    )
                }
            }
        }
    }

    // =========================================================================
    // 1. 10 KBPS SEMANTIC VIDEO CALLING
    // =========================================================================

    fun startSemanticCall(
        mode: SemanticCallMode,
        roomCode: String = "",
        peerName: String = if (mode == SemanticCallMode.LOOPBACK_LAB) "Loopback Twin" else "Remote Peer"
    ) {
        callMeter.reset()
        _callState.value = _callState.value.copy(
            isActive = true,
            mode = mode,
            roomCode = roomCode,
            peerName = peerName,
            metrics = BandwidthProofSnapshot()
        )

        if (!_callState.value.isMicMuted) {
            startCallAudioCapture()
        }
        if (mode == SemanticCallMode.LOCAL_MESH) {
            startUdpReceiver()
        }
    }

    fun stopSemanticCall() {
        callAudio.stopCapture()
        callAudio.stopPlayback()
        stopUdpReceiver()
        currentVoiceRms = 0f
        _callState.value = _callState.value.copy(
            isActive = false,
            lastPacketHexPreview = ""
        )
    }

    fun setCallMuted(muted: Boolean) {
        _callState.value = _callState.value.copy(isMicMuted = muted)
        if (!_callState.value.isActive) return
        if (muted) {
            callAudio.stopCapture()
            currentVoiceRms = 0f
        } else {
            startCallAudioCapture()
        }
    }

    fun setCallCameraEnabled(enabled: Boolean) {
        _callState.value = _callState.value.copy(isCameraEnabled = enabled)
    }

    fun setSimulatedPacketLoss(percent: Int) {
        _callState.value = _callState.value.copy(simulatedPacketLossPercent = percent.coerceIn(0, 50))
    }

    fun setAvatarStyle(style: Int, palette: Int = _callState.value.paletteId) {
        _callState.value = _callState.value.copy(avatarStyle = style, paletteId = palette)
    }

    fun getVoiceRms(): Float = currentVoiceRms

    /**
     * Called by FaceSemanticAnalyzer on every extracted ML Kit frame (~15 FPS).
     * Encodes into exact 28-byte binary packet, meters real bytes, applies optional 2G loss stress test,
     * and dispatches to loopback / UDP / WebSocket / 1-bar relay.
     */
    fun onLocalFaceFrameExtracted(frame: SemanticFaceFrame) {
        val state = _callState.value
        val enriched = frame.copy(
            voiceRms = currentVoiceRms,
            avatarStyle = state.avatarStyle,
            paletteId = state.paletteId
        )

        if (state.isActive) {
            val encodedBytes = SemanticFaceCodec.encode(enriched)
            val hexPreview = encodedBytes.take(10).joinToString(" ") { "%02X".format(it) } + " … (${encodedBytes.size}B)"
            val dropChance = state.simulatedPacketLossPercent
            val dropped = dropChance > 0 && Random.nextInt(100) < dropChance

            callMeter.recordSemanticVisualPacket(encodedBytes.size, dropped = dropped)
            _callState.value = _callState.value.copy(
                localFaceFrame = enriched,
                lastPacketHexPreview = hexPreview
            )

            if (!dropped) {
                val webJson = SemanticFaceCodec.toWebJson(enriched)
                if (state.mode == SemanticCallMode.LOOPBACK_LAB) {
                    // Decode strictly from the 28-byte binary buffer to prove lossless semantic reconstruction
                    SemanticFaceCodec.decode(encodedBytes)?.let { decoded ->
                        _callState.value = _callState.value.copy(remoteFaceFrame = decoded)
                    }
                } else {
                    transport?.sendFacePacket(encodedBytes, webJson)
                    _outboundWebEvents.tryEmit(webJson)
                    if (state.mode == SemanticCallMode.LOCAL_MESH) {
                        sendUdpPacket(encodedBytes)
                    }
                }
            }
        }

        // Also feed teacher PIP if Vector Classroom is live with Face PIP enabled
        val cls = _classroomState.value
        if (cls.isLive && cls.isTeacherFacePipEnabled) {
            val encodedBytes = SemanticFaceCodec.encode(enriched)
            val ts = (System.currentTimeMillis() - classStartTimeMs).coerceAtLeast(0L)
            val event = LectureEvent.TeacherFace(ts, encodedBytes)
            ingestClassroomEvent(event)
        }
    }

    /**
     * Called when a remote peer's 28-byte face packet arrives from Relay, WebSocket, or UDP.
     */
    fun onRemoteFacePacketReceived(bytes: ByteArray) {
        val decoded = SemanticFaceCodec.decode(bytes) ?: return
        _callState.value = _callState.value.copy(remoteFaceFrame = decoded)
    }

    /**
     * Called when a remote peer's 15-byte AMR-NB audio packet arrives.
     */
    fun onRemoteAudioPacketReceived(bytes: ByteArray) {
        if (!_callState.value.isActive) return
        val rms = callAudio.playEncodedPacket(bytes)
        val remote = _callState.value.remoteFaceFrame
        _callState.value = _callState.value.copy(
            remoteFaceFrame = remote.copy(voiceRms = rms, isSpeaking = rms > 0.08f)
        )
    }

    private fun startCallAudioCapture() {
        val started = callAudio.startCapture(enableVad = true) { frame ->
            currentVoiceRms = frame.rmsNormalized
            val dropChance = _callState.value.simulatedPacketLossPercent
            val dropped = dropChance > 0 && Random.nextInt(100) < dropChance
            callMeter.setAudioCodecName(callAudio.activeCodecLabel)
            callMeter.recordAudioPacket(frame.bytes.size, dropped = dropped)

            if (!dropped) {
                val mode = _callState.value.mode
                if (mode == SemanticCallMode.LOOPBACK_LAB) {
                    // Don't blast speaker echo in loopback, just measure real AMR-NB roundtrip decode!
                    browserDecodeCodec.decodeToPcm20ms(frame.bytes)
                } else {
                    val pcmForBrowser = if (frame.isSpeech) browserDecodeCodec.decodeToPcm20ms(frame.bytes) else null
                    transport?.sendAudioPacket(frame.bytes, pcmForBrowser)
                    if (mode == SemanticCallMode.LOCAL_MESH) {
                        val udpFrame = ByteArray(1 + frame.bytes.size)
                        udpFrame[0] = MAGIC_UDP_AUDIO
                        System.arraycopy(frame.bytes, 0, udpFrame, 1, frame.bytes.size)
                        sendUdpPacket(udpFrame)
                    }
                }
            }
        }
        if (started) {
            callMeter.setAudioCodecName(callAudio.activeCodecLabel)
        }
    }

    // =========================================================================
    // 2. 2.5 MB/HR VECTOR CLASSROOM LIVE STREAMER & `.airlec` RECORDER
    // =========================================================================

    fun startClassroomBroadcast(
        title: String,
        subject: String,
        recordToDisk: Boolean = true,
        enableMic: Boolean = true
    ) {
        classMeter.reset()
        recordedEvents.clear()
        nextStrokeId = 1
        classStartTimeMs = System.currentTimeMillis()

        val initialSlide = LectureEvent.SlideChange(
            timestampMs = 0L,
            pageIndex = 0,
            title = title.ifBlank { "Live Class" },
            themeId = BoardTheme.CHALKBOARD.id
        )

        _classroomState.value = _classroomState.value.copy(
            isLive = true,
            isRecording = recordToDisk,
            isMicEnabled = enableMic,
            lectureTitle = title.ifBlank { "Live Class" },
            subject = subject.ifBlank { "General" },
            elapsedMs = 0L,
            boardState = VectorBoardState().applyEvent(initialSlide),
            metrics = BandwidthProofSnapshot()
        )
        recordedEvents.add(initialSlide)
        broadcastClassroomEvent(initialSlide)

        if (enableMic) {
            startClassroomAudioCapture()
        }
    }

    fun stopClassroomBroadcast(teacherName: String = "Teacher"): AirLecMetadata? {
        classAudio.stopCapture()
        val wasRecording = _classroomState.value.isRecording
        val title = _classroomState.value.lectureTitle
        val subject = _classroomState.value.subject
        val eventsSnapshot = recordedEvents.toList()

        var savedMeta: AirLecMetadata? = null
        if (wasRecording && eventsSnapshot.size > 1) {
            val safeName = title.lowercase().replace(Regex("[^a-z0-9]+"), "_").take(28).ifBlank { "lecture" }
            val outFile = File(lecturesDir, "${safeName}_${System.currentTimeMillis()}.airlec")
            savedMeta = AirLecContainer.save(outFile, title, subject, teacherName, eventsSnapshot)
            refreshSavedLectures()
        }

        _classroomState.value = _classroomState.value.copy(
            isLive = false,
            isRecording = false,
            lastSavedLecture = savedMeta
        )
        return savedMeta
    }

    fun toggleClassroomMic(enabled: Boolean) {
        _classroomState.value = _classroomState.value.copy(isMicEnabled = enabled)
        if (!_classroomState.value.isLive) return
        if (enabled) startClassroomAudioCapture() else classAudio.stopCapture()
    }

    fun toggleTeacherFacePip(enabled: Boolean) {
        _classroomState.value = _classroomState.value.copy(isTeacherFacePipEnabled = enabled)
    }

    fun updateConnectedWebStudents(count: Int) {
        _classroomState.value = _classroomState.value.copy(connectedWebStudents = count)
    }

    private fun startClassroomAudioCapture() {
        val started = classAudio.startCapture(enableVad = true) { frame ->
            currentVoiceRms = frame.rmsNormalized
            classMeter.setAudioCodecName(classAudio.activeCodecLabel)
            classMeter.recordAudioPacket(frame.bytes.size)
            val ts = (System.currentTimeMillis() - classStartTimeMs).coerceAtLeast(0L)
            val audioEv = LectureEvent.AudioPacket(ts, frame.bytes)
            if (_classroomState.value.isRecording) {
                recordedEvents.add(audioEv)
            }
            if (frame.isSpeech) {
                val pcm16 = browserDecodeCodec.decodeToPcm20ms(frame.bytes)
                val b64 = AirLecContainer.pcm16ToWebAudioBase64(pcm16)
                _outboundWebEvents.tryEmit("""{"t":"aud","d":"$b64"}""")
                transport?.sendAudioPacket(frame.bytes, pcm16)
            }
        }
        if (started) {
            classMeter.setAudioCodecName(classAudio.activeCodecLabel)
        }
    }

    // Board authoring helpers
    fun beginStroke(colorIndex: Int, widthNorm: Float, x: Float, y: Float): Int {
        val strokeId = nextStrokeId++
        val ts = if (_classroomState.value.isLive) (System.currentTimeMillis() - classStartTimeMs).coerceAtLeast(0L) else 0L
        val ev = LectureEvent.StrokeStart(
            timestampMs = ts,
            pageIndex = _classroomState.value.boardState.currentPageIndex,
            strokeId = strokeId,
            colorIndex = colorIndex,
            widthNorm = widthNorm,
            x = x.coerceIn(0f, 1f),
            y = y.coerceIn(0f, 1f)
        )
        ingestClassroomEvent(ev)
        return strokeId
    }

    fun appendStrokePoint(strokeId: Int, x: Float, y: Float) {
        val ts = if (_classroomState.value.isLive) (System.currentTimeMillis() - classStartTimeMs).coerceAtLeast(0L) else 0L
        val ev = LectureEvent.StrokePoint(
            timestampMs = ts,
            pageIndex = _classroomState.value.boardState.currentPageIndex,
            strokeId = strokeId,
            x = x.coerceIn(0f, 1f),
            y = y.coerceIn(0f, 1f)
        )
        ingestClassroomEvent(ev)
    }

    fun emitLaserPointer(x: Float, y: Float, active: Boolean) {
        val ts = if (_classroomState.value.isLive) (System.currentTimeMillis() - classStartTimeMs).coerceAtLeast(0L) else 0L
        val ev = LectureEvent.LaserPointer(
            timestampMs = ts,
            pageIndex = _classroomState.value.boardState.currentPageIndex,
            x = x.coerceIn(0f, 1f),
            y = y.coerceIn(0f, 1f),
            active = active
        )
        ingestClassroomEvent(ev)
    }

    fun addDiagramStamp(stamp: DiagramStampType, x: Float = 0.5f, y: Float = 0.45f, customLabel: String = stamp.formula) {
        val ts = if (_classroomState.value.isLive) (System.currentTimeMillis() - classStartTimeMs).coerceAtLeast(0L) else 0L
        val ev = LectureEvent.DiagramStamp(
            timestampMs = ts,
            pageIndex = _classroomState.value.boardState.currentPageIndex,
            stampId = stamp.id,
            x = x.coerceIn(0.1f, 0.9f),
            y = y.coerceIn(0.15f, 0.85f),
            customLabel = customLabel
        )
        ingestClassroomEvent(ev)
    }

    fun switchSlide(pageIndex: Int, title: String? = null, themeId: Int? = null) {
        val cur = _classroomState.value.boardState
        val targetExisting = cur.pages[pageIndex]
        val finalTitle = title ?: targetExisting?.title ?: "Board ${pageIndex + 1}"
        val finalTheme = themeId ?: targetExisting?.themeId ?: cur.activePage.themeId
        val ts = if (_classroomState.value.isLive) (System.currentTimeMillis() - classStartTimeMs).coerceAtLeast(0L) else 0L
        val ev = LectureEvent.SlideChange(ts, pageIndex, finalTitle, finalTheme)
        ingestClassroomEvent(ev)
    }

    fun clearOrUndo(isUndo: Boolean) {
        val ts = if (_classroomState.value.isLive) (System.currentTimeMillis() - classStartTimeMs).coerceAtLeast(0L) else 0L
        val ev = LectureEvent.ClearOrUndo(ts, _classroomState.value.boardState.currentPageIndex, isUndo)
        ingestClassroomEvent(ev)
    }

    private fun ingestClassroomEvent(ev: LectureEvent) {
        val newBoard = _classroomState.value.boardState.applyEvent(ev)
        _classroomState.value = _classroomState.value.copy(boardState = newBoard)

        if (_classroomState.value.isLive) {
            classMeter.recordSemanticVisualPacket(ev.wireByteSize())
            if (_classroomState.value.isRecording) {
                recordedEvents.add(ev)
            }
            broadcastClassroomEvent(ev)
        }
    }

    private fun broadcastClassroomEvent(ev: LectureEvent) {
        transport?.sendLectureEvent(ev)
        ev.toWebJson()?.let { _outboundWebEvents.tryEmit(it) }
    }

    /**
     * Snapshot of all board events so late-joining browser students instantly catch up
     * to the teacher's current slide and strokes with <5 KB initial sync!
     */
    fun exportCurrentBoardCatchupJson(): List<String> {
        return recordedEvents.filter { it !is LectureEvent.AudioPacket && it !is LectureEvent.LaserPointer }
            .mapNotNull { it.toWebJson() }
    }

    fun refreshSavedLectures() {
        val list = lecturesDir.listFiles { f -> f.extension.equals("airlec", ignoreCase = true) }
            ?.mapNotNull { AirLecContainer.readMetadataOnly(it) }
            ?.sortedByDescending { it.createdAtMs }
            ?: emptyList()
        _classroomState.value = _classroomState.value.copy(savedLectures = list)
    }

    fun deleteLecture(meta: AirLecMetadata) {
        try { File(meta.filePath).delete() } catch (_: Exception) {}
        refreshSavedLectures()
    }

    fun loadLecture(meta: AirLecMetadata): AirLecDocument? = AirLecContainer.load(File(meta.filePath))

    // =========================================================================
    // 3. LOCAL UDP FAST PATH FOR LOCAL MESH SEMANTIC CALLING
    // =========================================================================

    private fun startUdpReceiver() {
        if (isUdpRunning.getAndSet(true)) return
        udpRxJob = scope.launch(Dispatchers.IO) {
            try {
                val sock = DatagramSocket(SEMANTIC_UDP_PORT).apply {
                    broadcast = true
                    reuseAddress = true
                }
                udpSocket = sock
                val buf = ByteArray(512)
                val pkt = DatagramPacket(buf, buf.size)
                while (isActive && isUdpRunning.get()) {
                    sock.receive(pkt)
                    val len = pkt.length
                    if (len >= SemanticFaceCodec.PACKET_SIZE_BYTES && buf[0] == MAGIC_UDP_FACE) {
                        onRemoteFacePacketReceived(buf.copyOf(len))
                    } else if (len >= 2 && buf[0] == MAGIC_UDP_AUDIO) {
                        onRemoteAudioPacketReceived(buf.copyOfRange(1, len))
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun sendUdpPacket(bytes: ByteArray) {
        scope.launch(Dispatchers.IO) {
            try {
                val sock = udpSocket ?: DatagramSocket().also { it.broadcast = true; udpSocket = it }
                val packet = DatagramPacket(bytes, bytes.size, InetAddress.getByName("255.255.255.255"), SEMANTIC_UDP_PORT)
                sock.send(packet)
            } catch (_: Exception) {}
        }
    }

    private fun stopUdpReceiver() {
        isUdpRunning.set(false)
        udpRxJob?.cancel()
        udpRxJob = null
        try { udpSocket?.close() } catch (_: Exception) {}
        udpSocket = null
    }

    fun release() {
        metricsJob?.cancel()
        stopSemanticCall()
        classAudio.release()
        callAudio.release()
        browserDecodeCodec.release()
    }
}
