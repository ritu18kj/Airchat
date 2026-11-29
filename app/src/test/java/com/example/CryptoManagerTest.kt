package com.example

import com.aetherweb.app.CryptoManager
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CryptoManagerTest {
    @Test
    fun testCrypto() {
        val crypto = CryptoManager()
        val msg = "123:node1:hello world:999"
        val sig = crypto.sign(msg)
        val pub = crypto.publicKeyBase64
        val isValid = CryptoManager.verify(msg, sig, pub)
        assertTrue(isValid)
    }

    @Test
    fun testPinKeyDerivationAndAesGcm() {
        val pin = "842195"
        val salt = CryptoManager.generateSalt(16)
        assertEquals(16, salt.size)

        val key1 = CryptoManager.deriveKeyFromPin(pin, salt)
        val key2 = CryptoManager.deriveKeyFromPin(pin, salt)
        assertArrayEquals(key1.encoded, key2.encoded)

        val plaintext = "{\"sender\":\"Web Client\",\"message\":\"Zero-intercept test 🚀\"}"
        val encrypted = CryptoManager.encryptAES(plaintext, key1)
        assertNotEquals(plaintext, encrypted)

        val decrypted = CryptoManager.decryptAES(encrypted, key2)
        assertEquals(plaintext, decrypted)
    }

    @Test
    fun testHexConversionAndFingerprint() {
        val sample = byteArrayOf(0x00, 0x0F, 0x1A, 0xFF.toByte())
        val hex = CryptoManager.bytesToHex(sample)
        assertEquals("000f1aff", hex.lowercase())

        val back = CryptoManager.hexToBytes(hex)
        assertArrayEquals(sample, back)

        val key = CryptoManager.generateAESKey()
        val fp = CryptoManager.fingerprint(key)
        assertNotNull(fp)
        assertEquals(16, fp.length)
    }
}
