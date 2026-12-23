package com.aetherweb.app.acap

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-hop Forward Error Correction (FEC) + Selective NACK framer for lossy multi-hop links.
 *
 * Splits an ACAP payload into K data shards and emits R XOR parity shards (single-parity XOR
 * across each stripe group of size `groupSize`). Even when a random shard disappears in transit
 * on a noisy BLE/Wi-Fi hop, the receiver reconstructs it immediately without waiting for a retry.
 * If 2+ shards in the same stripe are lost, the receiver produces a compact NACK bitmask listing
 * only the missing shard indices (selective retransmission — never re-sending the whole message).
 */
data class AcapShard(
    val msgId: Long,
    val dataCount: Int,
    val totalShards: Int,
    val shardIndex: Int,
    val originalByteLength: Int,
    val isParity: Boolean,
    val data: ByteArray
) {
    fun toPayloadBytes(): ByteArray {
        val buf = ByteBuffer.allocate(HEADER_BYTES + data.size).order(ByteOrder.BIG_ENDIAN)
        buf.putLong(msgId)
        buf.put(dataCount.toByte())
        buf.put(totalShards.toByte())
        buf.put(shardIndex.toByte())
        buf.put(if (isParity) 1.toByte() else 0.toByte())
        buf.putShort(originalByteLength.coerceIn(0, 65_535).toShort())
        buf.put(data)
        return buf.array()
    }

    companion object {
        const val HEADER_BYTES = 14

        fun fromPayloadBytes(bytes: ByteArray): AcapShard? {
            if (bytes.size < HEADER_BYTES) return null
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            val msgId = buf.getLong()
            val dataCount = buf.get().toInt() and 0xFF
            val totalShards = buf.get().toInt() and 0xFF
            val shardIndex = buf.get().toInt() and 0xFF
            val isParity = (buf.get().toInt() and 0xFF) == 1
            val origLen = buf.getShort().toInt() and 0xFFFF
            if (dataCount <= 0 || totalShards < dataCount || shardIndex >= totalShards) return null
            val data = bytes.copyOfRange(HEADER_BYTES, bytes.size)
            return AcapShard(msgId, dataCount, totalShards, shardIndex, origLen, isParity, data)
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AcapShard) return false
        return msgId == other.msgId &&
            dataCount == other.dataCount &&
            totalShards == other.totalShards &&
            shardIndex == other.shardIndex &&
            originalByteLength == other.originalByteLength &&
            isParity == other.isParity &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = msgId.hashCode()
        result = 31 * result + shardIndex
        result = 31 * result + data.contentHashCode()
        return result
    }
}

data class AcapNack(
    val msgId: Long,
    val missingIndices: List<Int>
) {
    fun encode(): ByteArray {
        val count = missingIndices.size.coerceAtMost(255)
        val buf = ByteBuffer.allocate(9 + count).order(ByteOrder.BIG_ENDIAN)
        buf.putLong(msgId)
        buf.put(count.toByte())
        for (i in 0 until count) {
            buf.put(missingIndices[i].toByte())
        }
        return buf.array()
    }

    companion object {
        fun decode(bytes: ByteArray): AcapNack? {
            if (bytes.size < 9) return null
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            val msgId = buf.getLong()
            val count = buf.get().toInt() and 0xFF
            if (bytes.size < 9 + count) return null
            val missing = ArrayList<Int>(count)
            repeat(count) {
                missing.add(buf.get().toInt() and 0xFF)
            }
            return AcapNack(msgId, missing)
        }
    }
}

class AcapFecFramer(
    private val shardPayloadSize: Int = 64,
    private val stripeSize: Int = 3
) {
    /**
     * Fragments raw bytes into data shards + 1 XOR parity shard per stripe of `stripeSize` data shards.
     * Example: 6 data shards with stripeSize=3 produces 6 data + 2 XOR parity = 8 shards.
     * Any single missing shard per stripe is recovered instantly without retransmission.
     */
    fun fragment(msgId: Long, rawBytes: ByteArray): List<AcapShard> {
        require(shardPayloadSize > 0 && stripeSize >= 2)
        val dataCount = ((rawBytes.size + shardPayloadSize - 1) / shardPayloadSize).coerceAtLeast(1)
        val parityCount = (dataCount + stripeSize - 1) / stripeSize
        val totalShards = dataCount + parityCount

        val dataShards = ArrayList<ByteArray>(dataCount)
        val out = ArrayList<AcapShard>(totalShards)

        for (i in 0 until dataCount) {
            val start = i * shardPayloadSize
            val end = (start + shardPayloadSize).coerceAtMost(rawBytes.size)
            val chunk = ByteArray(shardPayloadSize)
            if (start < end) {
                System.arraycopy(rawBytes, start, chunk, 0, end - start)
            }
            dataShards.add(chunk)
            out.add(
                AcapShard(
                    msgId = msgId,
                    dataCount = dataCount,
                    totalShards = totalShards,
                    shardIndex = i,
                    originalByteLength = rawBytes.size,
                    isParity = false,
                    data = chunk
                )
            )
        }

        // Emit one XOR parity shard for each contiguous stripe of data shards
        for (stripeIdx in 0 until parityCount) {
            val start = stripeIdx * stripeSize
            val end = (start + stripeSize).coerceAtMost(dataCount)
            val parity = ByteArray(shardPayloadSize)
            for (d in start until end) {
                val src = dataShards[d]
                for (b in 0 until shardPayloadSize) {
                    parity[b] = (parity[b].toInt() xor src[b].toInt()).toByte()
                }
            }
            out.add(
                AcapShard(
                    msgId = msgId,
                    dataCount = dataCount,
                    totalShards = totalShards,
                    shardIndex = dataCount + stripeIdx,
                    originalByteLength = rawBytes.size,
                    isParity = true,
                    data = parity
                )
            )
        }
        return out
    }

    /**
     * Stateful per-message reassembler with automatic XOR parity healing and selective NACK generation.
     */
    class Reassembler(
        private val stripeSize: Int = 3,
        private val maxSets: Int = 64,
        private val timeoutMs: Long = 30_000L
    ) {
        private class Entry(
            val dataCount: Int,
            val totalShards: Int,
            val originalByteLength: Int,
            val shardSize: Int,
            val shards: Array<ByteArray?> = arrayOfNulls(totalShards),
            @Volatile var lastSeenMs: Long = System.currentTimeMillis()
        )

        private val entries = ConcurrentHashMap<Long, Entry>()

        var recoveredByFecCount: Int = 0
            private set

        sealed class Result {
            data class Complete(val msgId: Long, val bytes: ByteArray, val healedByFec: Boolean) : Result()
            data class Pending(val msgId: Long, val receivedData: Int, val neededData: Int) : Result()
        }

        fun accept(shard: AcapShard, nowMs: Long = System.currentTimeMillis()): Result {
            evictStale(nowMs)
            val entry = entries.getOrPut(shard.msgId) {
                if (entries.size >= maxSets) {
                    val oldestKey = entries.minByOrNull { it.value.lastSeenMs }?.key
                    if (oldestKey != null) entries.remove(oldestKey)
                }
                Entry(
                    dataCount = shard.dataCount,
                    totalShards = shard.totalShards,
                    originalByteLength = shard.originalByteLength,
                    shardSize = shard.data.size,
                    lastSeenMs = nowMs
                )
            }
            if (shard.shardIndex !in entry.shards.indices) {
                return Result.Pending(shard.msgId, countDataPresent(entry), entry.dataCount)
            }

            entry.shards[shard.shardIndex] = shard.data
            entry.lastSeenMs = nowMs

            val healed = tryHealWithParity(entry)
            val present = countDataPresent(entry)
            if (present >= entry.dataCount) {
                entries.remove(shard.msgId)
                val out = ByteArray(entry.originalByteLength)
                var offset = 0
                for (i in 0 until entry.dataCount) {
                    val s = entry.shards[i] ?: ByteArray(entry.shardSize)
                    val copyLen = s.size.coerceAtMost(entry.originalByteLength - offset)
                    if (copyLen > 0) {
                        System.arraycopy(s, 0, out, offset, copyLen)
                        offset += copyLen
                    }
                }
                return Result.Complete(shard.msgId, out, healedByFec = healed)
            }
            return Result.Pending(shard.msgId, present, entry.dataCount)
        }

        /**
         * Returns selective NACK listing only missing data shard indices (or parity if helpful).
         */
        fun buildNack(msgId: Long): AcapNack? {
            val entry = entries[msgId] ?: return null
            val missing = ArrayList<Int>()
            for (i in 0 until entry.dataCount) {
                if (entry.shards[i] == null) missing.add(i)
            }
            return if (missing.isEmpty()) null else AcapNack(msgId, missing)
        }

        private fun tryHealWithParity(entry: Entry): Boolean {
            var healedAny = false
            val parityCount = entry.totalShards - entry.dataCount
            for (stripeIdx in 0 until parityCount) {
                val parityIndex = entry.dataCount + stripeIdx
                val parityBytes = entry.shards[parityIndex] ?: continue
                val start = stripeIdx * stripeSize
                val end = (start + stripeSize).coerceAtMost(entry.dataCount)

                var missingIdx = -1
                var missingCount = 0
                for (d in start until end) {
                    if (entry.shards[d] == null) {
                        missingIdx = d
                        missingCount++
                    }
                }
                if (missingCount == 1 && missingIdx >= 0) {
                    val recovered = parityBytes.copyOf()
                    for (d in start until end) {
                        if (d == missingIdx) continue
                        val s = entry.shards[d] ?: continue
                        for (b in recovered.indices) {
                            if (b < s.size) {
                                recovered[b] = (recovered[b].toInt() xor s[b].toInt()).toByte()
                            }
                        }
                    }
                    entry.shards[missingIdx] = recovered
                    recoveredByFecCount++
                    healedAny = true
                }
            }
            return healedAny
        }

        private fun countDataPresent(entry: Entry): Int {
            var count = 0
            for (i in 0 until entry.dataCount) {
                if (entry.shards[i] != null) count++
            }
            return count
        }

        fun evictStale(nowMs: Long = System.currentTimeMillis()) {
            val it = entries.entries.iterator()
            while (it.hasNext()) {
                val (_, entry) = it.next()
                if (nowMs - entry.lastSeenMs > timeoutMs) {
                    it.remove()
                }
            }
        }
    }
}
