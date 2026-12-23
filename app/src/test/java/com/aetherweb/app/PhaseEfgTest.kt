package com.aetherweb.app

import com.aetherweb.app.beacon.CrowdBeaconSlice
import com.aetherweb.app.beacon.CrowdDropBeaconCodec
import com.aetherweb.app.beacon.DataMuleManager
import com.aetherweb.app.beacon.LinkTrend
import com.aetherweb.app.beacon.MulePriority
import com.aetherweb.app.beacon.MuleStatus
import com.aetherweb.app.beacon.RfRangeCoach
import com.aetherweb.app.hybrid.FabricTransport
import com.aetherweb.app.hybrid.NdefType4TagMachine
import com.aetherweb.app.hybrid.NetworkFabricPolicy
import com.aetherweb.app.hybrid.WifiWscPayload
import com.aetherweb.app.swarm.FastCdcChunker
import com.aetherweb.app.swarm.FountainSymbol
import com.aetherweb.app.swarm.FountainUdpCodec
import com.aetherweb.app.swarm.HybridRelayCrypto
import com.aetherweb.app.swarm.SwarmPeerState
import com.aetherweb.app.swarm.SwarmPieceScheduler
import com.aetherweb.app.swarm.SwarmTransferEngine
import org.junit.Assert.*
import org.junit.Test
import java.util.BitSet

class PhaseEfgTest {

    // ---------------------------------------------------------
    // Phase E: Zero-QR WSC TLV, NFC HCE Type 4 APDU & Fabric
    // ---------------------------------------------------------

    @Test
    fun `wsc wifi ndef payload encodes application-vnd-wfa-wsc mime and credentials`() {
        val ndef = WifiWscPayload.buildWifiNdefMessage("AirChat_5G", "SecretPass123")
        val text = String(ndef, Charsets.ISO_8859_1)
        assertTrue("Expected MIME type in NDEF record", text.contains(WifiWscPayload.MIME_TYPE))
        assertTrue("Expected SSID inside WSC TLV", text.contains("AirChat_5G"))
        assertTrue("Expected password inside WSC TLV", text.contains("SecretPass123"))

        // Open AP variant should omit password attr cleanly
        val openTlv = WifiWscPayload.buildWscCredentialTlv("AirChat_Open", "")
        assertFalse(openTlv.isEmpty())
        assertTrue(String(openTlv, Charsets.ISO_8859_1).contains("AirChat_Open"))
    }

    @Test
    fun `hce type 4 tag state machine serves select aid, cc file, and chunked ndef read binary`() {
        val tag = NdefType4TagMachine()
        val msg = WifiWscPayload.buildWifiNdefMessage("CampusRoom", "Pin9988")
        tag.setNdefMessage(msg)

        // Wrong AID rejected with 6A 82
        val badAid = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, 0x05, 0x01, 0x02, 0x03, 0x04, 0x05)
        assertArrayEquals(NdefType4TagMachine.SW_FILE_NOT_FOUND, tag.processApdu(badAid))

        // Select NDEF AID
        val selectAid = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, 0x07) + NdefType4TagMachine.NDEF_AID
        assertArrayEquals(NdefType4TagMachine.SW_OK, tag.processApdu(selectAid))

        // Select CC file E103 & read 15 bytes
        val selectCc = byteArrayOf(0x00, 0xA4.toByte(), 0x00, 0x0C, 0x02, 0xE1.toByte(), 0x03)
        assertArrayEquals(NdefType4TagMachine.SW_OK, tag.processApdu(selectCc))
        val readCc = tag.processApdu(byteArrayOf(0x00, 0xB0.toByte(), 0x00, 0x00, 0x0F))
        assertEquals(17, readCc.size)
        assertEquals(0x90.toByte(), readCc[15])

        // Select NDEF file E104, read 2-byte length, then read body in 2 chunks
        val selectNdef = byteArrayOf(0x00, 0xA4.toByte(), 0x00, 0x0C, 0x02, 0xE1.toByte(), 0x04)
        assertArrayEquals(NdefType4TagMachine.SW_OK, tag.processApdu(selectNdef))
        val lenResp = tag.processApdu(byteArrayOf(0x00, 0xB0.toByte(), 0x00, 0x00, 0x02))
        val ndefLen = ((lenResp[0].toInt() and 0xFF) shl 8) or (lenResp[1].toInt() and 0xFF)
        assertEquals(msg.size, ndefLen)

        val part1 = tag.processApdu(byteArrayOf(0x00, 0xB0.toByte(), 0x00, 0x02, 0x10))
        val remainingOffset = 2 + 16
        val remainingLen = ndefLen - 16
        val part2 = tag.processApdu(
            byteArrayOf(0x00, 0xB0.toByte(), (remainingOffset shr 8).toByte(), (remainingOffset and 0xFF).toByte(), remainingLen.toByte())
        )
        val reassembled = part1.copyOfRange(0, 16) + part2.copyOfRange(0, remainingLen)
        assertArrayEquals(msg, reassembled)
    }

    @Test
    fun `network fabric policy never forces hotspot when shared lan or internet is available`() {
        val (lanTransport, _) = NetworkFabricPolicy.choosePreferredTransport(
            wifiConnected = true,
            hasLanPeer = true,
            hasWifiAwarePeer = false,
            staLocalOnlyConcurrency = false,
            internetAvailable = true,
            relayReady = true,
            hasBlePeer = true,
            needsOfflineGuestPortal = false
        )
        assertEquals(FabricTransport.SHARED_LAN, lanTransport)

        val (wanTransport, _) = NetworkFabricPolicy.choosePreferredTransport(
            wifiConnected = false,
            hasLanPeer = false,
            hasWifiAwarePeer = false,
            staLocalOnlyConcurrency = false,
            internetAvailable = true,
            relayReady = true,
            hasBlePeer = false,
            needsOfflineGuestPortal = false
        )
        assertEquals(FabricTransport.INTERNET_RELAY, wanTransport)

        val (fallbackTransport, _) = NetworkFabricPolicy.choosePreferredTransport(
            wifiConnected = false,
            hasLanPeer = false,
            hasWifiAwarePeer = false,
            staLocalOnlyConcurrency = false,
            internetAvailable = false,
            relayReady = false,
            hasBlePeer = false,
            needsOfflineGuestPortal = true
        )
        assertEquals(FabricTransport.FALLBACK_HOTSPOT, fallbackTransport)

        val dual = NetworkFabricPolicy.buildDualDropLink(
            lanIp = "192.168.1.42",
            port = 8080,
            dropId = "abc123",
            relayBaseUrl = "wss://relay.example.org",
            roomHint = "445566"
        )
        assertTrue(dual.startsWith("https://relay.example.org/drop/abc123"))
        assertTrue(dual.contains("lan="))
    }

    // ---------------------------------------------------------
    // Phase F: FastCDC, Swarm Scheduler, Fountain UDP & E2EE Relay
    // ---------------------------------------------------------

    @Test
    fun `fastcdc resynchronizes after prefix insertion and saves majority of unchanged bytes`() {
        val size = 256 * 1024
        val v1 = ByteArray(size) { i -> ((i * 37 + (i shr 4) * 13) and 0xFF).toByte() }
        val m1 = FastCdcChunker.chunkBytes(v1, "lecture.bin", minSize = 4096, avgSize = 16384, maxSize = 32768)

        // Insert 41 bytes near the beginning (breaks naive fixed-size chunking!)
        val v2 = ByteArray(size + 41)
        System.arraycopy(v1, 0, v2, 0, 120)
        for (i in 0 until 41) v2[120 + i] = (0x5A xor i).toByte()
        System.arraycopy(v1, 120, v2, 161, size - 120)
        val m2 = FastCdcChunker.chunkBytes(v2, "lecture_v2.bin", minSize = 4096, avgSize = 16384, maxSize = 32768)

        val delta = FastCdcChunker.computeDeltaSavings(m1.chunks.map { it.sha256Hex }.toSet(), m2)
        assertTrue("Expected FastCDC delta savings >= 70%, got ${delta.savingsPercent}%", delta.savingsPercent >= 70)
        assertTrue(FastCdcChunker.verifyChunk(v1.copyOfRange(0, m1.chunks[0].length), m1.chunks[0]))
    }

    @Test
    fun `rarest first scheduler balances chunks across peers and benchmark proves swarm speedup`() {
        val report = SwarmTransferEngine.runSelfBenchmark(sizeBytes = 192 * 1024)
        assertTrue("4-peer swarm should beat sequential 1->1, speedup=${report.speedupFactor}", report.speedupFactor > 1.8)
        assertTrue("Fountain UDP should recover under 33% systematic loss", report.fountainRecoveredUnderLoss)
        assertTrue("FastCDC should reuse unchanged chunks", report.fastCdcDeltaSavingsPct >= 60)

        val bsA = BitSet().apply { set(0); set(1); set(2) }
        val bsB = BitSet().apply { set(2); set(3) }
        val picks = SwarmPieceScheduler.pickNextAssignments(
            totalChunks = 4,
            alreadyOwned = BitSet(),
            inFlight = emptySet(),
            peers = listOf(
                SwarmPeerState("A", "http://a", "LAN", bsA, estimatedMbps = 100.0),
                SwarmPeerState("B", "http://b", "PEER_SWAP", bsB, estimatedMbps = 100.0)
            ),
            maxConcurrent = 2
        )
        assertEquals(2, picks.size)
        assertTrue("Should pick across distinct peers", picks.map { it.peerId }.toSet().size == 2)
    }

    @Test
    fun `fountain udp wire round trip recovers payload despite dropped systematic packets`() {
        val payload = ByteArray(4096) { i -> ((i * 53 + 7) and 0xFF).toByte() }
        val symbols = FountainUdpCodec.encodeBlock(blockId = 99, payload = payload, symbolSize = 512, repairRatio = 0.75)
        val decoder = FountainUdpCodec.Decoder(symbols.first().sourceCount, 512, payload.size)

        for ((idx, sym) in symbols.withIndex()) {
            // Drop first and third systematic symbols
            if (idx == 0 || idx == 2) continue
            val decodedSym = FountainSymbol.decodeWire(sym.encodeWire())!!
            decoder.offer(decodedSym)
        }
        assertTrue(decoder.isComplete)
        assertArrayEquals(payload, decoder.reconstruct())
    }

    @Test
    fun `hybrid internet relay envelope keeps payload encrypted and rejects wrong room or tamper`() {
        val key = HybridRelayCrypto.deriveRoomKey("room-secret-42")
        val msg = "Hello from another city!".toByteArray(Charsets.UTF_8)
        val env = HybridRelayCrypto.sealJsonEnvelope("room-alpha", key, msg)

        assertFalse("Ciphertext envelope must never contain plaintext", env.contains("another city"))
        assertArrayEquals(msg, HybridRelayCrypto.openJsonEnvelope("room-alpha", key, env))
        assertNull("Wrong room AAD must fail decryption", HybridRelayCrypto.openJsonEnvelope("room-beta", key, env))
        assertNull("Tampered envelope must fail GCM verification", HybridRelayCrypto.openJsonEnvelope("room-alpha", key, env.replace('a', 'b')))
    }

    // ---------------------------------------------------------
    // Phase G: Crowd-Drop Beacon Math, Data-Mule & RF Coach
    // ---------------------------------------------------------

    @Test
    fun `crowd drop beacon recovers dropped even and odd slices and rejects crc corruption`() {
        val key = "airchat-epoch-key".toByteArray(Charsets.UTF_8)
        val payload = "SOS: Need water near north gate! 12.9716,77.5946".toByteArray(Charsets.UTF_8)
        val slices = CrowdDropBeaconCodec.encodeCapsule(payload, key, epochWindowIndex = 100L)
        assertTrue(slices.all { it.encode().size == CrowdBeaconSlice.FRAME_SIZE })

        // Verify epoch tag rotates across time windows
        val t1 = CrowdBeaconSlice.computeEpochTag(key, 100L)
        val t2 = CrowdBeaconSlice.computeEpochTag(key, 101L)
        assertNotEquals(t1, t2)

        // Corrupt one wire byte -> rejected by CRC16
        val corrupted = slices[0].encode().also { it[12] = (it[12].toInt() xor 0xFF).toByte() }
        assertNull(CrowdBeaconSlice.decode(corrupted))

        // Drop 1 even slice (#0) AND 1 odd slice (#1) -> dual parity recovers both!
        val reassembler = CrowdDropBeaconCodec.Reassembler()
        var recovered: ByteArray? = null
        for ((idx, slice) in slices.withIndex()) {
            if (idx == 0 || idx == 1) continue
            recovered = reassembler.offerWire(slice.encode()) ?: recovered
        }
        assertArrayEquals(payload, recovered)
    }

    @Test
    fun `data mule prioritizes sos, expires stale capsules, and flushes cleanly to bridge`() {
        val mule = DataMuleManager()
        val now = 1_000_000L
        mule.enqueue("room", "normal msg", byteArrayOf(1, 2), MulePriority.NORMAL, ttlMs = 60_000L, nowMs = now)
        mule.enqueue("room", "sos msg", byteArrayOf(3, 4), MulePriority.SOS, ttlMs = 60_000L, nowMs = now)
        mule.enqueue("room", "expired msg", byteArrayOf(5, 6), MulePriority.HIGH, ttlMs = 1_000L, nowMs = now - 5_000L)

        val pending = mule.getPendingForFlush(now)
        assertEquals(2, pending.size)
        assertEquals(MulePriority.SOS, pending[0].priority)

        val flushed = mule.flushToBridge(now) { true }
        assertEquals(2, flushed)
        assertTrue(mule.capsules.value.any { it.status == MuleStatus.EXPIRED })
        assertEquals(2, mule.capsules.value.count { it.status == MuleStatus.UPLOADED_BRIDGE })
    }

    @Test
    fun `rf range coach smooths rssi and detects improving vs fading trend`() {
        val coach = RfRangeCoach(alpha = 0.5)
        assertEquals(LinkTrend.NO_SIGNAL, coach.snapshot().trend)
        coach.recordRssi(-90)
        val better = coach.recordRssi(-70)
        assertEquals(LinkTrend.IMPROVING, better.trend)
        val worse = coach.recordRssi(-98)
        assertEquals(LinkTrend.FADING, worse.trend)
        assertTrue(worse.advice.isNotBlank())
    }
}
