package com.aetherweb.app.acap

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Collections

/**
 * Decodes and plays incoming connectionless ACAP v1 VOICE_BURST envelopes (AMR-NB 4.75 kbps /
 * future Codec2 1.3 kbps) via Android AudioTrack on a single background executor.
 *
 * Includes LRU burst-ID deduplication so multi-hop relays never echo the same voice clip twice.
 */
object VoiceBurstPlayer {
    private const val TAG = "VoiceBurstPlayer"
    private const val SAMPLE_RATE = 8000
    private const val MAX_SEEN_BURSTS = 64

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seenBurstIds = Collections.synchronizedSet(object : LinkedHashSet<Long>() {})

    private val _autoPlayEnabled = MutableStateFlow(true)
    val autoPlayEnabled: StateFlow<Boolean> = _autoPlayEnabled.asStateFlow()

    private val _rxBurstsCount = MutableStateFlow(0L)
    val rxBurstsCount: StateFlow<Long> = _rxBurstsCount.asStateFlow()

    private val _fecHealedBurstsCount = MutableStateFlow(0L)
    val fecHealedBurstsCount: StateFlow<Long> = _fecHealedBurstsCount.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _lastBurstSummary = MutableStateFlow("No bursts received yet")
    val lastBurstSummary: StateFlow<String> = _lastBurstSummary.asStateFlow()

    fun setAutoPlayEnabled(enabled: Boolean) {
        _autoPlayEnabled.value = enabled
    }

    /**
     * Records a reconstructed voice burst and optionally decodes + plays it aloud.
     * Returns true if this was a brand-new burst (not a duplicate relay copy).
     */
    fun onVoiceBurstReceived(
        envelope: VoiceBurstFramer.VoiceBurstEnvelope,
        healedByFec: Boolean
    ): Boolean {
        val isNew = synchronized(seenBurstIds) {
            val added = seenBurstIds.add(envelope.burstId)
            if (seenBurstIds.size > MAX_SEEN_BURSTS) {
                val oldest = seenBurstIds.iterator().next()
                seenBurstIds.remove(oldest)
            }
            added
        }
        if (!isNew) return false

        _rxBurstsCount.value += 1L
        if (healedByFec) _fecHealedBurstsCount.value += 1L
        val codecName = if (envelope.codecCode == 2.toByte()) "Codec2" else "AMR-NB 4.75k"
        _lastBurstSummary.value = "${envelope.durationMs} ms • ${envelope.encodedBytes.size}B • $codecName" +
            if (healedByFec) " (FEC healed)" else ""

        if (!_autoPlayEnabled.value) {
            Log.i(TAG, "Voice burst buffered (auto-play muted): ${_lastBurstSummary.value}")
            return true
        }

        scope.launch {
            playEnvelope(envelope)
        }
        return true
    }

    private fun playEnvelope(envelope: VoiceBurstFramer.VoiceBurstEnvelope) {
        val backend = if (envelope.codecCode == 2.toByte() && Codec2PlaceholderBackend.isNativeAvailable) {
            Codec2PlaceholderBackend
        } else {
            AndroidAmrNb475Backend
        }
        val pcmBytes = backend.decodeToPcm8k16Bit(envelope.encodedBytes)
        if (pcmBytes == null || pcmBytes.isEmpty()) {
            Log.w(TAG, "Failed to decode voice burst ${envelope.burstId} using ${backend.codecLabel}")
            return
        }

        var track: AudioTrack? = null
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3200)
            val bufSize = maxOf(minBuf, pcmBytes.size.coerceAtMost(64 * 1024))

            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            _isPlaying.value = true
            track.play()
            var offset = 0
            while (offset < pcmBytes.size) {
                val len = minOf(3200, pcmBytes.size - offset)
                val written = track.write(pcmBytes, offset, len)
                if (written <= 0) break
                offset += written
            }
            // Wait briefly for tail frames to drain from the audio buffer
            val tailMs = ((pcmBytes.size / 2) * 1000L / SAMPLE_RATE).coerceIn(60L, 1200L)
            Thread.sleep(tailMs)
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack playback error for burst ${envelope.burstId}: ${e.message}")
        } finally {
            _isPlaying.value = false
            try { track?.stop() } catch (_: Exception) {}
            try { track?.release() } catch (_: Exception) {}
        }
    }

    fun resetMetrics() {
        _rxBurstsCount.value = 0L
        _fecHealedBurstsCount.value = 0L
        _lastBurstSummary.value = "No bursts received yet"
    }
}
