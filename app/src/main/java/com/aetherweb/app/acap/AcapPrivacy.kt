package com.aetherweb.app.acap

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Metadata Privacy & AEAD Hardening (directly addressing Bridgefy / USENIX 2021-2022 & CRIME/BREACH):
 *
 *   1. Strict ordering: **COMPRESS FIRST -> PAD TO FIXED BUCKET (SecureRandom slack) -> AES-256-GCM ENCRYPT**.
 *      Prevents length-leakage side channels caused by compressing *after* padding or before encrypting.
 *   2. Fixed buckets (64 / 128 / 192 B) keep unencrypted ACAP frames at 86 / 150 / 214 B (<= 220 B Ext Adv)
 *      and AEAD-sealed short frames at a constant 114 B (`22 header + 12 IV + 64 bucket + 16 GCM tag`).
 *   3. Rotating ephemeral 32-bit routing tags derived from `(nodeSecret, epochWindow)` every 15 minutes
 *      prevent passive BLE sniffers from correlating movements across hours or building social graphs.
 */
object AcapPrivacy {

    private val BUCKETS = intArrayOf(64, 128, 192)
    const val DEFAULT_EPOCH_SECONDS: Long = 15L * 60L
    const val GCM_IV_BYTES = 12
    const val GCM_TAG_BITS = 128
    private const val MODE_RAW: Byte = 0x00
    private const val MODE_DEFLATE: Byte = 0x01
    private val secureRandom = SecureRandom()

    /**
     * Step 1+2: Compress FIRST (only if strictly smaller), then pad into a fixed bucket using SecureRandom bytes.
     * Wire format inside bucket: `[mode (1B), lenHi, lenLo (2B), bodyBytes, randomPadding...]`
     */
    fun compressThenPad(raw: ByteArray): ByteArray {
        val deflated = if (raw.size >= 36) deflateRaw(raw) else null
        val useDeflate = deflated != null && deflated.size < raw.size
        val body = if (useDeflate) deflated!! else raw
        val mode = if (useDeflate) MODE_DEFLATE else MODE_RAW

        val needed = 3 + body.size
        val targetSize = BUCKETS.firstOrNull { it >= needed } ?: (((needed + 63) / 64) * 64)
        val out = ByteArray(targetSize)
        if (targetSize > needed) {
            val slack = ByteArray(targetSize - needed)
            secureRandom.nextBytes(slack)
            System.arraycopy(slack, 0, out, needed, slack.size)
        }
        out[0] = mode
        out[1] = ((body.size ushr 8) and 0xFF).toByte()
        out[2] = (body.size and 0xFF).toByte()
        System.arraycopy(body, 0, out, 3, body.size)
        return out
    }

    /**
     * Reverses `compressThenPad()` with strict length & decompression bomb guards.
     */
    fun unpadThenDecompress(padded: ByteArray, maxOutputBytes: Int = 128 * 1024): ByteArray? {
        if (padded.size < 3) return null
        val mode = padded[0]
        if (mode != MODE_RAW && mode != MODE_DEFLATE) return null
        val len = ((padded[1].toInt() and 0xFF) shl 8) or (padded[2].toInt() and 0xFF)
        if (len > padded.size - 3) return null
        val body = padded.copyOfRange(3, 3 + len)
        return if (mode == MODE_DEFLATE) inflateRaw(body, maxOutputBytes) else body
    }

    /**
     * Derives a 32-byte AES-256 room key deterministically from a 6-digit Room PIN / passphrase
     * using PBKDF2-HMAC-SHA256 (domain-separated for ACAP v1).
     */
    fun deriveRoomKeyBytes(roomPin: String): ByteArray {
        val clean = roomPin.trim()
        val salt = "AirChat-ACAP-v1-AEAD:$clean".toByteArray(Charsets.UTF_8)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(clean.toCharArray(), salt, 10_000, 256)
        return factory.generateSecret(spec).encoded
    }

    /**
     * Full privacy seal: COMPRESS -> FIXED-BUCKET RANDOM PAD -> AES-256-GCM ENCRYPT.
     * Output layout: `[iv (12B) || ciphertext + GCM tag (16B)]`.
     */
    fun sealPayload(plaintext: ByteArray, keyBytes32: ByteArray): ByteArray {
        require(keyBytes32.size == 32) { "AES-256-GCM key must be 32 bytes" }
        val padded = compressThenPad(plaintext)
        val iv = ByteArray(GCM_IV_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes32, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        val ct = cipher.doFinal(padded)
        val out = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, out, 0, iv.size)
        System.arraycopy(ct, 0, out, iv.size, ct.size)
        return out
    }

    /**
     * Reverses `sealPayload()`. Returns null if GCM authentication tag fails (tampered or wrong key).
     */
    fun openPayload(sealed: ByteArray, keyBytes32: ByteArray): ByteArray? {
        if (keyBytes32.size != 32 || sealed.size <= GCM_IV_BYTES + 16) return null
        return try {
            val iv = sealed.copyOfRange(0, GCM_IV_BYTES)
            val ct = sealed.copyOfRange(GCM_IV_BYTES, sealed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes32, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            val padded = cipher.doFinal(ct)
            unpadThenDecompress(padded)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Backward-compatible receiver helper for encrypted ACAP frames, v2 compress-then-pad frames,
     * and legacy v1 zero-padded frames.
     */
    fun openOrUnpad(payload: ByteArray, isEncrypted: Boolean, keyBytes32: ByteArray?): ByteArray? {
        if (isEncrypted) {
            return if (keyBytes32 != null) openPayload(payload, keyBytes32) else null
        }
        return unpadThenDecompress(payload) ?: unpadFromFixedBucket(payload)
    }

    /**
     * Legacy length-prefixed bucket pad helper (kept for compatibility with existing unit tests & callers).
     */
    fun padToFixedBucket(raw: ByteArray): ByteArray {
        val needed = raw.size + 2
        val targetSize = BUCKETS.firstOrNull { it >= needed } ?: (((needed + 63) / 64) * 64)
        val out = ByteArray(targetSize)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        buf.putShort(raw.size.coerceIn(0, 65_535).toShort())
        buf.put(raw)
        return out
    }

    fun unpadFromFixedBucket(padded: ByteArray): ByteArray? {
        if (padded.size < 2) return null
        val len = ByteBuffer.wrap(padded, 0, 2).order(ByteOrder.BIG_ENDIAN).short.toInt() and 0xFFFF
        if (len > padded.size - 2) return null
        return padded.copyOfRange(2, 2 + len)
    }

    /**
     * Rotating 32-bit ephemeral sender routing tag that changes every epoch window.
     */
    fun rotatingRoutingTag(
        stableNodeSecret: String,
        nowMs: Long = System.currentTimeMillis(),
        epochSeconds: Long = DEFAULT_EPOCH_SECONDS
    ): Int {
        val epoch = (nowMs / 1000L) / epochSeconds.coerceAtLeast(60L)
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(stableNodeSecret.toByteArray(Charsets.UTF_8))
        digest.update(ByteBuffer.allocate(8).putLong(epoch).array())
        val hash = digest.digest()
        return ByteBuffer.wrap(hash, 0, 4).order(ByteOrder.BIG_ENDIAN).int
    }

    private fun deflateRaw(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_SPEED, true)
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream(input.size)
        val buf = ByteArray(256)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun inflateRaw(input: ByteArray, maxOutputBytes: Int): ByteArray? {
        return try {
            val inflater = Inflater(true)
            inflater.setInput(input)
            val out = ByteArrayOutputStream(input.size * 2)
            val buf = ByteArray(256)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                if (out.size() + n > maxOutputBytes) {
                    inflater.end()
                    return null
                }
                out.write(buf, 0, n)
            }
            inflater.end()
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }
}
