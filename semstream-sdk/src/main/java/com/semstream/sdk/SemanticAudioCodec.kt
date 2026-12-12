package com.semstream.sdk

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Ultra-Low-Bitrate Speech Codec for 1-bar cellular, rural classrooms, and BLE/mesh links.
 *
 * Uses Android's built-in hardware/platform AMR-NB codec (`audio/3gpp`, 8,000 Hz mono, 5.9 kbps)
 * producing ~15 bytes per 20ms speech frame (~6.0 kbps = 2.63 MB/hour).
 * Includes Voice Activity Detection (VAD) + DTX silence packets (1 byte per 20ms during pauses),
 * reducing real spoken lecture bandwidth to ~1.5–2.2 MB/hour.
 *
 * Gracefully falls back to 8 kHz 4-bit Narrowband ADPCM if a device/emulator declines AMR-NB.
 */
class SemanticAudioCodec {
    companion object {
        private const val TAG = "SemanticAudioCodec"
        const val SAMPLE_RATE = 8000
        const val FRAME_SAMPLES = 160 // 20ms at 8 kHz
        const val FRAME_PCM_BYTES = FRAME_SAMPLES * 2 // 320 bytes (16-bit PCM)
        const val TARGET_AMR_BITRATE = 5900 // 5.9 kbps -> 15 bytes/frame

        const val PACKET_TYPE_SILENCE: Byte = 0x00
        const val PACKET_TYPE_AMR_NB: Byte = 0x01
        const val PACKET_TYPE_ADPCM_NB: Byte = 0x02

        private val STEP_TABLE = intArrayOf(
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17,
            19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
            50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
            130, 143, 157, 173, 190, 209, 230, 253, 279, 307,
            337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
            876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
            2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358,
            5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
            15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
        )
        private val INDEX_TABLE = intArrayOf(
            -1, -1, -1, -1, 2, 4, 6, 8,
            -1, -1, -1, -1, 2, 4, 6, 8
        )
    }

    data class EncodedAudioFrame(
        val bytes: ByteArray,
        val rmsNormalized: Float,
        val isSpeech: Boolean
    )

    private var amrEncoder: MediaCodec? = null
    private var amrDecoder: MediaCodec? = null
    private var useAmrEncoder = false
    private var useAmrDecoder = false
    private var vadHangoverFrames = 0

    val activeCodecLabel: String
        get() = if (useAmrEncoder) "AMR-NB 5.9 kbps + VAD" else "NB-ADPCM 8kHz + VAD"

    @Synchronized
    fun initEncoder(): Boolean {
        releaseEncoder()
        return try {
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AMR_NB,
                SAMPLE_RATE,
                1
            ).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, TARGET_AMR_BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME_PCM_BYTES * 2)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AMR_NB)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            amrEncoder = codec
            useAmrEncoder = true
            Log.i(TAG, "Initialized Android AMR-NB 5.9 kbps encoder")
            true
        } catch (e: Exception) {
            Log.w(TAG, "AMR-NB encoder unavailable, using Narrowband ADPCM fallback: ${e.message}")
            useAmrEncoder = false
            false
        }
    }

    @Synchronized
    fun initDecoder(): Boolean {
        releaseDecoder()
        return try {
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AMR_NB,
                SAMPLE_RATE,
                1
            ).apply {
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 256)
            }
            val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AMR_NB)
            codec.configure(format, null, null, 0)
            codec.start()
            amrDecoder = codec
            useAmrDecoder = true
            Log.i(TAG, "Initialized Android AMR-NB decoder")
            true
        } catch (e: Exception) {
            Log.w(TAG, "AMR-NB decoder unavailable: ${e.message}")
            useAmrDecoder = false
            false
        }
    }

    /**
     * Encodes 320 bytes (20ms @ 8 kHz 16-bit PCM) into a 1-byte DTX packet (silence)
     * or ~16-byte AMR-NB packet (speech).
     */
    @Synchronized
    fun encodePcm20ms(pcmBytes: ByteArray, enableVad: Boolean = true): EncodedAudioFrame {
        val rms = computeRmsNormalized(pcmBytes)
        val isActiveSpeech = if (!enableVad) {
            true
        } else if (rms > 0.022f) {
            vadHangoverFrames = 15 // 300ms hangover after voice drops
            true
        } else if (vadHangoverFrames > 0) {
            vadHangoverFrames--
            true
        } else {
            false
        }

        if (!isActiveSpeech) {
            return EncodedAudioFrame(
                bytes = byteArrayOf(PACKET_TYPE_SILENCE),
                rmsNormalized = rms,
                isSpeech = false
            )
        }

        if (useAmrEncoder) {
            val encoded = encodeWithAmrNb(pcmBytes)
            if (encoded != null && encoded.isNotEmpty()) {
                val framed = ByteArray(1 + encoded.size)
                framed[0] = PACKET_TYPE_AMR_NB
                System.arraycopy(encoded, 0, framed, 1, encoded.size)
                return EncodedAudioFrame(framed, rms, true)
            }
        }

        val adpcm = encodeNarrowbandAdpcm(pcmBytes)
        val framed = ByteArray(1 + adpcm.size)
        framed[0] = PACKET_TYPE_ADPCM_NB
        System.arraycopy(adpcm, 0, framed, 1, adpcm.size)
        return EncodedAudioFrame(framed, rms, true)
    }

    /**
     * Decodes a semantic audio packet back into 320 bytes (20ms @ 8 kHz 16-bit PCM).
     */
    @Synchronized
    fun decodeToPcm20ms(packet: ByteArray): ByteArray {
        if (packet.isEmpty() || packet[0] == PACKET_TYPE_SILENCE) {
            return ByteArray(FRAME_PCM_BYTES)
        }
        val type = packet[0]
        val payload = packet.copyOfRange(1, packet.size)
        return when (type) {
            PACKET_TYPE_AMR_NB -> {
                if (!useAmrDecoder) initDecoder()
                decodeWithAmrNb(payload) ?: ByteArray(FRAME_PCM_BYTES)
            }
            PACKET_TYPE_ADPCM_NB -> decodeNarrowbandAdpcm(payload)
            else -> ByteArray(FRAME_PCM_BYTES)
        }
    }

    private fun encodeWithAmrNb(pcmBytes: ByteArray): ByteArray? {
        val codec = amrEncoder ?: return null
        return try {
            val inIdx = codec.dequeueInputBuffer(4000)
            if (inIdx >= 0) {
                val inBuf = codec.getInputBuffer(inIdx)
                inBuf?.clear()
                inBuf?.put(pcmBytes, 0, minOf(pcmBytes.size, FRAME_PCM_BYTES))
                codec.queueInputBuffer(inIdx, 0, minOf(pcmBytes.size, FRAME_PCM_BYTES), System.nanoTime() / 1000L, 0)
            }
            val info = MediaCodec.BufferInfo()
            val outIdx = codec.dequeueOutputBuffer(info, 8000)
            if (outIdx >= 0) {
                val outBuf = codec.getOutputBuffer(outIdx)
                val result = if (outBuf != null && info.size > 0) {
                    val data = ByteArray(info.size)
                    outBuf.position(info.offset)
                    outBuf.limit(info.offset + info.size)
                    outBuf.get(data)
                    data
                } else null
                codec.releaseOutputBuffer(outIdx, false)
                result
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "AMR-NB encode frame error, switching to fallback: ${e.message}")
            useAmrEncoder = false
            null
        }
    }

    private fun decodeWithAmrNb(amrPayload: ByteArray): ByteArray? {
        val codec = amrDecoder ?: return null
        return try {
            val inIdx = codec.dequeueInputBuffer(4000)
            if (inIdx >= 0) {
                val inBuf = codec.getInputBuffer(inIdx)
                inBuf?.clear()
                inBuf?.put(amrPayload)
                codec.queueInputBuffer(inIdx, 0, amrPayload.size, System.nanoTime() / 1000L, 0)
            }
            val info = MediaCodec.BufferInfo()
            val outIdx = codec.dequeueOutputBuffer(info, 8000)
            if (outIdx >= 0) {
                val outBuf = codec.getOutputBuffer(outIdx)
                val result = if (outBuf != null && info.size > 0) {
                    val data = ByteArray(info.size)
                    outBuf.position(info.offset)
                    outBuf.limit(info.offset + info.size)
                    outBuf.get(data)
                    data
                } else null
                codec.releaseOutputBuffer(outIdx, false)
                result
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "AMR-NB decode frame error: ${e.message}")
            null
        }
    }

    fun computeRmsNormalized(pcmBytes: ByteArray): Float {
        val samples = pcmBytes.size / 2
        if (samples <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until samples) {
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt() shl 8
            val s = (hi or lo).toShort().toDouble() / 32768.0
            sumSq += s * s
        }
        val rms = sqrt(sumSq / samples).toFloat()
        return (rms * 3.5f).coerceIn(0f, 1f)
    }

    /**
     * Decimated 2:1 4-bit IMA-ADPCM fallback (40 bytes per 20ms frame = 16 kbps).
     */
    private fun encodeNarrowbandAdpcm(pcmBytes: ByteArray): ByteArray {
        val rawSamples = pcmBytes.size / 2
        val decimatedCount = rawSamples / 2 // 4 kHz effective speech band
        val out = ByteArray((decimatedCount + 1) / 2)
        var predictor = 0
        var index = 0
        var outIdx = 0
        var lowNibble = 0
        var isLow = true

        for (i in 0 until decimatedCount) {
            val base = i * 4
            val s = ((pcmBytes[base + 1].toInt() shl 8) or (pcmBytes[base].toInt() and 0xFF)).toShort().toInt()
            val step = STEP_TABLE[index]
            var diff = s - predictor
            var delta = 0
            if (diff < 0) {
                delta = 8
                diff = -diff
            }
            var vpdiff = step shr 3
            if (diff >= step) {
                delta = delta or 4
                diff -= step
                vpdiff += step
            }
            if (diff >= (step shr 1)) {
                delta = delta or 2
                diff -= (step shr 1)
                vpdiff += (step shr 1)
            }
            if (diff >= (step shr 2)) {
                delta = delta or 1
                vpdiff += (step shr 2)
            }
            predictor = (if ((delta and 8) != 0) predictor - vpdiff else predictor + vpdiff).coerceIn(-32768, 32767)
            index = (index + INDEX_TABLE[delta]).coerceIn(0, 88)
            if (isLow) {
                lowNibble = delta and 0x0F
                isLow = false
            } else {
                out[outIdx++] = ((delta shl 4) or lowNibble).toByte()
                isLow = true
            }
        }
        if (!isLow && outIdx < out.size) out[outIdx] = lowNibble.toByte()
        return out
    }

    private fun decodeNarrowbandAdpcm(data: ByteArray): ByteArray {
        val decimatedSamples = data.size * 2
        val pcm = ByteArray(decimatedSamples * 4)
        var predictor = 0
        var prevPredictor = 0
        var index = 0
        var outIdx = 0

        fun stepSample(delta: Int): Int {
            val step = STEP_TABLE[index]
            var vpdiff = step shr 3
            if ((delta and 4) != 0) vpdiff += step
            if ((delta and 2) != 0) vpdiff += (step shr 1)
            if ((delta and 1) != 0) vpdiff += (step shr 2)
            predictor = (if ((delta and 8) != 0) predictor - vpdiff else predictor + vpdiff).coerceIn(-32768, 32767)
            index = (index + INDEX_TABLE[delta]).coerceIn(0, 88)
            return predictor
        }

        fun writeSample(sample: Int) {
            if (outIdx + 1 < pcm.size) {
                pcm[outIdx++] = (sample and 0xFF).toByte()
                pcm[outIdx++] = ((sample shr 8) and 0xFF).toByte()
            }
        }

        for (b in data) {
            val v = b.toInt() and 0xFF
            val s1 = stepSample(v and 0x0F)
            writeSample((prevPredictor + s1) / 2)
            writeSample(s1)
            prevPredictor = s1

            val s2 = stepSample((v shr 4) and 0x0F)
            writeSample((prevPredictor + s2) / 2)
            writeSample(s2)
            prevPredictor = s2
        }
        return pcm
    }

    @Synchronized
    fun releaseEncoder() {
        try { amrEncoder?.stop() } catch (_: Exception) {}
        try { amrEncoder?.release() } catch (_: Exception) {}
        amrEncoder = null
        useAmrEncoder = false
    }

    @Synchronized
    fun releaseDecoder() {
        try { amrDecoder?.stop() } catch (_: Exception) {}
        try { amrDecoder?.release() } catch (_: Exception) {}
        amrDecoder = null
        useAmrDecoder = false
    }

    fun release() {
        releaseEncoder()
        releaseDecoder()
    }
}

/**
 * Real 8 kHz AudioRecord + AMR-NB capture streamer & AudioTrack playback helper.
 */
class SemanticAudioPipeline(
    private val codec: SemanticAudioCodec = SemanticAudioCodec()
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val isCapturing = AtomicBoolean(false)
    private var captureJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null

    val activeCodecLabel: String get() = codec.activeCodecLabel

    @SuppressLint("MissingPermission")
    fun startCapture(
        enableVad: Boolean = true,
        onFrame: (SemanticAudioCodec.EncodedAudioFrame) -> Unit
    ): Boolean {
        if (isCapturing.get()) return true
        codec.initEncoder()
        val minBuf = AudioRecord.getMinBufferSize(
            SemanticAudioCodec.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SemanticAudioCodec.FRAME_PCM_BYTES * 4)

        return try {
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SemanticAudioCodec.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                return false
            }
            audioRecord = recorder
            isCapturing.set(true)
            recorder.startRecording()

            captureJob = scope.launch {
                val frameBuf = ByteArray(SemanticAudioCodec.FRAME_PCM_BYTES)
                while (isActive && isCapturing.get()) {
                    var offset = 0
                    while (offset < frameBuf.size && isCapturing.get()) {
                        val read = recorder.read(frameBuf, offset, frameBuf.size - offset)
                        if (read <= 0) break
                        offset += read
                    }
                    if (offset == frameBuf.size) {
                        val encoded = codec.encodePcm20ms(frameBuf, enableVad)
                        onFrame(encoded)
                    }
                }
            }
            true
        } catch (e: Exception) {
            Log.e("SemanticAudioPipeline", "Failed to start AudioRecord: ${e.message}")
            isCapturing.set(false)
            false
        }
    }

    fun stopCapture() {
        isCapturing.set(false)
        captureJob?.cancel()
        captureJob = null
        try { audioRecord?.stop() } catch (_: Exception) {}
        try { audioRecord?.release() } catch (_: Exception) {}
        audioRecord = null
    }

    @Synchronized
    fun ensurePlaybackStarted() {
        if (audioTrack != null) return
        codec.initDecoder()
        val minBuf = AudioTrack.getMinBufferSize(
            SemanticAudioCodec.SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SemanticAudioCodec.FRAME_PCM_BYTES * 4)

        try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SemanticAudioCodec.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()
            audioTrack = track
        } catch (e: Exception) {
            Log.e("SemanticAudioPipeline", "AudioTrack init failed: ${e.message}")
        }
    }

    fun playEncodedPacket(packet: ByteArray): Float {
        ensurePlaybackStarted()
        val pcm = codec.decodeToPcm20ms(packet)
        try {
            audioTrack?.write(pcm, 0, pcm.size)
        } catch (_: Exception) {}
        return codec.computeRmsNormalized(pcm)
    }

    @Synchronized
    fun stopPlayback() {
        try { audioTrack?.pause() } catch (_: Exception) {}
        try { audioTrack?.flush() } catch (_: Exception) {}
        try { audioTrack?.release() } catch (_: Exception) {}
        audioTrack = null
    }

    fun release() {
        stopCapture()
        stopPlayback()
        codec.release()
    }
}
