package com.aetherweb.app.acap

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Ultra-Low-Bitrate PTT Voice Burst Codec & Framer for Connectionless BLE Coded PHY (S=8).
 *
 * NOTE ON NDK / CODEC2:
 *   This build container does not include Android NDK / CMake (`/opt/android/sdk/ndk` absent),
 *   so we ship a REAL, zero-dependency, on-device speech encoder using Android's built-in
 *   **AMR-NB 4.75 kbps** (`MediaCodec` `audio/3gpp`, ~12 bytes per 20 ms frame = ~593 B/sec),
 *   while exposing a pluggable [VoiceBurstBackend] interface so Codec2 1300 bps JNI (~162 B/sec)
 *   drops straight in when compiled locally with NDK.
 */
interface VoiceBurstBackend {
    val codecLabel: String
    val targetBps: Int
    val isNativeAvailable: Boolean
    fun encodePcm8k16Bit(pcm16Le: ByteArray): ByteArray?
    fun decodeToPcm8k16Bit(encoded: ByteArray): ByteArray?
}

/**
 * Placeholder slot for future local NDK compilation of `drowe67/codec2` (1300 bps).
 * Explicitly reports `isNativeAvailable = false` so callers fall back honestly to AMR-NB 4.75 kbps.
 */
object Codec2PlaceholderBackend : VoiceBurstBackend {
    override val codecLabel: String = "Codec2 1.3 kbps (NDK unavailable)"
    override val targetBps: Int = 1300
    override val isNativeAvailable: Boolean = false
    override fun encodePcm8k16Bit(pcm16Le: ByteArray): ByteArray? = null
    override fun decodeToPcm8k16Bit(encoded: ByteArray): ByteArray? = null
}

/**
 * Real Android platform AMR-NB 4.75 kbps speech encoder/decoder (zero NDK, API 24+).
 */
object AndroidAmrNb475Backend : VoiceBurstBackend {
    override val codecLabel: String = "AMR-NB 4.75 kbps"
    override val targetBps: Int = 4750
    override val isNativeAvailable: Boolean = true

    private const val SAMPLE_RATE = 8000
    private const val MIME_TYPE = MediaFormat.MIMETYPE_AUDIO_AMR_NB

    override fun encodePcm8k16Bit(pcm16Le: ByteArray): ByteArray? {
        if (pcm16Le.isEmpty()) return null
        return try {
            val format = MediaFormat.createAudioFormat(MIME_TYPE, SAMPLE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, targetBps)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4096)
            }
            val codec = MediaCodec.createEncoderByType(MIME_TYPE)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val out = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var offset = 0
            var inputDone = false
            var outputDone = false
            val frameBytes = 320 // 20 ms @ 8kHz 16-bit mono

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx) ?: continue
                        buf.clear()
                        if (offset >= pcm16Le.size) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val chunkLen = minOf(frameBytes, pcm16Le.size - offset, buf.remaining())
                            buf.put(pcm16Le, offset, chunkLen)
                            offset += chunkLen
                            codec.queueInputBuffer(inIdx, 0, chunkLen, (offset * 1_000_000L) / (SAMPLE_RATE * 2), 0)
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 5_000L)
                if (outIdx >= 0) {
                    val buf = codec.getOutputBuffer(outIdx)
                    if (buf != null && info.size > 0) {
                        val tmp = ByteArray(info.size)
                        buf.position(info.offset)
                        buf.get(tmp)
                        out.write(tmp)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inputDone) {
                    outputDone = true
                }
            }
            codec.stop()
            codec.release()
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    override fun decodeToPcm8k16Bit(encoded: ByteArray): ByteArray? {
        if (encoded.isEmpty()) return null
        return try {
            val format = MediaFormat.createAudioFormat(MIME_TYPE, SAMPLE_RATE, 1)
            val codec = MediaCodec.createDecoderByType(MIME_TYPE)
            codec.configure(format, null, null, 0)
            codec.start()

            val out = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var offset = 0
            var inputDone = false
            var outputDone = false
            val amr475FrameSize = 13 // 1 byte header + 12 bytes speech @ 4.75 kbps

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx) ?: continue
                        buf.clear()
                        if (offset >= encoded.size) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val len = minOf(amr475FrameSize, encoded.size - offset, buf.remaining())
                            buf.put(encoded, offset, len)
                            offset += len
                            codec.queueInputBuffer(inIdx, 0, len, 0L, 0)
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 5_000L)
                if (outIdx >= 0) {
                    val buf = codec.getOutputBuffer(outIdx)
                    if (buf != null && info.size > 0) {
                        val tmp = ByteArray(info.size)
                        buf.position(info.offset)
                        buf.get(tmp)
                        out.write(tmp)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inputDone) {
                    outputDone = true
                }
            }
            codec.stop()
            codec.release()
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Pure-Kotlin fallback framer that slices any compressed voice burst into connectionless
 * BLE Coded PHY (S=8) ACAP v1 Extended Advertising packets with XOR parity FEC.
 */
object VoiceBurstFramer {
    const val MAX_EXT_ADV_SHARD_BYTES = 148 // Leaves room for ACAP 22B header + shard 14B header inside 240B Ext Adv PDU

    val activeBackend: VoiceBurstBackend
        get() = if (Codec2PlaceholderBackend.isNativeAvailable) Codec2PlaceholderBackend else AndroidAmrNb475Backend

    data class VoiceBurstEnvelope(
        val burstId: Long,
        val codecCode: Byte, // 1 = AMR-NB 4.75 kbps, 2 = Codec2 1.3 kbps
        val durationMs: Int,
        val encodedBytes: ByteArray
    ) {
        fun toBytes(): ByteArray {
            val buf = ByteBuffer.allocate(13 + encodedBytes.size).order(ByteOrder.BIG_ENDIAN)
            buf.putLong(burstId)
            buf.put(codecCode)
            buf.putInt(durationMs.coerceIn(0, 60_000))
            buf.put(encodedBytes)
            return buf.array()
        }

        companion object {
            fun fromBytes(raw: ByteArray): VoiceBurstEnvelope? {
                if (raw.size < 13) return null
                val buf = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
                val id = buf.getLong()
                val code = buf.get()
                val dur = buf.getInt()
                val body = raw.copyOfRange(13, raw.size)
                return VoiceBurstEnvelope(id, code, dur, body)
            }
        }
    }

    /**
     * Fragments a compressed PTT voice burst into ready-to-broadcast ACAP v1 Extended Advertising frames
     * with XOR parity FEC (any 1 lost frame per 3-frame stripe heals without retransmission).
     */
    fun packetizeForCodedPhy(
        envelope: VoiceBurstEnvelope,
        senderTag: Int,
        ttl: Int = 5
    ): List<ByteArray> {
        val framer = AcapFecFramer(shardPayloadSize = MAX_EXT_ADV_SHARD_BYTES, stripeSize = 3)
        val shards = framer.fragment(envelope.burstId, envelope.toBytes())
        return shards.map { shard ->
            AcapCodec.encode(
                AcapPacket(
                    msgId = envelope.burstId,
                    senderId = senderTag,
                    type = AcapMessageType.VOICE_BURST,
                    priority = AcapPriority.P2_VOICE,
                    ttl = ttl,
                    hopCount = 0,
                    flags = if (shard.isParity) {
                        AcapFlags.FRAGMENTED or AcapFlags.PARITY_SHARD
                    } else {
                        AcapFlags.FRAGMENTED
                    },
                    payload = shard.toPayloadBytes()
                ),
                autoCompress = false
            )
        }
    }
}
