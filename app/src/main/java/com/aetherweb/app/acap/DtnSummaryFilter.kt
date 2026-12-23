package com.aetherweb.app.acap

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Compact 32-byte (256-bit) Bloom summary filter for DTN anti-entropy synchronization.
 *
 * When two AirChat nodes reconnect after being separated, they exchange one 32-byte
 * summary filter instead of dumping full message histories. Each side then forwards
 * ONLY bundles whose hash is absent from the neighbor's filter — cutting sync storms
 * while keeping duplicate transfers negligible.
 */
class DtnSummaryFilter(
    private val bits: ByteArray = ByteArray(FILTER_BYTES)
) {
    init {
        require(bits.size == FILTER_BYTES) { "Bloom summary must be exactly $FILTER_BYTES bytes" }
    }

    fun add(bundleId: Long) {
        val (h1, h2, h3) = positions(bundleId)
        setBit(h1)
        setBit(h2)
        setBit(h3)
    }

    fun mightContain(bundleId: Long): Boolean {
        val (h1, h2, h3) = positions(bundleId)
        return getBit(h1) && getBit(h2) && getBit(h3)
    }

    fun toBytes(): ByteArray = bits.copyOf()

    private fun setBit(index: Int) {
        val byteIdx = index ushr 3
        val bitIdx = index and 7
        bits[byteIdx] = (bits[byteIdx].toInt() or (1 shl bitIdx)).toByte()
    }

    private fun getBit(index: Int): Boolean {
        val byteIdx = index ushr 3
        val bitIdx = index and 7
        return ((bits[byteIdx].toInt() ushr bitIdx) and 1) == 1
    }

    private fun positions(id: Long): Triple<Int, Int, Int> {
        val a = ((id xor (id ushr 32)).toInt() and Int.MAX_VALUE) % FILTER_BITS
        val b = ((id * 0x9E3779B97F4A7C15UL.toLong() ushr 32).toInt() and Int.MAX_VALUE) % FILTER_BITS
        val c = ((java.lang.Long.rotateLeft(id, 19) xor -0x61c8864680b583ebL).toInt() and Int.MAX_VALUE) % FILTER_BITS
        return Triple(a, b, c)
    }

    companion object {
        const val FILTER_BYTES = 32
        const val FILTER_BITS = FILTER_BYTES * 8 // 256 bits

        fun fromIds(ids: Iterable<Long>): DtnSummaryFilter {
            val filter = DtnSummaryFilter()
            for (id in ids) filter.add(id)
            return filter
        }

        fun fromBytes(raw: ByteArray): DtnSummaryFilter? {
            if (raw.size != FILTER_BYTES) return null
            return DtnSummaryFilter(raw.copyOf())
        }

        /**
         * Returns the subset of local bundle IDs that the remote peer is definitely missing.
         */
        fun computeMissingIds(localIds: Iterable<Long>, remoteFilter: DtnSummaryFilter): List<Long> =
            localIds.filterNot { remoteFilter.mightContain(it) }

        fun encodeSyncPayload(bundleIds: Iterable<Long>): ByteArray {
            val buf = ByteBuffer.allocate(FILTER_BYTES).order(ByteOrder.BIG_ENDIAN)
            buf.put(fromIds(bundleIds).toBytes())
            return buf.array()
        }
    }
}
