package com.aetherweb.app

import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest

/**
 * Pure-Kotlin resumable transfer & HTTP Range helper shared by:
 *   1. HighSpeedFileTransferManager (TCP port 8890 byte-offset resume + SHA-256)
 *   2. WebServerManager (HTTP 206 Partial Content for /files, /apk, /download-apk, /download)
 *   3. JVM unit tests verifying resume offsets, short skips, range parsing, and corruption detection.
 */
object ResumableTransferProtocol {
    const val RESUME_PREFIX = "RESUME_FROM:"
    const val READY_FROM_ZERO = "READY_TO_STREAM"
    const val VERIFIED_OK = "VERIFIED_OK"
    const val CHECKSUM_FAIL = "CHECKSUM_FAIL"

    data class ByteRange(val start: Long, val endInclusive: Long) {
        val length: Long get() = (endInclusive - start + 1L).coerceAtLeast(0L)
    }

    /**
     * Parses a standard HTTP `Range: bytes=start-end` header cleanly.
     * Returns null when header is absent, malformed, or unsatisfiable.
     */
    fun parseHttpRange(rangeHeader: String?, totalLength: Long, maxOpenEndedChunkBytes: Long = 2L * 1024L * 1024L): ByteRange? {
        if (rangeHeader.isNullOrBlank() || totalLength <= 0L) return null
        if (!rangeHeader.startsWith("bytes=")) return null
        val spec = rangeHeader.removePrefix("bytes=").substringBefore(",").trim()
        val dashIdx = spec.indexOf('-')
        if (dashIdx < 0) return null
        val startStr = spec.substring(0, dashIdx).trim()
        val endStr = spec.substring(dashIdx + 1).trim()

        if (startStr.isEmpty() && endStr.isEmpty()) return null
        return if (startStr.isEmpty()) {
            // Suffix byte range: bytes=-500 (last 500 bytes)
            val suffix = endStr.toLongOrNull() ?: return null
            if (suffix <= 0L) return null
            val start = (totalLength - suffix).coerceAtLeast(0L)
            ByteRange(start, totalLength - 1L)
        } else {
            val start = startStr.toLongOrNull() ?: return null
            if (start < 0L || start >= totalLength) return null
            val end = if (endStr.isEmpty()) {
                minOf(start + maxOpenEndedChunkBytes - 1L, totalLength - 1L)
            } else {
                (endStr.toLongOrNull() ?: return null).coerceIn(start, totalLength - 1L)
            }
            ByteRange(start, end)
        }
    }

    /**
     * Computes a safe resume offset from a receiver ack string (`READY_TO_STREAM` or `RESUME_FROM:<n>`).
     * Clamps out-of-range values defensively and returns null if receiver rejected the transfer.
     */
    fun parseResumeAck(ack: String, totalBytes: Long): Long? = when {
        ack == READY_FROM_ZERO -> 0L
        ack.startsWith(RESUME_PREFIX) -> {
            val offset = ack.removePrefix(RESUME_PREFIX).trim().toLongOrNull() ?: return null
            if (offset in 0L..totalBytes) offset else null
        }
        else -> null
    }

    fun formatResumeAck(offset: Long): String =
        if (offset <= 0L) READY_FROM_ZERO else "$RESUME_PREFIX$offset"

    /**
     * Checks whether an existing `.airchat.part` file matches the incoming manifest metadata
     * (`sha256|fileSize`) and returns the exact byte offset to resume from (or 0L if stale/mismatched).
     */
    fun resolveResumeOffset(partFile: File, metaFile: File, expectedSha256: String, expectedSize: Long): Long {
        if (!partFile.exists() || !metaFile.exists()) return 0L
        val expectedMeta = "$expectedSha256|$expectedSize"
        val savedMeta = try { metaFile.readText().trim() } catch (_: Exception) { "" }
        if (!savedMeta.equals(expectedMeta, ignoreCase = true)) {
            partFile.delete()
            metaFile.delete()
            return 0L
        }
        val len = partFile.length()
        return if (len in 1L..expectedSize) len else 0L
    }

    fun saveResumeMeta(metaFile: File, expectedSha256: String, expectedSize: Long) {
        try {
            metaFile.writeText("$expectedSha256|$expectedSize")
        } catch (_: Exception) {}
    }

    /**
     * Safely skips exactly `bytesToSkip` from an InputStream (handles Android ContentResolver short skips).
     */
    fun skipFully(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val scratch = ByteArray(16 * 1024)
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val read = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (read == -1) break
                remaining -= read
            }
        }
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
