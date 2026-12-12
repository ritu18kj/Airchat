package com.semstream.sdk

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Real, measured byte-level telemetry comparing live Semantic Streaming against
 * standard H.264 pixel streaming (720p @ 1,200 kbps and 360p @ 450 kbps).
 *
 * Every counter increments strictly from actual serialized bytes transmitted or recorded.
 */
data class BandwidthProofSnapshot(
    val faceOrVectorKbps: Float = 0f,
    val audioKbps: Float = 0f,
    val totalKbps: Float = 0f,
    val projectedMbPerHour: Float = 0f,
    val totalBytesMeasured: Long = 0L,
    val totalFramesMeasured: Long = 0L,
    val framesPerSecond: Int = 0,
    val lastFacePacketBytes: Int = 0,
    val lastAudioPacketBytes: Int = 0,
    val compressionVs720p: Int = 0,
    val compressionVs360p: Int = 0,
    val worksOn2GEdge: Boolean = true,
    val activeAudioCodec: String = "AMR-NB 5.9 kbps",
    val droppedPacketCount: Long = 0L,
    val totalPacketsAttempted: Long = 0L
) {
    val packetLossPercent: Int
        get() = if (totalPacketsAttempted <= 0L) 0
        else ((droppedPacketCount * 100L) / totalPacketsAttempted).toInt().coerceIn(0, 100)

    val h264MbPerHour720p: Float get() = 540f // 1,200 kbps * 3600 / 8 / 1024
    val h264MbPerHour360p: Float get() = 202.5f // 450 kbps * 3600 / 8 / 1024
}

class BandwidthProofMeter {
    private val windowFaceOrVectorBytes = AtomicLong(0L)
    private val windowAudioBytes = AtomicLong(0L)
    private val windowFrames = AtomicLong(0L)
    private val totalBytes = AtomicLong(0L)
    private val totalFrames = AtomicLong(0L)
    private val attemptedPackets = AtomicLong(0L)
    private val droppedPackets = AtomicLong(0L)

    @Volatile private var lastFaceBytes = 0
    @Volatile private var lastAudioBytes = 0
    @Volatile private var activeAudioCodecName = "AMR-NB 5.9 kbps"
    @Volatile private var lastFlushTimeMs = System.currentTimeMillis()

    private val _snapshot = MutableStateFlow(BandwidthProofSnapshot())
    val snapshot: StateFlow<BandwidthProofSnapshot> = _snapshot.asStateFlow()

    fun setAudioCodecName(name: String) {
        activeAudioCodecName = name
    }

    fun recordSemanticVisualPacket(bytes: Int, dropped: Boolean = false) {
        attemptedPackets.incrementAndGet()
        if (dropped) {
            droppedPackets.incrementAndGet()
            return
        }
        lastFaceBytes = bytes
        windowFaceOrVectorBytes.addAndGet(bytes.toLong())
        windowFrames.incrementAndGet()
        totalBytes.addAndGet(bytes.toLong())
        totalFrames.incrementAndGet()
    }

    fun recordAudioPacket(bytes: Int, dropped: Boolean = false) {
        attemptedPackets.incrementAndGet()
        if (dropped) {
            droppedPackets.incrementAndGet()
            return
        }
        lastAudioBytes = bytes
        windowAudioBytes.addAndGet(bytes.toLong())
        totalBytes.addAndGet(bytes.toLong())
    }

    /**
     * Call periodically (e.g. every 1000ms) to flush rolling window into StateFlow.
     */
    fun tick() {
        val now = System.currentTimeMillis()
        val elapsedMs = max(250L, now - lastFlushTimeMs)
        lastFlushTimeMs = now

        val visualB = windowFaceOrVectorBytes.getAndSet(0L)
        val audioB = windowAudioBytes.getAndSet(0L)
        val frames = windowFrames.getAndSet(0L)

        val seconds = elapsedMs / 1000f
        val visualKbps = (visualB * 8f) / (1000f * seconds)
        val audioKbps = (audioB * 8f) / (1000f * seconds)
        val totalKbps = visualKbps + audioKbps
        val mbPerHour = (totalKbps * 3600f) / (8f * 1024f)

        val ratio720 = if (totalKbps > 0.1f) (1200f / totalKbps).roundToInt() else 0
        val ratio360 = if (totalKbps > 0.1f) (450f / totalKbps).roundToInt() else 0

        _snapshot.value = BandwidthProofSnapshot(
            faceOrVectorKbps = visualKbps,
            audioKbps = audioKbps,
            totalKbps = totalKbps,
            projectedMbPerHour = mbPerHour,
            totalBytesMeasured = totalBytes.get(),
            totalFramesMeasured = totalFrames.get(),
            framesPerSecond = (frames / seconds).roundToInt(),
            lastFacePacketBytes = lastFaceBytes,
            lastAudioPacketBytes = lastAudioBytes,
            compressionVs720p = ratio720,
            compressionVs360p = ratio360,
            worksOn2GEdge = totalKbps <= 32f,
            activeAudioCodec = activeAudioCodecName,
            droppedPacketCount = droppedPackets.get(),
            totalPacketsAttempted = attemptedPackets.get()
        )
    }

    fun reset() {
        windowFaceOrVectorBytes.set(0L)
        windowAudioBytes.set(0L)
        windowFrames.set(0L)
        totalBytes.set(0L)
        totalFrames.set(0L)
        attemptedPackets.set(0L)
        droppedPackets.set(0L)
        lastFaceBytes = 0
        lastAudioBytes = 0
        lastFlushTimeMs = System.currentTimeMillis()
        _snapshot.value = BandwidthProofSnapshot(activeAudioCodec = activeAudioCodecName)
    }
}
