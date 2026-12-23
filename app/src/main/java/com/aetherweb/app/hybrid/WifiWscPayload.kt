package com.aetherweb.app.hybrid

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin Wi-Fi Simple Configuration (WSC) binary TLV encoder for MIME type
 * `application/vnd.wfa.wsc` + ISO/IEC 7816-4 NFC Forum Type 4 Tag APDU state machine.
 *
 * Emulating this via Android Host Card Emulation (HCE) allows another Android phone
 * to tap back-to-back and join AirChat's Wi-Fi hotspot natively with zero QR scan.
 */
object WifiWscPayload {
    const val MIME_TYPE = "application/vnd.wfa.wsc"

    private const val ATTR_CREDENTIAL = 0x100E
    private const val ATTR_NETWORK_INDEX = 0x1026
    private const val ATTR_SSID = 0x1045
    private const val ATTR_AUTH_TYPE = 0x1003
    private const val ATTR_ENC_TYPE = 0x100F
    private const val ATTR_NETWORK_KEY = 0x1027
    private const val ATTR_MAC_ADDRESS = 0x1020

    const val AUTH_OPEN = 0x0001
    const val AUTH_WPA2_PERSONAL = 0x0020
    const val ENC_NONE = 0x0001
    const val ENC_AES = 0x0008

    fun buildWscCredentialTlv(ssid: String, password: String): ByteArray {
        val isOpen = password.isBlank() || password == "PRIVATE"
        val credInner = ByteArrayOutputStream()
        writeTlvBytes(credInner, ATTR_NETWORK_INDEX, byteArrayOf(0x01))
        writeTlvBytes(credInner, ATTR_SSID, ssid.toByteArray(Charsets.UTF_8))
        writeTlvU16(credInner, ATTR_AUTH_TYPE, if (isOpen) AUTH_OPEN else AUTH_WPA2_PERSONAL)
        writeTlvU16(credInner, ATTR_ENC_TYPE, if (isOpen) ENC_NONE else ENC_AES)
        if (!isOpen) {
            writeTlvBytes(credInner, ATTR_NETWORK_KEY, password.toByteArray(Charsets.UTF_8))
        }
        // Broadcast wildcard MAC per Android WSC parser expectations
        writeTlvBytes(credInner, ATTR_MAC_ADDRESS, byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()))

        val outer = ByteArrayOutputStream()
        writeTlvBytes(outer, ATTR_CREDENTIAL, credInner.toByteArray())
        return outer.toByteArray()
    }

    /**
     * Wraps the raw WSC TLV payload into a single-record NDEF message (MIME `application/vnd.wfa.wsc`).
     */
    fun buildWifiNdefMessage(ssid: String, password: String): ByteArray {
        val typeBytes = MIME_TYPE.toByteArray(Charsets.US_ASCII)
        val payload = buildWscCredentialTlv(ssid, password)
        return buildNdefMimeRecord(typeBytes, payload)
    }

    /**
     * Wraps a dual LAN+Internet Drop URL into a Well-Known URI NDEF record (`https://` / `http://`).
     */
    fun buildUriNdefMessage(url: String): ByteArray {
        val (prefixCode, body) = when {
            url.startsWith("https://") -> 0x04.toByte() to url.removePrefix("https://")
            url.startsWith("http://") -> 0x03.toByte() to url.removePrefix("http://")
            else -> 0x00.toByte() to url
        }
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val payload = ByteArray(1 + bodyBytes.size)
        payload[0] = prefixCode
        System.arraycopy(bodyBytes, 0, payload, 1, bodyBytes.size)

        val isShort = payload.size <= 255
        val header = ((0xC1) or (if (isShort) 0x10 else 0x00)).toByte() // MB|ME|SR?|TNF=WELL_KNOWN(1)
        val out = ByteArrayOutputStream()
        out.write(header.toInt())
        out.write(1) // Type length ("U")
        if (isShort) {
            out.write(payload.size)
        } else {
            writeInt32Be(out, payload.size)
        }
        out.write('U'.code)
        out.write(payload)
        return out.toByteArray()
    }

    private fun buildNdefMimeRecord(typeBytes: ByteArray, payload: ByteArray): ByteArray {
        val isShort = payload.size <= 255
        // MB=1, ME=1, CF=0, SR=isShort, IL=0, TNF=0x02 (MIME Media)
        val flags = 0xC2 or (if (isShort) 0x10 else 0x00)
        val out = ByteArrayOutputStream()
        out.write(flags)
        out.write(typeBytes.size)
        if (isShort) {
            out.write(payload.size)
        } else {
            writeInt32Be(out, payload.size)
        }
        out.write(typeBytes)
        out.write(payload)
        return out.toByteArray()
    }

    private fun writeTlvU16(out: ByteArrayOutputStream, tag: Int, value: Int) {
        writeU16Be(out, tag)
        writeU16Be(out, 2)
        writeU16Be(out, value)
    }

    private fun writeTlvBytes(out: ByteArrayOutputStream, tag: Int, value: ByteArray) {
        writeU16Be(out, tag)
        writeU16Be(out, value.size)
        out.write(value)
    }

    private fun writeU16Be(out: ByteArrayOutputStream, v: Int) {
        out.write((v shr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeInt32Be(out: ByteArrayOutputStream, v: Int) {
        out.write((v shr 24) and 0xFF)
        out.write((v shr 16) and 0xFF)
        out.write((v shr 8) and 0xFF)
        out.write(v and 0xFF)
    }
}

/**
 * ISO/IEC 7816-4 NFC Forum Type 4 Tag APDU state machine.
 * Handles SELECT AID (`D2760000850101`), SELECT CC (`E103`), SELECT NDEF (`E104`),
 * and chunked `READ BINARY` commands cleanly.
 */
class NdefType4TagMachine {
    companion object {
        val NDEF_AID = byteArrayOf(0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01)
        val CC_FILE_ID = byteArrayOf(0xE1.toByte(), 0x03)
        val NDEF_FILE_ID = byteArrayOf(0xE1.toByte(), 0x04)

        val SW_OK = byteArrayOf(0x90.toByte(), 0x00)
        val SW_FILE_NOT_FOUND = byteArrayOf(0x6A, 0x82.toByte())
        val SW_WRONG_P1P2 = byteArrayOf(0x6A, 0x86.toByte())
        val SW_OFFSET_OUT_OF_RANGE = byteArrayOf(0x6B, 0x00)
        val SW_CONDITIONS_NOT_SATISFIED = byteArrayOf(0x69, 0x85.toByte())
        val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D, 0x00)

        // NFC Forum Type 4 v2.0 read-only Capability Container (15 bytes)
        val CC_BYTES = byteArrayOf(
            0x00, 0x0F,       // CCLEN = 15 bytes
            0x20,             // Mapping Version 2.0
            0x00, 0xF6.toByte(), // MLe max read size (246 bytes)
            0x00, 0xF6.toByte(), // MLc max write size (246 bytes)
            0x04, 0x06,       // NDEF File Control TLV (Tag=0x04, Len=0x06)
            0xE1.toByte(), 0x04, // File ID = E104
            0x04, 0x00,       // Max NDEF size = 1024 bytes
            0x00,             // Read access = granted without security
            0xFF.toByte()     // Write access = read-only
        )
    }

    private enum class SelectedFile { NONE, CC, NDEF }

    private var appSelected = false
    private var selectedFile = SelectedFile.NONE
    @Volatile
    private var ndefFileBytes: ByteArray = ByteArray(2) // 2-byte big-endian length prefix

    fun setNdefMessage(messageBytes: ByteArray) {
        val len = messageBytes.size.coerceAtMost(1022)
        val buf = ByteArray(2 + len)
        ByteBuffer.wrap(buf).order(ByteOrder.BIG_ENDIAN).putShort(len.toShort())
        System.arraycopy(messageBytes, 0, buf, 2, len)
        ndefFileBytes = buf
    }

    fun reset() {
        appSelected = false
        selectedFile = SelectedFile.NONE
    }

    fun processApdu(apdu: ByteArray?): ByteArray {
        if (apdu == null || apdu.size < 4) return SW_INS_NOT_SUPPORTED
        val ins = apdu[1].toInt() and 0xFF
        val p1 = apdu[2].toInt() and 0xFF
        val p2 = apdu[3].toInt() and 0xFF

        return when (ins) {
            0xA4 -> handleSelect(apdu, p1, p2)
            0xB0 -> handleReadBinary(apdu, p1, p2)
            else -> SW_INS_NOT_SUPPORTED
        }
    }

    private fun handleSelect(apdu: ByteArray, p1: Int, p2: Int): ByteArray {
        if (apdu.size < 5) return SW_FILE_NOT_FOUND
        val lc = apdu[4].toInt() and 0xFF
        if (apdu.size < 5 + lc) return SW_FILE_NOT_FOUND
        val data = apdu.copyOfRange(5, 5 + lc)

        return when {
            p1 == 0x04 && p2 == 0x00 -> {
                if (data.contentEquals(NDEF_AID)) {
                    appSelected = true
                    selectedFile = SelectedFile.NONE
                    SW_OK
                } else {
                    appSelected = false
                    selectedFile = SelectedFile.NONE
                    SW_FILE_NOT_FOUND
                }
            }
            p1 == 0x00 && (p2 == 0x0C || p2 == 0x00) -> {
                if (!appSelected) return SW_CONDITIONS_NOT_SATISFIED
                when {
                    data.contentEquals(CC_FILE_ID) -> {
                        selectedFile = SelectedFile.CC
                        SW_OK
                    }
                    data.contentEquals(NDEF_FILE_ID) -> {
                        selectedFile = SelectedFile.NDEF
                        SW_OK
                    }
                    else -> {
                        selectedFile = SelectedFile.NONE
                        SW_FILE_NOT_FOUND
                    }
                }
            }
            else -> SW_WRONG_P1P2
        }
    }

    private fun handleReadBinary(apdu: ByteArray, p1: Int, p2: Int): ByteArray {
        if (!appSelected) return SW_CONDITIONS_NOT_SATISFIED
        val fileBytes = when (selectedFile) {
            SelectedFile.CC -> CC_BYTES
            SelectedFile.NDEF -> ndefFileBytes
            SelectedFile.NONE -> return SW_CONDITIONS_NOT_SATISFIED
        }
        val offset = ((p1 and 0x7F) shl 8) or p2
        val rawLe = if (apdu.size >= 5) apdu[4].toInt() and 0xFF else fileBytes.size
        val le = if (rawLe == 0) 256 else rawLe
        if (offset > fileBytes.size) return SW_OFFSET_OUT_OF_RANGE

        val end = (offset + le).coerceAtMost(fileBytes.size)
        val slice = fileBytes.copyOfRange(offset, end)
        val resp = ByteArray(slice.size + 2)
        System.arraycopy(slice, 0, resp, 0, slice.size)
        resp[slice.size] = SW_OK[0]
        resp[slice.size + 1] = SW_OK[1]
        return resp
    }
}
