package com.aetherweb.app

import com.aetherweb.app.hybrid.RelayConfigStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayConfigStoreTest {

    @Test
    fun encodeAndDecodePublicEnvelopeRoundTrip() {
        val bytes = RelayConfigStore.encodeChatEnvelope(
            senderId = "node-alpha",
            senderName = "Aarav",
            text = "Hello | world 🌍 across cities!",
            recipientId = null,
            messageId = "msg-123",
            timestampMs = 1735100000000L
        )
        val decoded = RelayConfigStore.decodeChatEnvelope(bytes)
        assertNotNull(decoded)
        assertEquals("msg-123", decoded!!.messageId)
        assertEquals("node-alpha", decoded.senderId)
        assertEquals("Aarav", decoded.senderName)
        assertNull(decoded.recipientId)
        assertEquals("Hello | world 🌍 across cities!", decoded.text)
        assertEquals(1735100000000L, decoded.timestampMs)
    }

    @Test
    fun encodeAndDecodeDmEnvelopePreservesRecipientId() {
        val bytes = RelayConfigStore.encodeChatEnvelope(
            senderId = "node-1",
            senderName = "Maya",
            text = "Secret DM",
            recipientId = "node-2",
            messageId = "dm-42",
            timestampMs = 1735100050000L
        )
        val decoded = RelayConfigStore.decodeChatEnvelope(bytes)
        assertNotNull(decoded)
        assertEquals("node-2", decoded!!.recipientId)
        assertEquals("Secret DM", decoded.text)
        assertEquals("Maya", decoded.senderName)
    }

    @Test
    fun decodePlainTextFallsBackCleanly() {
        val decoded = RelayConfigStore.decodeChatEnvelope(
            "plain legacy message".toByteArray(Charsets.UTF_8),
            fallbackSenderId = "wan_global"
        )
        assertNotNull(decoded)
        assertEquals("wan_global", decoded!!.senderId)
        assertEquals("Online Friend", decoded.senderName)
        assertEquals("plain legacy message", decoded.text)
        assertNull(decoded.recipientId)
        assertTrue(decoded.messageId.startsWith("wan_"))
    }

    @Test
    fun decodeMalformedOrEmptyEnvelopeReturnsNull() {
        assertNull(RelayConfigStore.decodeChatEnvelope(ByteArray(0)))
        assertNull(RelayConfigStore.decodeChatEnvelope("   ".toByteArray(Charsets.UTF_8)))
        assertNull(RelayConfigStore.decodeChatEnvelope("ACWAN1|only|two".toByteArray(Charsets.UTF_8)))
        assertNull(RelayConfigStore.decodeChatEnvelope("ACWAN1|!!!|b|c|d|e|123".toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun relayLinkRoundTripWithSpecialChars() {
        val original = com.aetherweb.app.hybrid.RelayConfig(
            url = "wss://relay.example.com/ws",
            roomId = "room-alpha:1",
            passphrase = "my pass & key+1",
            enabled = true
        )
        val link = RelayConfigStore.encodeRelayLink(original)
        assertNotNull(link)
        assertTrue(link!!.startsWith("airchat://relay?"))
        val decoded = RelayConfigStore.decodeRelayLink(link)
        assertNotNull(decoded)
        assertEquals(original.url, decoded!!.url)
        assertEquals(original.roomId, decoded.roomId)
        assertEquals(original.passphrase, decoded.passphrase)
        assertTrue(decoded.enabled)
    }

    @Test
    fun relayLinkRejectsInvalidUrlsAndNonRelaySchemes() {
        assertNull(RelayConfigStore.encodeRelayLink(com.aetherweb.app.hybrid.RelayConfig(url = "ftp://bad")))
        assertNull(RelayConfigStore.encodeRelayLink(com.aetherweb.app.hybrid.RelayConfig(url = "")))
        assertNull(RelayConfigStore.decodeRelayLink("airchat://id?peer=abc"))
        assertNull(RelayConfigStore.decodeRelayLink("airchat://relay?room=test"))
        assertNull(RelayConfigStore.decodeRelayLink("airchat://relay?url=javascript:alert(1)"))
    }
}
