package com.aetherweb.app

import com.aetherweb.app.acap.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/**
 * Automated verification suite for ACAP v1 (AirChat Adaptive Protocol).
 * Verifies binary wire compression, CRC-16 corruption rejection, XOR parity FEC
 * self-healing, selective NACK, ETX + battery relay scoring, Bloom DTN sync,
 * hysteresis degradation ladder, and multi-hop stress survival under heavy loss.
 */
class AcapProtocolTest {

    @Test
    fun `binary codec round-trip and wire reduction vs JSON envelope`() {
        val text = "SOS: Need help near Block C rooftop staircase. Battery low, 3 people here."
        val packet = AcapPacket(
            msgId = AcapCodec.compactMsgId("550e8400-e29b-41d4-a716-446655440000"),
            senderId = AcapCodec.compactNodeId("node_alpha_001"),
            type = AcapMessageType.SOS_BEACON,
            priority = AcapPriority.P0_SOS,
            ttl = 7,
            hopCount = 0,
            flags = AcapFlags.DTN_CARRY or AcapFlags.ACK_REQUIRED,
            payload = text.toByteArray(Charsets.UTF_8)
        )

        val wire = AcapCodec.encode(packet, autoCompress = true)
        val jsonEnvelope = """{"messageId":"550e8400-e29b-41d4-a716-446655440000","senderId":"node_alpha_001","senderName":"Pixel_8","ttl":7,"payload":"$text","timestamp":1766432400000,"nonce":982734928374,"signature":"MEQCIAbcdef1234567890","publicKey":"MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE"}"""
        val jsonBytes = jsonEnvelope.toByteArray(Charsets.UTF_8).size

        assertTrue("Expected ACAP (${wire.size}B) to be at least 2.5x smaller than JSON (${jsonBytes}B)", wire.size * 2.5f <= jsonBytes)

        val decoded = AcapCodec.decode(wire)
        assertTrue(decoded is AcapDecodeResult.Ok)
        val ok = (decoded as AcapDecodeResult.Ok).packet
        assertEquals(packet.msgId, ok.msgId)
        assertEquals(packet.senderId, ok.senderId)
        assertEquals(AcapMessageType.SOS_BEACON, ok.type)
        assertEquals(AcapPriority.P0_SOS, ok.priority)
        assertEquals(text, String(ok.payload, Charsets.UTF_8))
    }

    @Test
    fun `crc16 rejects single-bit corrupted frame`() {
        val packet = AcapPacket(
            msgId = 42L,
            senderId = 99,
            type = AcapMessageType.TEXT,
            priority = AcapPriority.P3_TEXT_DTN,
            ttl = 5,
            payload = "Integrity check payload".toByteArray(Charsets.UTF_8)
        )
        val wire = AcapCodec.encode(packet, autoCompress = false)
        wire[wire.lastIndex] = (wire[wire.lastIndex].toInt() xor 0x01).toByte()

        val decoded = AcapCodec.decode(wire)
        assertTrue("Corrupted frame must be rejected by CRC-16", decoded is AcapDecodeResult.Invalid)
    }

    @Test
    fun `xor parity fec recovers dropped data shard without retransmission`() {
        val framer = AcapFecFramer(shardPayloadSize = 32, stripeSize = 3)
        val reassembler = AcapFecFramer.Reassembler(stripeSize = 3)
        val original = "Multi-hop mesh resilience: losing a shard should heal immediately via XOR parity!".toByteArray(Charsets.UTF_8)
        val shards = framer.fragment(msgId = 777L, rawBytes = original)

        // Drop shard index 1 from stripe 0 (keep 0, 2, and parity shard)
        var completed: AcapFecFramer.Reassembler.Result.Complete? = null
        for (s in shards) {
            if (s.shardIndex == 1) continue
            val res = reassembler.accept(s)
            if (res is AcapFecFramer.Reassembler.Result.Complete) {
                completed = res
            }
        }

        assertNotNull("Reassembler should reconstruct full message despite dropped shard", completed)
        assertTrue("Message should be flagged healedByFec=true", completed!!.healedByFec)
        assertArrayEquals(original, completed.bytes)
        assertEquals(1, reassembler.recoveredByFecCount)
    }

    @Test
    fun `selective nack lists only missing shard indices`() {
        val framer = AcapFecFramer(shardPayloadSize = 20, stripeSize = 3)
        val reassembler = AcapFecFramer.Reassembler(stripeSize = 3)
        val original = ByteArray(60) { it.toByte() } // 3 data shards + 1 parity shard
        val shards = framer.fragment(msgId = 999L, rawBytes = original)

        // Deliver only shard 0 (lose shards 1, 2, and parity)
        val res = reassembler.accept(shards[0])
        assertTrue(res is AcapFecFramer.Reassembler.Result.Pending)

        val nack = reassembler.buildNack(999L)
        assertNotNull(nack)
        val encoded = nack!!.encode()
        val decoded = AcapNack.decode(encoded)
        assertEquals(listOf(1, 2), decoded!!.missingIndices)
    }

    @Test
    fun `neighbor link table prioritizes healthy high-tier relay and respects battery floor`() {
        val table = NeighborLinkTable()
        val now = 1_000_000L

        table.recordObservation("low_bat", "LowBat", RadioTier.WIFI_DIRECT_LAN, rssiDbm = -45, delivered = true, batteryPercent = 12, nowMs = now)
        table.recordObservation("healthy_wifi", "RelayPro", RadioTier.WIFI_DIRECT_LAN, rssiDbm = -50, delivered = true, batteryPercent = 88, nowMs = now)
        table.recordObservation("weak_ble", "FarBle", RadioTier.BLE_LEGACY, rssiDbm = -95, delivered = false, batteryPercent = 90, nowMs = now)

        val bulkRelays = table.selectBestRelays(AcapPriority.P4_BULK, maxCount = 3, nowMs = now)
        assertEquals("healthy_wifi", bulkRelays.first().nodeId)
        assertFalse("Low battery node must not relay bulk traffic", bulkRelays.any { it.nodeId == "low_bat" })

        val sosRelays = table.selectBestRelays(AcapPriority.P0_SOS, maxCount = 3, nowMs = now)
        assertTrue("SOS must still allow low-battery emergency relay", sosRelays.any { it.nodeId == "low_bat" })
    }

    @Test
    fun `bloom summary anti-entropy identifies missing bundles cleanly`() {
        val localIds = listOf(101L, 202L, 303L, 404L, 505L)
        val remoteIds = listOf(101L, 303L, 505L)
        val encodedFilter = DtnSummaryFilter.encodeSyncPayload(remoteIds)
        assertEquals(32, encodedFilter.size)

        val remoteFilter = DtnSummaryFilter.fromBytes(encodedFilter)!!
        val missing = DtnSummaryFilter.computeMissingIds(localIds, remoteFilter)
        assertTrue(missing.contains(202L))
        assertTrue(missing.contains(404L))
        assertFalse(missing.contains(101L))
        assertFalse(missing.contains(303L))
    }

    @Test
    fun `adaptive mode downgrades immediately and upgrades with hysteresis`() {
        val ctrl = AcapAdaptiveModeController()
        ctrl.reset(AcapAdaptiveMode.LIVE_VIDEO)

        // Sudden drop -> instant downgrade
        val downgraded = ctrl.evaluate(estimatedKbps = 12f, rttMs = 450f, lossPercent = 35)
        assertEquals(AcapAdaptiveMode.WALKIE_TALKIE_PTT, downgraded)

        // First good sample must NOT jump immediately (prevents flapping)
        val firstGood = ctrl.evaluate(estimatedKbps = 900f, rttMs = 40f, lossPercent = 2)
        assertEquals(AcapAdaptiveMode.WALKIE_TALKIE_PTT, firstGood)

        // Second consecutive good sample upgrades cleanly
        val secondGood = ctrl.evaluate(estimatedKbps = 900f, rttMs = 40f, lossPercent = 2)
        assertEquals(AcapAdaptiveMode.LIVE_VIDEO, secondGood)
    }

    @Test
    fun `chaos fault injector enforces blackout and hop cap deterministically`() {
        val injector = ChaosFaultInjector(Random(7))
        injector.setConfig(ChaosConfig(enabled = true, packetLossPercent = 0, blackoutActive = true, maxHopsCap = 3))
        assertTrue(injector.shouldDrop(0))

        injector.setConfig(ChaosConfig(enabled = true, packetLossPercent = 0, blackoutActive = false, maxHopsCap = 3))
        assertFalse(injector.shouldDrop(2))
        assertTrue(injector.shouldDrop(3))
    }

    @Test
    fun `acap v1 dramatically beats naive json flood across 3 hops at 35 percent loss`() {
        val result = AcapBenchmarkRunner.runComparison(
            messagesCount = 50,
            hops = 3,
            perHopLossPercent = 35,
            seed = 2026L
        )
        assertTrue(
            "ACAP (${result.acapV1.deliveryRatePercent}%) must massively beat Naive (${result.naiveBaseline.deliveryRatePercent}%)",
            result.acapV1.deliveryRatePercent >= 85f &&
                result.acapV1.deliveryRatePercent > result.naiveBaseline.deliveryRatePercent + 50f
        )
        assertTrue(
            "ACAP wire frame (${result.singleMsgAcapBytes}B) must be far smaller than JSON (${result.singleMsgJsonBytes}B)",
            result.headerWireReductionX >= 2.5f
        )
    }

    @Test
    fun `trickle controller suppresses redundant normal traffic while letting sos punch through`() {
        val trickle = AcapTrickleController(defaultRedundancyK = 2, sosRedundancyK = 4)

        // First copy of normal text -> should transmit
        trickle.recordOverheard(1001L, nowMs = 1_000L)
        assertTrue(trickle.shouldTransmitAfterBackoff(1001L, AcapPriority.P3_TEXT_DTN, nowMs = 1_100L))

        // Second copy overheard before backoff expires -> suppressed!
        trickle.recordOverheard(1001L, nowMs = 1_200L)
        assertFalse(trickle.shouldTransmitAfterBackoff(1001L, AcapPriority.P3_TEXT_DTN, nowMs = 1_250L))
        assertEquals(1L, trickle.suppressedCount)

        // SOS with 3 overheard copies must STILL transmit (threshold k=4)
        trickle.recordOverheard(2002L, nowMs = 1_000L)
        trickle.recordOverheard(2002L, nowMs = 1_020L)
        trickle.recordOverheard(2002L, nowMs = 1_040L)
        assertTrue(trickle.shouldTransmitAfterBackoff(2002L, AcapPriority.P0_SOS, nowMs = 1_060L))
    }

    @Test
    fun `privacy fixed-bucket padding fits extended adv ceiling and rejects malformed input`() {
        val shortMsg = "hi".toByteArray(Charsets.UTF_8)
        val medMsg = ByteArray(90) { it.toByte() }
        val maxExtPayload = ByteArray(188) { (it * 3).toByte() }

        val pShort = AcapPrivacy.padToFixedBucket(shortMsg)
        val pMed = AcapPrivacy.padToFixedBucket(medMsg)
        val pMax = AcapPrivacy.padToFixedBucket(maxExtPayload)

        assertEquals(64, pShort.size)
        assertEquals(128, pMed.size)
        assertEquals(192, pMax.size)
        assertTrue("22B header + 192B bucket must fit <=220B Ext Adv", AcapCodec.HEADER_SIZE + pMax.size <= 220)

        assertArrayEquals(shortMsg, AcapPrivacy.unpadFromFixedBucket(pShort))
        assertArrayEquals(medMsg, AcapPrivacy.unpadFromFixedBucket(pMed))
        assertArrayEquals(maxExtPayload, AcapPrivacy.unpadFromFixedBucket(pMax))

        // Malformed prefix declaring more bytes than available
        assertNull(AcapPrivacy.unpadFromFixedBucket(byteArrayOf(0x00, 0x10, 0x01, 0x02)))
        assertNull(AcapPrivacy.unpadFromFixedBucket(byteArrayOf(0x00)))
    }

    @Test
    fun `rotating routing tag stays stable inside epoch and rotates across epochs`() {
        val secret = "airchat_device_secret_xyz"
        val epochMs = 15L * 60L * 1000L
        val t0 = 1_766_000_000_000L
        val bucketStart = (t0 / epochMs) * epochMs

        val tagA1 = AcapPrivacy.rotatingRoutingTag(secret, nowMs = bucketStart + 5_000L)
        val tagA2 = AcapPrivacy.rotatingRoutingTag(secret, nowMs = bucketStart + 60_000L)
        val tagNextEpoch = AcapPrivacy.rotatingRoutingTag(secret, nowMs = bucketStart + epochMs + 5_000L)

        assertEquals("Tag must remain identical within same 15m epoch", tagA1, tagA2)
        assertNotEquals("Tag must rotate on new 15m epoch", tagA1, tagNextEpoch)
    }

    @Test
    fun `voice burst framer packetizes for coded phy and recovers dropped shard via xor fec`() {
        val encodedSpeech = ByteArray(400) { (it xor 0x5A).toByte() } // ~0.67s @ AMR-NB 4.75 kbps
        val envelope = VoiceBurstFramer.VoiceBurstEnvelope(
            burstId = 8888L,
            codecCode = 1,
            durationMs = 670,
            encodedBytes = encodedSpeech
        )
        val frames = VoiceBurstFramer.packetizeForCodedPhy(envelope, senderTag = 0x123456, ttl = 5)
        assertTrue("Expected at least 4 frames (3 data + 1 parity), got ${frames.size}", frames.size >= 4)
        frames.forEach { wire ->
            assertTrue("Ext Adv voice frame ${wire.size}B must be <= 220B", wire.size <= 220)
        }

        // Drop frame index 1 and reassemble solely from remaining frames + XOR parity shard
        val reassembler = AcapFecFramer.Reassembler(stripeSize = 3)
        var completed: AcapFecFramer.Reassembler.Result.Complete? = null
        frames.forEachIndexed { idx, wire ->
            if (idx == 1) return@forEachIndexed
            val decoded = AcapCodec.decode(wire, autoDecompress = false) as AcapDecodeResult.Ok
            assertEquals(AcapMessageType.VOICE_BURST, decoded.packet.type)
            val shard = AcapShard.fromPayloadBytes(decoded.packet.payload)!!
            val res = reassembler.accept(shard)
            if (res is AcapFecFramer.Reassembler.Result.Complete) {
                completed = res
            }
        }

        assertNotNull("Voice burst must reconstruct despite dropped Coded PHY frame", completed)
        assertTrue(completed!!.healedByFec)
        val restored = VoiceBurstFramer.VoiceBurstEnvelope.fromBytes(completed!!.bytes)!!
        assertEquals(8888L, restored.burstId)
        assertEquals(670, restored.durationMs)
        assertArrayEquals(encodedSpeech, restored.encodedBytes)
    }

    @Test
    fun `auto router handles sos, sleep offload, web guest, blackout, crowd, far link, and 5ghz video`() {
        // 1. SOS overrides low battery floor and fires parallel radios
        val sos = AcapAutoRouter.decide(
            AcapDemand(AcapDemandIntent.SOS),
            AcapEnvContext(codedPhyHw = true, batteryPercent = 8, rssiDbm = -95)
        )
        assertEquals(AcapRouteRadio.PARALLEL_SOS_ALL, sos.radio)
        assertTrue(sos.bypassBatteryFloor)
        assertEquals(4, sos.trickleK)

        // 2. Idle screen off -> hardware PendingIntent sleep offload
        val idle = AcapAutoRouter.decide(
            AcapDemand(AcapDemandIntent.IDLE_STANDBY),
            AcapEnvContext(screenOn = false, peerCount = 0)
        )
        assertEquals(AcapRouteRadio.SLEEP_OFFLOAD, idle.radio)
        assertEquals(AcapPowerProfile.DOZE_HARDWARE_OFFLOAD, idle.power)

        // 3. Peer without APK (iPhone / laptop) -> LocalOnlyHotspot Portal :8080
        val guest = AcapAutoRouter.decide(
            AcapDemand(AcapDemandIntent.BULK_FILE, payloadBytes = 20L * 1024L * 1024L, peerHasApk = false),
            AcapEnvContext(codedPhyHw = true, peerCount = 2)
        )
        assertEquals(AcapRouteRadio.LOCAL_HOTSPOT_PORTAL, guest.radio)
        assertEquals(AcapRouteCodec.OFFLINE_PORTAL_HTTP, guest.codec)

        // 4. Total blackout -> DTN Store-and-Carry
        val blackout = AcapAutoRouter.decide(
            AcapDemand(AcapDemandIntent.MICRO_TEXT),
            AcapEnvContext(lossPercent = 100, peerCount = 0, hasActiveWifiLink = false)
        )
        assertEquals(AcapRouteRadio.DTN_STORE_CARRY, blackout.radio)

        // 5. Dense crowd short text -> BLE 1M + Trickle k=2 (avoids 8x S=8 airtime collision storm)
        val crowd = AcapAutoRouter.decide(
            AcapDemand(AcapDemandIntent.MICRO_TEXT),
            AcapEnvContext(codedPhyHw = true, rssiDbm = -64, peerCount = 20, lossPercent = 5)
        )
        assertEquals(AcapRouteRadio.BLE_LEGACY_1M, crowd.radio)
        assertEquals(2, crowd.trickleK)

        // 6. Far peer with Coded PHY -> BLE Coded PHY S=8
        val far = AcapAutoRouter.decide(
            AcapDemand(AcapDemandIntent.MICRO_TEXT),
            AcapEnvContext(codedPhyHw = true, rssiDbm = -91, peerCount = 2, lossPercent = 22)
        )
        assertEquals(AcapRouteRadio.BLE_CODED_PHY_S8, far.radio)
        assertTrue(far.useFec)

        // 7. Close clean link HD video -> 5 GHz 720p; noisy video -> Audio-Only step-down
        val videoHd = AcapAutoRouter.decide(
            AcapDemand(AcapDemandIntent.LIVE_VIDEO),
            AcapEnvContext(rssiDbm = -55, lossPercent = 2, rttMs = 35f, batteryPercent = 85, hasActiveWifiLink = true)
        )
        assertEquals(AcapRouteRadio.WIFI_DIRECT_5GHZ, videoHd.radio)
        assertEquals(AcapRouteCodec.WEBRTC_720P, videoHd.codec)

        val videoDegraded = AcapAutoRouter.decide(
            AcapDemand(AcapDemandIntent.LIVE_VIDEO),
            AcapEnvContext(rssiDbm = -84, lossPercent = 52, rttMs = 700f, batteryPercent = 55, hasActiveWifiLink = true)
        )
        assertEquals(AcapRouteCodec.WEBRTC_AUDIO_ONLY, videoDegraded.codec)

        // 8. Bulk file -> Wi-Fi Aware when supported & close, else 5 GHz resumable
        val nanFile = AcapAutoRouter.decide(
            AcapDemand(AcapDemandIntent.BULK_FILE, payloadBytes = 12L * 1024L * 1024L),
            AcapEnvContext(wifiAwareHw = true, rssiDbm = -60, hasActiveWifiLink = false, peerCount = 1)
        )
        assertEquals(AcapRouteRadio.WIFI_AWARE_NAN, nanFile.radio)
        assertEquals(AcapRouteCodec.RESUMABLE_CHUNKED_SHA256, nanFile.codec)
    }

    @Test
    fun `relay burst upgrade promotes to wifi only when delta, signal, and battery justify it`() {
        assertFalse(AcapAutoRouter.shouldUpgradeBleEncounterToWifiBurst(1024L, -60, 80).shouldUpgradeToWifi)
        assertFalse(AcapAutoRouter.shouldUpgradeBleEncounterToWifiBurst(50_000L, -60, 15).shouldUpgradeToWifi)
        assertFalse(AcapAutoRouter.shouldUpgradeBleEncounterToWifiBurst(50_000L, -92, 80).shouldUpgradeToWifi)

        val strong = AcapAutoRouter.shouldUpgradeBleEncounterToWifiBurst(50_000L, -60, 80)
        assertTrue(strong.shouldUpgradeToWifi)
        assertEquals("5 GHz", strong.recommendedBand)

        val mid = AcapAutoRouter.shouldUpgradeBleEncounterToWifiBurst(50_000L, -75, 80)
        assertTrue(mid.shouldUpgradeToWifi)
        assertEquals("2.4 GHz", mid.recommendedBand)
    }

    @Test
    fun `resumable transfer protocol parses http ranges, validates offsets, skips safely, and checks sha256`() {
        // HTTP Range parsing
        val rClosed = ResumableTransferProtocol.parseHttpRange("bytes=100-199", 1000L)!!
        assertEquals(100L, rClosed.start)
        assertEquals(199L, rClosed.endInclusive)
        assertEquals(100L, rClosed.length)

        val rOpen = ResumableTransferProtocol.parseHttpRange("bytes=500-", 1000L, maxOpenEndedChunkBytes = 200L)!!
        assertEquals(500L, rOpen.start)
        assertEquals(699L, rOpen.endInclusive)

        val rSuffix = ResumableTransferProtocol.parseHttpRange("bytes=-250", 1000L)!!
        assertEquals(750L, rSuffix.start)
        assertEquals(999L, rSuffix.endInclusive)

        assertNull(ResumableTransferProtocol.parseHttpRange("bytes=1200-1300", 1000L))
        assertNull(ResumableTransferProtocol.parseHttpRange("items=0-5", 1000L))

        // Resume ack parsing
        assertEquals(0L, ResumableTransferProtocol.parseResumeAck("READY_TO_STREAM", 1000L))
        assertEquals(512L, ResumableTransferProtocol.parseResumeAck("RESUME_FROM:512", 1000L))
        assertNull(ResumableTransferProtocol.parseResumeAck("RESUME_FROM:9999", 1000L))
        assertNull(ResumableTransferProtocol.parseResumeAck("REJECTED", 1000L))

        // Hostile short-skip InputStream test
        val raw = ByteArray(100) { it.toByte() }
        val hostile = object : java.io.ByteArrayInputStream(raw) {
            override fun skip(n: Long): Long = super.skip(minOf(n, 3L))
        }
        ResumableTransferProtocol.skipFully(hostile, 65L)
        assertEquals(65, hostile.read())

        // Temp .part + .meta resolution + SHA-256 verification
        val tmpDir = kotlin.io.path.createTempDirectory("airchat_resume_test").toFile()
        try {
            val fullFile = java.io.File(tmpDir, "video.mp4")
            fullFile.writeBytes(raw)
            val hash = ResumableTransferProtocol.computeSha256(fullFile)

            val partFile = java.io.File(tmpDir, "video.mp4.airchat.part")
            val metaFile = java.io.File(tmpDir, "video.mp4.airchat.meta")
            partFile.writeBytes(raw.copyOfRange(0, 40))
            ResumableTransferProtocol.saveResumeMeta(metaFile, hash, raw.size.toLong())

            assertEquals(40L, ResumableTransferProtocol.resolveResumeOffset(partFile, metaFile, hash, raw.size.toLong()))
            // Mismatched hash wipes stale partial file
            assertEquals(0L, ResumableTransferProtocol.resolveResumeOffset(partFile, metaFile, "deadbeef", raw.size.toLong()))
            assertFalse(partFile.exists())
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `compress-before-pad and aes-256-gcm seal lock wire lengths and reject tampering`() {
        val key = AcapPrivacy.deriveRoomKeyBytes("482910")
        val wrongKey = AcapPrivacy.deriveRoomKeyBytes("999999")

        val m1 = "ok".toByteArray(Charsets.UTF_8)
        val m2 = "need water at block c gate 2 now".toByteArray(Charsets.UTF_8)

        // Compress-then-pad without encryption keeps exact bucket size even through AcapCodec(autoCompress=false)
        val p1 = AcapPrivacy.compressThenPad(m1)
        val p2 = AcapPrivacy.compressThenPad(m2)
        assertEquals(64, p1.size)
        assertEquals(64, p2.size)
        val w1 = AcapCodec.encode(AcapPacket(1L, 7, AcapMessageType.TEXT, AcapPriority.P3_TEXT_DTN, 5, payload = p1), autoCompress = false)
        val w2 = AcapCodec.encode(AcapPacket(2L, 7, AcapMessageType.TEXT, AcapPriority.P3_TEXT_DTN, 5, payload = p2), autoCompress = false)
        assertEquals("Both short messages must produce identical wire size (86B)", 86, w1.size)
        assertEquals(w1.size, w2.size)
        assertArrayEquals(m1, AcapPrivacy.unpadThenDecompress(p1))
        assertArrayEquals(m2, AcapPrivacy.unpadThenDecompress(p2))

        // Full AEAD seal: identical ciphertext length (12 IV + 64 bucket + 16 GCM tag = 92B)
        val s1 = AcapPrivacy.sealPayload(m1, key)
        val s2 = AcapPrivacy.sealPayload(m2, key)
        assertEquals(92, s1.size)
        assertEquals(92, s2.size)
        assertArrayEquals(m1, AcapPrivacy.openPayload(s1, key))
        assertArrayEquals(m2, AcapPrivacy.openPayload(s2, key))

        // Wrong key and single-bit ciphertext tamper must both fail cleanly
        assertNull(AcapPrivacy.openPayload(s1, wrongKey))
        val tampered = s1.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()
        assertNull(AcapPrivacy.openPayload(tampered, key))
    }

    @Test
    fun `offline pwa assets are self-hosted with zero external cdn urls and exclude streams`() {
        val manifest = OfflinePwaAssets.buildManifestJson("AirChat")
        val sw = OfflinePwaAssets.buildServiceWorkerJs()
        val offline = OfflinePwaAssets.buildOfflineFallbackHtml()
        val icon = OfflinePwaAssets.buildIconSvg()

        assertTrue(manifest.contains("\"display\": \"standalone\""))
        assertTrue(manifest.contains("\"/pwa-icon.svg\""))
        assertTrue(sw.contains(OfflinePwaAssets.CACHE_VERSION))
        assertTrue(sw.contains("'/ws'"))
        assertTrue(sw.contains("'/download'"))
        assertFalse("Offline HTML must have zero external URLs", offline.contains("http://") || offline.contains("https://"))
        assertTrue(icon.contains("<svg"))
    }

    @Test
    fun `hotspot wifi qr payload escapes special characters per spec`() {
        val qr = HotspotManager.buildStandardWifiQrPayload("Air;Chat:Lab", "pass\\word,1\"2")
        assertEquals("WIFI:T:WPA;S:Air\\;Chat\\:Lab;P:pass\\\\word\\,1\\\"2;;", qr)
        val openQr = HotspotManager.buildStandardWifiQrPayload("OpenMesh", "")
        assertEquals("WIFI:T:nopass;S:OpenMesh;;", openQr)
    }
}
