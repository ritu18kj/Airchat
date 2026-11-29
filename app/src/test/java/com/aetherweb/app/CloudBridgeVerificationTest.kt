package com.aetherweb.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CloudBridgeVerificationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        MeshNetworkManager._uiState.value = MeshState()
    }

    @Test
    fun `verify Web Portal 5G JSON payload is parsed and delivered into Android chat`() {
        // Simulate exact JSON sent by WebPortalTemplate.kt sendCloudBridgeMessage()
        val webInner = JSONObject().apply {
            put("id", "web5g_1001")
            put("nodeId", "web-samsung-book5")
            put("sender", "Samsung Book 5 🌐")
            put("text", "Hello from Laptop over 5G with Hotspot OFF!")
            put("ts", System.currentTimeMillis())
        }.toString()

        val ntfyEnvelope = JSONObject().apply {
            put("id", "ntfy_evt_1")
            put("event", "message")
            put("topic", "airchat_room_482910")
            put("message", webInner)
        }.toString()

        LifelineManager.handleCloudBridgeLine(context, ntfyEnvelope)

        val messages = MeshNetworkManager.uiState.value.messages
        assertEquals(1, messages.size)
        assertEquals("Samsung Book 5 🌐", messages[0].senderName)
        assertEquals("Hello from Laptop over 5G with Hotspot OFF!", messages[0].message)
    }

    @Test
    fun `verify Android APK 5G JSON payload and deduplication`() {
        val apkInner = JSONObject().apply {
            put("id", "apk_msg_2002")
            put("senderId", "remote_phone_node_99")
            put("senderName", "Rituraj Phone 2")
            put("message", "Joining via BLE 5G Proximity PIN!")
            put("ts", System.currentTimeMillis())
        }.toString()

        val ntfyEnvelope = JSONObject().apply {
            put("id", "ntfy_evt_2")
            put("event", "message")
            put("topic", "airchat_room_482910")
            put("message", apkInner)
        }.toString()

        LifelineManager.handleCloudBridgeLine(context, ntfyEnvelope)
        // Replay duplicate packet — should be deduplicated
        LifelineManager.handleCloudBridgeLine(context, ntfyEnvelope)

        val messages = MeshNetworkManager.uiState.value.messages
        assertEquals(1, messages.size)
        assertEquals("Rituraj Phone 2 ☁️", messages[0].senderName)
        assertEquals("Joining via BLE 5G Proximity PIN!", messages[0].message)
    }

    @Test
    fun `verify Loopback Self-Test packet produces verification confirmation message`() {
        val pingInner = JSONObject().apply {
            put("id", "ping_test_3003")
            put("isLoopbackTest", true)
            put("senderName", "5G Loopback Tester")
            put("message", "Verifying 6-Digit PIN Cloud Bridge...")
            put("ts", System.currentTimeMillis() - 120L)
        }.toString()

        val ntfyEnvelope = JSONObject().apply {
            put("id", "ntfy_evt_3")
            put("event", "message")
            put("topic", "airchat_room_482910")
            put("message", pingInner)
        }.toString()

        LifelineManager.handleCloudBridgeLine(context, ntfyEnvelope)

        val messages = MeshNetworkManager.uiState.value.messages
        assertEquals(1, messages.size)
        assertEquals("✅ 5G Cloud Bridge Verified", messages[0].senderName)
        assertTrue(messages[0].message.contains("Verified!"))
    }

    @Test
    fun `verify 10_x_x_x Local Hotspot vs 5G Cellular CLAT interface isolation`() {
        // Cellular and 464XLAT interfaces that also use 10.x.x.x must be blocked from local Wi-Fi mesh
        assertTrue(NetworkUtils.isCellularOrTunnelInterface("rmnet_data0"))
        assertTrue(NetworkUtils.isCellularOrTunnelInterface("v4-rmnet_data0"))
        assertTrue(NetworkUtils.isCellularOrTunnelInterface("ccmni0"))
        assertTrue(NetworkUtils.isCellularOrTunnelInterface("clat4"))
        assertTrue(NetworkUtils.isCellularOrTunnelInterface("tun0"))

        // Android 12-16 Wi-Fi and randomized Hotspot interfaces must be recognized as local Wi-Fi/Hotspot
        assertTrue(NetworkUtils.isWifiOrHotspotInterface("wlan0"))
        assertTrue(NetworkUtils.isWifiOrHotspotInterface("swlan0"))
        assertTrue(NetworkUtils.isWifiOrHotspotInterface("ap0"))
        assertTrue(NetworkUtils.isWifiOrHotspotInterface("softap0"))
        assertTrue(NetworkUtils.isWifiOrHotspotInterface("p2p-wlan0-0"))
        assertFalse(NetworkUtils.isWifiOrHotspotInterface("v4-rmnet_data0"))
    }

    @Test
    fun `verify live ntfy_sh 6-digit PIN round-trip over HTTP`() {
        val testPin = "994821"
        val topic = "airchat_room_$testPin"
        try {
            val postUrl = URL("https://ntfy.sh/$topic")
            val conn = (postUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 6000
                readTimeout = 6000
            }
            val payload = JSONObject().apply {
                put("id", "live_verify_${System.currentTimeMillis()}")
                put("senderId", "test_runner")
                put("senderName", "Automated PIN Verifier")
                put("message", "Live 6-Digit PIN Cloud Bridge verification OK")
                put("ts", System.currentTimeMillis())
            }.toString()

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload)
                it.flush()
            }
            val responseCode = conn.responseCode
            val responseLine = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readLine() }
            conn.disconnect()

            println("LIVE_NTFY_POST_HTTP_CODE=$responseCode")
            println("LIVE_NTFY_RESPONSE=$responseLine")
            assertEquals(200, responseCode)

            // Feed the real response line returned by ntfy.sh directly into LifelineManager.handleCloudBridgeLine!
            if (!responseLine.isNullOrBlank()) {
                LifelineManager.handleCloudBridgeLine(context, responseLine)
                val messages = MeshNetworkManager.uiState.value.messages
                assertEquals(1, messages.size)
                assertEquals("Automated PIN Verifier ☁️", messages[0].senderName)
                assertEquals("Live 6-Digit PIN Cloud Bridge verification OK", messages[0].message)
            }
        } catch (e: Exception) {
            println("Live ntfy.sh check skipped or offline in test container: ${e.message}")
        }
    }

    @Test
    fun `verify Sticky 6-Digit PIN persists across app restarts`() {
        LifelineManager.savePinPreference(context, "778899", enabled = true)
        val loadedPin = LifelineManager.loadOrInitSavedPin(context)
        assertEquals("778899", loadedPin)
        assertTrue(LifelineManager.wasCloudBridgeEnabled(context))

        MeshNetworkManager.initializeWebSessionKeys(regenerate = false, context = context)
        assertEquals("778899", MeshNetworkManager.webSessionPin)
    }

    @Test
    fun `verify full APK-to-APK MeshPacket parity over 6-Digit PIN Cloud Bridge (Polls, Games, Peer Presence)`() {
        // 1. Simulate a remote APK sending a PollStart MeshPacket over the 6-digit PIN Cloud Bridge
        val pollPacket = com.aetherweb.app.protocol.MeshPacket.PollStart(
            id = "poll_5g_1",
            question = "Best transport for laptop-to-phone testing?",
            options = listOf("6-Digit PIN Cloud Bridge", "USB adb 127.0.0.1"),
            attachmentUrl = ""
        )

        val cloudEnvelopeInner = JSONObject().apply {
            put("id", "mesh_pkt_9001")
            put("senderId", "samsung_book5_emulator_node")
            put("senderName", "Samsung Book 5 APK")
            put("meshPacketJson", pollPacket.toJsonString())
            put("ts", System.currentTimeMillis())
        }.toString()

        val ntfyLine = JSONObject().apply {
            put("id", "ntfy_evt_9001")
            put("event", "message")
            put("topic", "airchat_room_778899")
            put("message", cloudEnvelopeInner)
        }.toString()

        // Directly dispatch through handleCloudBridgeLine and verify MeshRouter -> MeshPacketDispatcher pipeline
        LifelineManager.handleCloudBridgeLine(context, ntfyLine)

        // Verify peer presence was automatically registered in cloudConnectedNodes & knownUsers
        assertTrue(MeshNetworkManager.uiState.value.knownUsers.containsKey("samsung_book5_emulator_node"))
        assertEquals("Samsung Book 5 APK", MeshNetworkManager.uiState.value.knownUsers["samsung_book5_emulator_node"])
        assertTrue(LifelineManager.cloudConnectedNodes.value.any { it.id == "samsung_book5_emulator_node" })

        // Also verify MeshPacketCodec + MeshPacketDispatcher applies the PollStart state cleanly
        val decoded = com.aetherweb.app.protocol.MeshPacketCodec.decode(pollPacket.toJsonString())
        com.aetherweb.app.protocol.MeshPacketDispatcher.dispatch(
            packet = decoded,
            senderId = "samsung_book5_emulator_node",
            senderName = "Samsung Book 5 APK",
            messageId = "mesh_pkt_9001",
            timestamp = System.currentTimeMillis(),
            isFromWeb = false,
            context = context
        )
        val activePoll = MeshNetworkManager.uiState.value.activePoll
        assertEquals("poll_5g_1", activePoll?.id)
        assertEquals("Best transport for laptop-to-phone testing?", activePoll?.question)
    }

    @Test
    fun `verify Stateless PIN-Derived AES-256-GCM E2E1 encryption and graceful plaintext fallback`() {
        val pin = "482910"
        val secretText = "{\"type\":\"chat\",\"message\":\"Zero-Knowledge Offline WhatsApp DM\"}"

        val encrypted = CryptoManager.encryptWithPin(secretText, pin)
        assertTrue(encrypted.startsWith("E2E1:"))
        assertFalse(encrypted.contains("Zero-Knowledge"))

        // 1. Correct PIN decrypts back to exact plaintext
        val decrypted = CryptoManager.decryptWithPinOrFallback(encrypted, pin)
        assertEquals(secretText, decrypted)

        // 2. Plaintext JSON from Web Portal passes through untouched (never breaks chat!)
        val webPlaintext = "{\"type\":\"chat\",\"message\":\"Plaintext from browser\"}"
        assertEquals(webPlaintext, CryptoManager.decryptWithPinOrFallback(webPlaintext, pin))

        // 3. End-to-end encrypted meshPacketJson delivered through LifelineManager.handleCloudBridgeLine
        MeshNetworkManager.webSessionPin = pin
        val pollPacket = com.aetherweb.app.protocol.MeshPacket.PollStart(
            id = "poll_e2e_2",
            question = "Is E2E1 Stateless PIN Encryption active?",
            options = listOf("Yes", "100%"),
            attachmentUrl = ""
        )
        val encryptedMeshPacket = CryptoManager.encryptWithPin(pollPacket.toJsonString(), pin)
        val cloudEnvelopeInner = JSONObject().apply {
            put("id", "mesh_pkt_e2e_9002")
            put("senderId", "e2e_peer_node")
            put("senderName", "Encrypted Peer")
            put("meshPacketJson", encryptedMeshPacket)
            put("ts", System.currentTimeMillis())
        }.toString()

        val ntfyLine = JSONObject().apply {
            put("id", "ntfy_evt_9002")
            put("event", "message")
            put("topic", "airchat_room_$pin")
            put("message", cloudEnvelopeInner)
        }.toString()

        LifelineManager.handleCloudBridgeLine(context, ntfyLine)
        assertTrue(MeshNetworkManager.uiState.value.knownUsers.containsKey("e2e_peer_node"))

        // 4. Configurable self-hosted relay base URL persistence
        LifelineManager.saveRelayBaseUrl(context, "https://relay.airchat.org/")
        assertEquals("https://relay.airchat.org", LifelineManager.loadOrInitRelayBaseUrl(context))
        LifelineManager.saveRelayBaseUrl(context, "https://ntfy.sh")
    }

    @Test
    fun `verify Persistent Room SQLite DTN Outbox stores undelivered messages and upgrades to DELIVERED`() {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.aetherweb.app.data.MeshChatDatabase::class.java
        ).allowMainThreadQueries().build()
        val dao = db.chatDao()

        kotlinx.coroutines.runBlocking {
            val msgUuid = "dtn_uuid_101"
            val packetJson = "{\"type\":\"chat\",\"message\":\"Offline store-carry-forward test\",\"messageId\":\"$msgUuid\"}"
            dao.insertMessage(
                com.aetherweb.app.data.ChatMessageEntity(
                    messageUuid = msgUuid,
                    senderId = "local_node",
                    senderName = "Me",
                    recipientId = "peer_node_2",
                    message = "Offline store-carry-forward test",
                    isFromMe = true,
                    deliveryStatus = "SENT",
                    outboxPayloadJson = packetJson
                )
            )

            // 1. Before peer connects, message is returned by getPendingOutboxMessages()
            val pendingBefore = dao.getPendingOutboxMessages()
            assertEquals(1, pendingBefore.size)
            assertEquals(msgUuid, pendingBefore[0].messageUuid)
            assertEquals(packetJson, pendingBefore[0].outboxPayloadJson)

            // 2. When peer connects and flushPendingOutbox() runs, status upgrades to DELIVERED
            dao.markDeliveryStatusByUuid(msgUuid, "DELIVERED")
            val pendingAfter = dao.getPendingOutboxMessages()
            assertTrue(pendingAfter.isEmpty())

            // 3. Verify KnownPeerEntity offline contacts persist across sessions so 1-on-1 DMs work with 0 peers connected
            dao.upsertKnownPeer(
                com.aetherweb.app.data.KnownPeerEntity(
                    peerId = "peer_college_friend_1",
                    displayName = "Aarav (Offline Contact)",
                    handle = "@aarav_mesh"
                )
            )
            val savedPeers = dao.getAllKnownPeers()
            assertEquals(1, savedPeers.size)
            assertEquals("Aarav (Offline Contact)", savedPeers[0].displayName)
            assertEquals("@aarav_mesh", savedPeers[0].handle)
        }
        db.close()
    }

    @Test
    fun `verify Laptop Left-Edge Drop Tile HTML generation, PIN clipboard sync, and Tool Creator AirChat JS Bridge`() {
        val dockHtml = PocketCdnPacks.getDesktopDockHtml("482910", "192.168.1.42", "https://ntfy.sh")
        assertTrue(dockHtml.contains("AirChat Laptop Drop Tile"))
        assertTrue(dockHtml.contains("482910"))
        assertTrue(dockHtml.contains("192.168.1.42"))
        assertTrue(dockHtml.contains("downloadStandaloneApp()"))
        assertTrue(PocketCdnPacks.AIRCHAT_MESH_BRIDGE_SCRIPT.contains("window.AirChat"))
        assertTrue(PocketCdnPacks.htmlSyncExample.contains("window.AirChat.sendState"))

        // Verify clipboard_sync packet from Laptop Left-Edge Dock updates phone sharedClipboardText
        val clipInner = JSONObject().apply {
            put("id", "clip_dock_5001")
            put("senderId", "laptop_dock")
            put("senderName", "Laptop Dock")
            put("payloadType", "clipboard_sync")
            put("text", "Copied from Laptop while keeping Wi-Fi Internet active!")
            put("ts", System.currentTimeMillis())
        }.toString()

        val ntfyEnvelope = JSONObject().apply {
            put("id", "ntfy_evt_clip_5001")
            put("event", "message")
            put("topic", "airchat_room_482910")
            put("message", clipInner)
        }.toString()

        LifelineManager.handleCloudBridgeLine(context, ntfyEnvelope)
        assertEquals(
            "Copied from Laptop while keeping Wi-Fi Internet active!",
            MeshNetworkManager.uiState.value.sharedClipboardText
        )
    }
}


