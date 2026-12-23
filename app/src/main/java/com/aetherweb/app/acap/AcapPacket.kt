package com.aetherweb.app.acap

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * AirChat Adaptive Protocol (ACAP v1) — Compact binary wire specification.
 *
 * Fixed 22-byte header (replaces ~200+ byte JSON envelopes on BLE/LoRa/weak Wi-Fi):
 *   Byte  0      : Magic + Version ((0xA << 4) | 0x1 = 0xA1)
 *   Byte  1      : Flags (bit0=Compressed, bit1=Encrypted, bit2=Fragmented, bit3=Parity, bit4=DtnCarry, bit5=AckRequired)
 *   Byte  2      : Message Type (enum code)
 *   Byte  3      : Priority Lane (0=SOS .. 4=Bulk)
 *   Bytes 4..11  : Message ID (64-bit truncated hash/nonce — 8 bytes vs 36-char UUID)
 *   Bytes 12..15 : Sender ID (32-bit node hash)
 *   Byte  16     : TTL remaining (0..255)
 *   Byte  17     : Hop count (0..255)
 *   Bytes 18..19 : Payload length (UInt16, max 65535 bytes)
 *   Bytes 20..21 : Header+Payload CRC-16/CCITT-FALSE checksum
 */
enum class AcapPriority(val code: Byte, val label: String) {
    P0_SOS(0, "SOS"),
    P1_CONTROL(1, "Control"),
    P2_VOICE(2, "Voice"),
    P3_TEXT_DTN(3, "Text/DTN"),
    P4_BULK(4, "Bulk");

    companion object {
        fun fromCode(code: Byte): AcapPriority =
            entries.firstOrNull { it.code == code } ?: P3_TEXT_DTN
    }
}

enum class AcapMessageType(val code: Byte, val label: String) {
    TEXT(0x01, "Text"),
    SOS_BEACON(0x02, "SOS"),
    ACK(0x03, "ACK"),
    NACK(0x04, "NACK"),
    DTN_SUMMARY(0x05, "DTN Sync"),
    LINK_PROBE(0x06, "Probe"),
    VOICE_BURST(0x07, "Voice Burst"),
    CLUSTER_BEACON(0x08, "Cluster"),
    FRAGMENT(0x09, "Fragment");

    companion object {
        fun fromCode(code: Byte): AcapMessageType =
            entries.firstOrNull { it.code == code } ?: TEXT
    }
}

enum class RadioTier(val code: Int, val label: String, val maxFrameBytes: Int) {
    BLE_LEGACY(0, "BLE Legacy", 20),
    BLE_CODED_PHY(1, "BLE Coded PHY", 180),
    WIFI_AWARE(2, "Wi-Fi Aware", 1024),
    WIFI_DIRECT_LAN(3, "Wi-Fi LAN", 1400),
    DTN_DISK(4, "DTN Carry", 65535)
}

object AcapFlags {
    const val COMPRESSED: Int = 1 shl 0
    const val ENCRYPTED: Int = 1 shl 1
    const val FRAGMENTED: Int = 1 shl 2
    const val PARITY_SHARD: Int = 1 shl 3
    const val DTN_CARRY: Int = 1 shl 4
    const val ACK_REQUIRED: Int = 1 shl 5
}

data class AcapPacket(
    val msgId: Long,
    val senderId: Int,
    val type: AcapMessageType,
    val priority: AcapPriority,
    val ttl: Int,
    val hopCount: Int = 0,
    val flags: Int = 0,
    val payload: ByteArray
) {
    val isCompressed: Boolean get() = (flags and AcapFlags.COMPRESSED) != 0
    val isEncrypted: Boolean get() = (flags and AcapFlags.ENCRYPTED) != 0
    val isFragmented: Boolean get() = (flags and AcapFlags.FRAGMENTED) != 0
    val isParityShard: Boolean get() = (flags and AcapFlags.PARITY_SHARD) != 0
    val isDtnCarry: Boolean get() = (flags and AcapFlags.DTN_CARRY) != 0
    val ackRequired: Boolean get() = (flags and AcapFlags.ACK_REQUIRED) != 0

    fun withNextHop(): AcapPacket = copy(
        ttl = (ttl - 1).coerceAtLeast(0),
        hopCount = (hopCount + 1).coerceAtMost(255)
    )

    fun wireSize(): Int = AcapCodec.HEADER_SIZE + payload.size

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AcapPacket) return false
        return msgId == other.msgId &&
            senderId == other.senderId &&
            type == other.type &&
            priority == other.priority &&
            ttl == other.ttl &&
            hopCount == other.hopCount &&
            flags == other.flags &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = msgId.hashCode()
        result = 31 * result + senderId
        result = 31 * result + type.hashCode()
        result = 31 * result + priority.hashCode()
        result = 31 * result + ttl
        result = 31 * result + hopCount
        result = 31 * result + flags
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

sealed class AcapDecodeResult {
    data class Ok(val packet: AcapPacket) : AcapDecodeResult()
    data class Invalid(val reason: String) : AcapDecodeResult()
}

object AcapCodec {
    const val MAGIC_VERSION: Byte = 0xA1.toByte()
    const val HEADER_SIZE = 22
    const val MAX_PAYLOAD_BYTES = 65_535

    /**
     * Deterministic 32-bit compact node identifier from any string nodeId/publicKey hash.
     */
    fun compactNodeId(nodeId: String): Int {
        val crc = CRC32()
        crc.update(nodeId.toByteArray(Charsets.UTF_8))
        return crc.value.toInt()
    }

    /**
     * Deterministic 64-bit compact message identifier from UUID or arbitrary string.
     */
    fun compactMsgId(messageId: String): Long {
        val bytes = messageId.toByteArray(Charsets.UTF_8)
        var h1 = -0x340d631b7bdddcdbL
        var h2 = 0x517cc1b727220a95L
        for (b in bytes) {
            val v = b.toLong() and 0xFFL
            h1 = (h1 xor v) * 0x100000001b3L
            h2 = java.lang.Long.rotateLeft(h2 xor (v * 31L), 13) + h1
        }
        return h1 xor java.lang.Long.rotateRight(h2, 17)
    }

    fun encode(packet: AcapPacket, autoCompress: Boolean = true): ByteArray {
        var finalFlags = packet.flags
        var body = packet.payload

        if (autoCompress && !packet.isCompressed && body.size >= 48) {
            val deflated = deflate(body)
            if (deflated.size + 4 < body.size) {
                body = deflated
                finalFlags = finalFlags or AcapFlags.COMPRESSED
            }
        }

        require(body.size <= MAX_PAYLOAD_BYTES) {
            "ACAP payload ${body.size} exceeds max $MAX_PAYLOAD_BYTES bytes"
        }

        val buf = ByteBuffer.allocate(HEADER_SIZE + body.size).order(ByteOrder.BIG_ENDIAN)
        buf.put(MAGIC_VERSION)
        buf.put((finalFlags and 0xFF).toByte())
        buf.put(packet.type.code)
        buf.put(packet.priority.code)
        buf.putLong(packet.msgId)
        buf.putInt(packet.senderId)
        buf.put(packet.ttl.coerceIn(0, 255).toByte())
        buf.put(packet.hopCount.coerceIn(0, 255).toByte())
        buf.putShort(body.size.toShort())
        buf.putShort(0) // CRC placeholder at bytes 20..21
        buf.put(body)

        val arr = buf.array()
        val crc = computeCrc16(arr)
        arr[20] = ((crc ushr 8) and 0xFF).toByte()
        arr[21] = (crc and 0xFF).toByte()
        return arr
    }

    fun decode(bytes: ByteArray, autoDecompress: Boolean = true): AcapDecodeResult {
        if (bytes.size < HEADER_SIZE) {
            return AcapDecodeResult.Invalid("Frame too short: ${bytes.size}B")
        }
        if (bytes[0] != MAGIC_VERSION) {
            return AcapDecodeResult.Invalid("Bad magic/version: 0x${(bytes[0].toInt() and 0xFF).toString(16)}")
        }

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        buf.position(1)
        val flags = buf.get().toInt() and 0xFF
        val typeCode = buf.get()
        val priorityCode = buf.get()
        val msgId = buf.getLong()
        val senderId = buf.getInt()
        val ttl = buf.get().toInt() and 0xFF
        val hopCount = buf.get().toInt() and 0xFF
        val payloadLen = buf.getShort().toInt() and 0xFFFF
        val receivedCrc = buf.getShort().toInt() and 0xFFFF

        if (bytes.size != HEADER_SIZE + payloadLen) {
            return AcapDecodeResult.Invalid("Length mismatch: expected ${HEADER_SIZE + payloadLen}, got ${bytes.size}")
        }

        val expectedCrc = computeCrc16(bytes)
        if (receivedCrc != expectedCrc) {
            return AcapDecodeResult.Invalid("CRC-16 mismatch: rx=$receivedCrc expected=$expectedCrc")
        }

        val rawPayload = bytes.copyOfRange(HEADER_SIZE, HEADER_SIZE + payloadLen)
        val finalPayload = if (autoDecompress && (flags and AcapFlags.COMPRESSED) != 0) {
            inflate(rawPayload) ?: return AcapDecodeResult.Invalid("Decompression failed")
        } else {
            rawPayload
        }

        val clearedFlags = if (autoDecompress) flags and AcapFlags.COMPRESSED.inv() else flags

        return AcapDecodeResult.Ok(
            AcapPacket(
                msgId = msgId,
                senderId = senderId,
                type = AcapMessageType.fromCode(typeCode),
                priority = AcapPriority.fromCode(priorityCode),
                ttl = ttl,
                hopCount = hopCount,
                flags = clearedFlags,
                payload = finalPayload
            )
        )
    }

    /**
     * Computes CRC-16/CCITT-FALSE across header (with bytes 20..21 zeroed) + payload.
     */
    fun computeCrc16(frame: ByteArray): Int {
        var crc = 0xFFFF
        for (i in frame.indices) {
            val b = if (i == 20 || i == 21) 0 else (frame[i].toInt() and 0xFF)
            crc = crc xor (b shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x1021) else (crc shl 1)
                crc = crc and 0xFFFF
            }
        }
        return crc
    }

    private fun deflate(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_SPEED, true)
        deflater.setInput(input)
        deflater.finish()
        val out = java.io.ByteArrayOutputStream(input.size)
        val tmp = ByteArray(256)
        while (!deflater.finished()) {
            val count = deflater.deflate(tmp)
            if (count <= 0) break
            out.write(tmp, 0, count)
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun inflate(input: ByteArray, maxOutputBytes: Int = 128 * 1024): ByteArray? {
        return try {
            val inflater = Inflater(true)
            inflater.setInput(input)
            val out = java.io.ByteArrayOutputStream(input.size * 2)
            val tmp = ByteArray(256)
            while (!inflater.finished()) {
                val count = inflater.inflate(tmp)
                if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                if (out.size() + count > maxOutputBytes) {
                    inflater.end()
                    return null
                }
                out.write(tmp, 0, count)
            }
            inflater.end()
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }
}
