package com.aetherweb.app.swarm

import java.security.MessageDigest

data class ChunkDescriptor(
    val index: Int,
    val offset: Long,
    val length: Int,
    val sha256Hex: String
)

data class SwarmManifest(
    val dropId: String,
    val fileName: String,
    val mimeType: String,
    val totalSize: Long,
    val rootHashHex: String,
    val chunkingMode: String, // "FASTCDC" or "FIXED"
    val chunks: List<ChunkDescriptor>,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class DeltaSavings(
    val reusedChunks: Int,
    val reusedBytes: Long,
    val missingChunks: Int,
    val bytesToSend: Long,
    val savingsPercent: Int
)

/**
 * Pure-Kotlin FastCDC (Gear rolling hash) Content-Defined Chunker + Merkle-style root hash verifier.
 *
 * When a user edits or prepends bytes to a file/video/APK, chunk boundaries re-synchronize
 * automatically so AirChat transfers ONLY changed chunks instead of resending the entire file.
 */
object FastCdcChunker {
    private const val DEFAULT_MIN_SIZE = 16 * 1024
    private const val DEFAULT_AVG_SIZE = 64 * 1024
    private const val DEFAULT_MAX_SIZE = 256 * 1024

    // Deterministic 256-entry pseudo-random Gear table (splitmix64 seed)
    private val GEAR_TABLE: LongArray = LongArray(256) { i ->
        var z = (i.toLong() + 1L) * 0x9E3779B97F4A7C15UL.toLong()
        z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9UL.toLong()
        z = (z xor (z ushr 27)) * 0x94D049BB133111EBUL.toLong()
        z xor (z ushr 31)
    }

    fun chunkBytes(
        data: ByteArray,
        fileName: String,
        mimeType: String = "application/octet-stream",
        minSize: Int = DEFAULT_MIN_SIZE,
        avgSize: Int = DEFAULT_AVG_SIZE,
        maxSize: Int = DEFAULT_MAX_SIZE
    ): SwarmManifest {
        require(minSize in 64..avgSize && avgSize <= maxSize) { "Invalid FastCDC bounds" }
        val bits = (31 - Integer.numberOfLeadingZeros(avgSize.coerceAtLeast(2))).coerceIn(4, 24)
        // Normalized FastCDC chunking: balanced masks so average chunk length centers cleanly around avgSize
        val maskS = (1L shl bits) - 1L
        val maskL = (1L shl (bits - 2).coerceAtLeast(1)) - 1L

        val chunks = ArrayList<ChunkDescriptor>()
        var offset = 0
        var idx = 0
        while (offset < data.size) {
            val remaining = data.size - offset
            val chunkLen = if (remaining <= minSize) {
                remaining
            } else {
                findCutPoint(data, offset, remaining.coerceAtMost(maxSize), minSize, avgSize, maskS, maskL)
            }
            val digest = sha256Hex(data, offset, chunkLen)
            chunks.add(ChunkDescriptor(index = idx, offset = offset.toLong(), length = chunkLen, sha256Hex = digest))
            offset += chunkLen
            idx++
        }
        val rootHex = computeRootHash(chunks)
        return SwarmManifest(
            dropId = rootHex.take(16),
            fileName = fileName,
            mimeType = mimeType,
            totalSize = data.size.toLong(),
            rootHashHex = rootHex,
            chunkingMode = "FASTCDC",
            chunks = chunks
        )
    }

    /**
     * Streaming FastCDC chunker for arbitrarily large files (e.g., 1-4 GB videos/APKs).
     * Never loads the whole file into RAM; holds at most `maxSize` bytes in a reusable buffer.
     */
    fun chunkFile(
        file: java.io.File,
        fileName: String = file.name,
        mimeType: String = "application/octet-stream",
        minSize: Int = DEFAULT_MIN_SIZE,
        avgSize: Int = DEFAULT_AVG_SIZE,
        maxSize: Int = DEFAULT_MAX_SIZE
    ): SwarmManifest {
        require(minSize in 64..avgSize && avgSize <= maxSize) { "Invalid FastCDC bounds" }
        val bits = (31 - Integer.numberOfLeadingZeros(avgSize.coerceAtLeast(2))).coerceIn(4, 24)
        val maskS = (1L shl bits) - 1L
        val maskL = (1L shl (bits - 2).coerceAtLeast(1)) - 1L

        val chunks = ArrayList<ChunkDescriptor>()
        val buf = ByteArray(maxSize)
        var filled = 0
        var fileOffset = 0L
        var idx = 0
        var eof = false

        file.inputStream().buffered(64 * 1024).use { input ->
            while (!eof || filled > 0) {
                while (!eof && filled < maxSize) {
                    val n = input.read(buf, filled, maxSize - filled)
                    if (n == -1) {
                        eof = true
                    } else {
                        filled += n
                    }
                }
                if (filled == 0) break
                val chunkLen = if (filled <= minSize) {
                    filled
                } else {
                    findCutPoint(buf, 0, filled, minSize, avgSize, maskS, maskL)
                }
                val digest = sha256Hex(buf, 0, chunkLen)
                chunks.add(ChunkDescriptor(index = idx, offset = fileOffset, length = chunkLen, sha256Hex = digest))
                fileOffset += chunkLen
                idx++
                val remaining = filled - chunkLen
                if (remaining > 0) {
                    System.arraycopy(buf, chunkLen, buf, 0, remaining)
                }
                filled = remaining
            }
        }
        val rootHex = computeRootHash(chunks)
        return SwarmManifest(
            dropId = rootHex.take(16),
            fileName = fileName,
            mimeType = mimeType,
            totalSize = fileOffset,
            rootHashHex = rootHex,
            chunkingMode = "FASTCDC",
            chunks = chunks
        )
    }

    private fun findCutPoint(
        data: ByteArray,
        start: Int,
        limit: Int,
        minSize: Int,
        avgSize: Int,
        maskS: Long,
        maskL: Long
    ): Int {
        val normalPoint = avgSize.coerceAtMost(limit)
        var fp = 0L
        var i = minSize
        while (i < normalPoint) {
            fp = (fp shl 1) + GEAR_TABLE[data[start + i].toInt() and 0xFF]
            if ((fp and maskS) == 0L) return i + 1
            i++
        }
        while (i < limit) {
            fp = (fp shl 1) + GEAR_TABLE[data[start + i].toInt() and 0xFF]
            if ((fp and maskL) == 0L) return i + 1
            i++
        }
        return limit
    }

    fun computeRootHash(chunks: List<ChunkDescriptor>): String {
        val md = MessageDigest.getInstance("SHA-256")
        for (c in chunks) {
            md.update(c.sha256Hex.toByteArray(Charsets.US_ASCII))
            md.update(':'.code.toByte())
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyChunk(bytes: ByteArray, descriptor: ChunkDescriptor): Boolean {
        if (bytes.size != descriptor.length) return false
        return sha256Hex(bytes, 0, bytes.size).equals(descriptor.sha256Hex, ignoreCase = true)
    }

    /**
     * Compares a new manifest against chunks already owned locally to measure delta savings.
     */
    fun computeDeltaSavings(existingHashes: Set<String>, target: SwarmManifest): DeltaSavings {
        var reusedChunks = 0
        var reusedBytes = 0L
        var missingChunks = 0
        var bytesToSend = 0L
        for (chunk in target.chunks) {
            if (existingHashes.contains(chunk.sha256Hex)) {
                reusedChunks++
                reusedBytes += chunk.length
            } else {
                missingChunks++
                bytesToSend += chunk.length
            }
        }
        val pct = if (target.totalSize > 0L) ((reusedBytes * 100L) / target.totalSize).toInt() else 0
        return DeltaSavings(
            reusedChunks = reusedChunks,
            reusedBytes = reusedBytes,
            missingChunks = missingChunks,
            bytesToSend = bytesToSend,
            savingsPercent = pct
        )
    }

    fun sha256Hex(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(bytes, offset, length)
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
