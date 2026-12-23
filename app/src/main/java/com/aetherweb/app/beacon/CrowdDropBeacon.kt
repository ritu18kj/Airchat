package com.aetherweb.app.beacon

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32

/**
 * Pure-software Crowd-Drop Beacon Codec inspired by P-224 rolling-key beacon slicing
 * (Fabian Bräunlein's "Send My" math), built legally for AirChat's own BLE Coded PHY
 * + Hybrid Internet Bridge — NO Apple ID, NO macOS, NO third-party server abuse,
 * bidirectional replies supported, and much faster than ~3 B/s.
 *
 * Frame layout (strictly 27 bytes — fits cleanly inside BLE legacy & Coded PHY adv slots):
 * [0..1]   Magic `0xAC, 0xB1`
 * [2..5]   4-byte rotating epoch capsule tag (SHA-256 of capsuleId + epochBucket)
 * [6]      Slice index (0..total-1 data, total..total+parity-1 XOR parity)
 * [7]      Total data slices (1..16)
 * [8]      Parity slice count (0..4)
 * [9]      Original payload length (1..240 bytes)
 * [10..24] 15-byte slice payload
 * [25..26] CRC16-CCITT over bytes [0..24]
 */
data class CrowdBeaconSlice(
    val epochTag: Int,
    val sliceIndex: Int,
    val dataCount: Int,
    val parityCount: Int,
    val totalPayloadBytes: Int,
    val sliceBytes: ByteArray
) {
    fun encode(): ByteArray {
        val out = ByteArray(FRAME_SIZE)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        buf.put(MAGIC_0)
        buf.put(MAGIC_1)
        buf.putInt(epochTag)
        buf.put(sliceIndex.toByte())
        buf.put(dataCount.toByte())
        buf.put(parityCount.toByte())
        buf.put(totalPayloadBytes.toByte())
        val copy = sliceBytes.copyOfRange(0, minOf(sliceBytes.size, SLICE_PAYLOAD_BYTES))
        buf.put(copy)
        if (copy.size < SLICE_PAYLOAD_BYTES) {
            buf.put(ByteArray(SLICE_PAYLOAD_BYTES - copy.size))
        }
        val crc = crc16Ccitt(out, 0, 25)
        buf.putShort(crc.toShort())
        return out
    }

    companion object {
        const val MAGIC_0: Byte = 0xAC.toByte()
        const val MAGIC_1: Byte = 0xB1.toByte()
        const val FRAME_SIZE = 27
        const val SLICE_PAYLOAD_BYTES = 15
        const val MAX_DATA_SLICES = 16
        const val MAX_PAYLOAD_BYTES = MAX_DATA_SLICES * SLICE_PAYLOAD_BYTES // 240 bytes

        fun decode(wire: ByteArray): CrowdBeaconSlice? {
            if (wire.size != FRAME_SIZE) return null
            if (wire[0] != MAGIC_0 || wire[1] != MAGIC_1) return null
            val expectedCrc = crc16Ccitt(wire, 0, 25)
            val gotCrc = ((wire[25].toInt() and 0xFF) shl 8) or (wire[26].toInt() and 0xFF)
            if (expectedCrc != gotCrc) return null
            val buf = ByteBuffer.wrap(wire).order(ByteOrder.BIG_ENDIAN)
            buf.get(); buf.get()
            val tag = buf.int
            val idx = buf.get().toInt() and 0xFF
            val dataCount = buf.get().toInt() and 0xFF
            val parityCount = buf.get().toInt() and 0xFF
            val totalLen = buf.get().toInt() and 0xFF
            if (dataCount !in 1..MAX_DATA_SLICES || parityCount > 4) return null
            if (idx >= dataCount + parityCount) return null
            if (totalLen !in 1..MAX_PAYLOAD_BYTES) return null
            val payload = ByteArray(SLICE_PAYLOAD_BYTES)
            buf.get(payload)
            return CrowdBeaconSlice(tag, idx, dataCount, parityCount, totalLen, payload)
        }

        fun computeEpochTag(capsuleKey: ByteArray, epochWindowIndex: Long): Int {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(capsuleKey)
            val epochBytes = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(epochWindowIndex).array()
            md.update(epochBytes)
            val hash = md.digest()
            return ByteBuffer.wrap(hash, 0, 4).order(ByteOrder.BIG_ENDIAN).int
        }

        fun crc16Ccitt(data: ByteArray, offset: Int, length: Int): Int {
            var crc = 0xFFFF
            for (i in offset until offset + length) {
                crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
                repeat(8) {
                    crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF
                }
            }
            return crc
        }
    }
}

object CrowdDropBeaconCodec {
    /**
     * Slices an encrypted micro-capsule (<=240 bytes) into fixed 27-byte beacon frames
     * with 1 full-XOR parity slice + up to 1 interleaved even/odd parity slice so any
     * single dropped slice (or 1 even + 1 odd slice!) recovers cleanly without retransmission.
     */
    fun encodeCapsule(
        payload: ByteArray,
        capsuleKey: ByteArray,
        epochWindowIndex: Long = System.currentTimeMillis() / 300_000L
    ): List<CrowdBeaconSlice> {
        require(payload.isNotEmpty() && payload.size <= CrowdBeaconSlice.MAX_PAYLOAD_BYTES) {
            "Beacon capsule must be 1..${CrowdBeaconSlice.MAX_PAYLOAD_BYTES} bytes"
        }
        val tag = CrowdBeaconSlice.computeEpochTag(capsuleKey, epochWindowIndex)
        val dataCount = (payload.size + CrowdBeaconSlice.SLICE_PAYLOAD_BYTES - 1) / CrowdBeaconSlice.SLICE_PAYLOAD_BYTES
        val dataSlices = Array(dataCount) { idx ->
            val buf = ByteArray(CrowdBeaconSlice.SLICE_PAYLOAD_BYTES)
            val start = idx * CrowdBeaconSlice.SLICE_PAYLOAD_BYTES
            val copy = (payload.size - start).coerceAtMost(CrowdBeaconSlice.SLICE_PAYLOAD_BYTES)
            System.arraycopy(payload, start, buf, 0, copy)
            buf
        }
        val parityCount = if (dataCount >= 3) 2 else 1
        val out = ArrayList<CrowdBeaconSlice>(dataCount + parityCount)
        for (i in 0 until dataCount) {
            out.add(CrowdBeaconSlice(tag, i, dataCount, parityCount, payload.size, dataSlices[i]))
        }
        // Parity 0: XOR across all data slices (recovers any 1 lost slice)
        val allXor = ByteArray(CrowdBeaconSlice.SLICE_PAYLOAD_BYTES)
        for (slice in dataSlices) {
            for (b in allXor.indices) allXor[b] = (allXor[b].toInt() xor slice[b].toInt()).toByte()
        }
        out.add(CrowdBeaconSlice(tag, dataCount, dataCount, parityCount, payload.size, allXor))

        // Parity 1 (when >= 3 data slices): XOR of EVEN slices (enables recovering 1 even + 1 odd loss!)
        if (parityCount == 2) {
            val evenXor = ByteArray(CrowdBeaconSlice.SLICE_PAYLOAD_BYTES)
            for (i in 0 until dataCount step 2) {
                for (b in evenXor.indices) evenXor[b] = (evenXor[b].toInt() xor dataSlices[i][b].toInt()).toByte()
            }
            out.add(CrowdBeaconSlice(tag, dataCount + 1, dataCount, parityCount, payload.size, evenXor))
        }
        return out
    }

    /**
     * Stateful collector that reassembles valid CRC-checked slices by epoch tag and performs
     * 1-pass / 2-pass XOR parity reconstruction.
     */
    class Reassembler {
        private val buckets = HashMap<Int, Bucket>()

        private class Bucket(val dataCount: Int, val parityCount: Int, val totalLen: Int) {
            val data = arrayOfNulls<ByteArray>(dataCount)
            val parity = arrayOfNulls<ByteArray>(parityCount)
        }

        fun offerWire(wire: ByteArray): ByteArray? {
            val slice = CrowdBeaconSlice.decode(wire) ?: return null
            return offer(slice)
        }

        fun offer(slice: CrowdBeaconSlice): ByteArray? {
            val bucket = buckets.getOrPut(slice.epochTag) {
                Bucket(slice.dataCount, slice.parityCount, slice.totalPayloadBytes)
            }
            if (slice.sliceIndex < bucket.dataCount) {
                bucket.data[slice.sliceIndex] = slice.sliceBytes
            } else {
                val pIdx = slice.sliceIndex - bucket.dataCount
                if (pIdx in 0 until bucket.parityCount) bucket.parity[pIdx] = slice.sliceBytes
            }
            tryRecover(bucket)
            val got = bucket.data.count { it != null }
            if (got < bucket.dataCount) return null
            val full = ByteArray(bucket.totalLen)
            var pos = 0
            for (d in bucket.data) {
                val block = d ?: return null
                val copy = (bucket.totalLen - pos).coerceAtMost(CrowdBeaconSlice.SLICE_PAYLOAD_BYTES)
                if (copy <= 0) break
                System.arraycopy(block, 0, full, pos, copy)
                pos += copy
            }
            buckets.remove(slice.epochTag)
            return full
        }

        private fun tryRecover(bucket: Bucket) {
            // 1. Recover single missing even slice using even-parity (parity[1])
            val evenParity = if (bucket.parityCount >= 2) bucket.parity[1] else null
            if (evenParity != null) {
                val missingEven = (0 until bucket.dataCount step 2).filter { bucket.data[it] == null }
                if (missingEven.size == 1) {
                    val rec = evenParity.copyOf()
                    for (i in 0 until bucket.dataCount step 2) {
                        val s = bucket.data[i] ?: continue
                        for (b in rec.indices) rec[b] = (rec[b].toInt() xor s[b].toInt()).toByte()
                    }
                    bucket.data[missingEven.first()] = rec
                }
            }
            // 2. Recover any single remaining missing slice using full-XOR parity (parity[0])
            val allParity = bucket.parity.getOrNull(0) ?: return
            val missingAll = (0 until bucket.dataCount).filter { bucket.data[it] == null }
            if (missingAll.size == 1) {
                val rec = allParity.copyOf()
                for (i in 0 until bucket.dataCount) {
                    val s = bucket.data[i] ?: continue
                    for (b in rec.indices) rec[b] = (rec[b].toInt() xor s[b].toInt()).toByte()
                }
                bucket.data[missingAll.first()] = rec
            }
        }
    }
}

data class CrowdBeaconStats(
    val txSlices: Int = 0,
    val rxSlices: Int = 0,
    val reassembledCapsules: Int = 0
)

/**
 * Thread-safe runtime bridge wired directly to BleMeshManager TX/RX and AppHybridRuntime.
 * Deduplicates completed capsules and fires [onCapsuleReassembled] once per capsule.
 */
object CrowdBeaconRuntime {
    private val lock = Any()
    private var reassembler = CrowdDropBeaconCodec.Reassembler()
    private val completedDigests = LinkedHashSet<String>()

    private val _stats = MutableStateFlow(CrowdBeaconStats())
    val stats: StateFlow<CrowdBeaconStats> = _stats.asStateFlow()

    @Volatile var txSlices: Int = 0
        private set
    @Volatile var rxSlices: Int = 0
        private set
    @Volatile var reassembledCapsules: Int = 0
        private set

    var onCapsuleReassembled: ((ByteArray) -> Unit)? = null

    private fun publishStats() {
        _stats.value = CrowdBeaconStats(
            txSlices = txSlices,
            rxSlices = rxSlices,
            reassembledCapsules = reassembledCapsules
        )
    }

    fun isBeaconFrame(wire: ByteArray): Boolean =
        wire.size == CrowdBeaconSlice.FRAME_SIZE &&
            wire[0] == CrowdBeaconSlice.MAGIC_0 &&
            wire[1] == CrowdBeaconSlice.MAGIC_1

    fun recordTxSlice() {
        synchronized(lock) {
            txSlices++
            publishStats()
        }
    }

    fun onWireFrameReceived(wire: ByteArray): ByteArray? {
        if (!isBeaconFrame(wire)) return null
        val completed = synchronized(lock) {
            rxSlices++
            val bytes = reassembler.offerWire(wire)
            if (bytes == null) {
                publishStats()
                return null
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                .take(8).joinToString("") { "%02x".format(it) }
            if (!completedDigests.add(digest)) {
                publishStats()
                return null
            }
            if (completedDigests.size > 128) {
                completedDigests.iterator().let { if (it.hasNext()) { it.next(); it.remove() } }
            }
            reassembledCapsules++
            publishStats()
            bytes
        }
        onCapsuleReassembled?.invoke(completed)
        return completed
    }

    fun resetForTest() {
        synchronized(lock) {
            reassembler = CrowdDropBeaconCodec.Reassembler()
            completedDigests.clear()
            txSlices = 0
            rxSlices = 0
            reassembledCapsules = 0
            publishStats()
        }
    }
}
