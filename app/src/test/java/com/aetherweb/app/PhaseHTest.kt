package com.aetherweb.app

import com.aetherweb.app.beacon.CrowdBeaconRuntime
import com.aetherweb.app.beacon.CrowdDropBeaconCodec
import com.aetherweb.app.beacon.DataMuleManager
import com.aetherweb.app.beacon.MulePriority
import com.aetherweb.app.hybrid.PinRateLimiter
import com.aetherweb.app.hybrid.SharedDropIntake
import com.aetherweb.app.swarm.FastCdcChunker
import com.aetherweb.app.swarm.HybridRelayCrypto
import com.aetherweb.app.swarm.SwarmTransferEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

class PhaseHTest {

    @Test
    fun streamingFastCdcMatchesInMemoryChunkingBitForBit() {
        val bytes = ByteArray(200 * 1024)
        Random(42L).nextBytes(bytes)
        val temp = File.createTempFile("airchat_fastcdc_", ".bin")
        try {
            temp.writeBytes(bytes)
            val mem = FastCdcChunker.chunkBytes(bytes, "sample.bin", "application/octet-stream")
            val disk = FastCdcChunker.chunkFile(temp, "sample.bin", "application/octet-stream")

            assertEquals(mem.totalSize, disk.totalSize)
            assertEquals(mem.rootHashHex, disk.rootHashHex)
            assertEquals(mem.chunks.size, disk.chunks.size)
            assertTrue("Expected multi-chunk FastCDC output", disk.chunks.size >= 2)
            for (i in mem.chunks.indices) {
                assertEquals(mem.chunks[i].offset, disk.chunks[i].offset)
                assertEquals(mem.chunks[i].length, disk.chunks[i].length)
                assertEquals(mem.chunks[i].sha256Hex, disk.chunks[i].sha256Hex)
            }
        } finally {
            temp.delete()
        }
    }

    @Test
    fun pinRateLimiterBlocksAfterSixFailuresAndResets() {
        val limiter = PinRateLimiter(maxAttempts = 6, windowMs = 60_000L)
        val ip = "192.168.43.12"
        val t0 = 1_000_000L

        repeat(5) { attempt ->
            assertFalse(limiter.recordFailure(ip, t0 + attempt * 100L))
            assertFalse(limiter.isBlocked(ip, t0 + attempt * 100L))
        }
        assertTrue(limiter.recordFailure(ip, t0 + 600L))
        assertTrue(limiter.isBlocked(ip, t0 + 700L))
        assertEquals(0, limiter.remainingAttempts(ip, t0 + 700L))

        // Separate guest IP is unaffected
        assertFalse(limiter.isBlocked("192.168.43.99", t0 + 700L))

        // Window expiry lifts lockout
        assertFalse(limiter.isBlocked(ip, t0 + 61_000L))

        // Success clears prior failures immediately
        assertTrue(limiter.recordFailure(ip, t0 + 70_000L) == false)
        limiter.recordSuccess(ip)
        assertEquals(6, limiter.remainingAttempts(ip, t0 + 70_000L))
    }

    @Test
    fun hybridRelayCryptoUsesPerRoomSalt() {
        val keyA = HybridRelayCrypto.deriveRoomKey("same-passphrase", "room-alpha")
        val keyB = HybridRelayCrypto.deriveRoomKey("same-passphrase", "room-beta")
        val keyA2 = HybridRelayCrypto.deriveRoomKey("same-passphrase", "room-alpha")

        assertArrayEquals(keyA, keyA2)
        assertFalse(
            "Keys derived for different room IDs must differ",
            keyA.contentEquals(keyB)
        )
        assertNotEquals(
            keyA.joinToString("") { "%02x".format(it) },
            keyB.joinToString("") { "%02x".format(it) }
        )
    }

    @Test
    fun crowdBeaconRuntimeRecoversMissingSliceAndDeduplicates() {
        CrowdBeaconRuntime.resetForTest()
        val callbacks = mutableListOf<ByteArray>()
        CrowdBeaconRuntime.onCapsuleReassembled = { callbacks.add(it) }
        try {
            val payload = "SOS: North ridge beacon check".toByteArray(Charsets.UTF_8)
            val key = "phase-h-test-key".toByteArray(Charsets.UTF_8)
            val slices = CrowdDropBeaconCodec.encodeCapsule(payload, key)

            // Drop slice 0 and feed all remaining slices (parity should recover it)
            for ((idx, slice) in slices.withIndex()) {
                if (idx == 0) continue
                CrowdBeaconRuntime.onWireFrameReceived(slice.encode())
            }
            assertEquals(1, callbacks.size)
            assertArrayEquals(payload, callbacks.first())
            assertEquals(1, CrowdBeaconRuntime.stats.value.reassembledCapsules)
            assertEquals(slices.size - 1, CrowdBeaconRuntime.stats.value.rxSlices)

            // Replay exact same slices — callback must NOT fire twice
            for (slice in slices) {
                CrowdBeaconRuntime.onWireFrameReceived(slice.encode())
            }
            assertEquals("Duplicate capsule must be ignored", 1, callbacks.size)
            assertEquals(1, CrowdBeaconRuntime.reassembledCapsules)
        } finally {
            CrowdBeaconRuntime.onCapsuleReassembled = null
            CrowdBeaconRuntime.resetForTest()
        }
    }

    @Test
    fun swarmBitfieldJsonRoundTripsOwnedIndices() {
        val sample = ByteArray(140 * 1024) { (it % 251).toByte() }
        val manifest = SwarmTransferEngine.registerSharedBytes(sample, "bitfield.bin", "application/octet-stream")
        val json = SwarmTransferEngine.buildBitfieldJson(manifest.dropId)
        assertNotNull(json)
        val parsed = SwarmTransferEngine.parseBitfieldJson(json!!)
        assertNotNull(parsed)
        val (total, bitSet) = parsed!!
        assertEquals(manifest.chunks.size, total)
        assertEquals(manifest.chunks.size, bitSet.cardinality())
        for (i in 0 until total) {
            assertTrue("Expected bit $i to be set", bitSet.get(i))
        }

        val partial = SwarmTransferEngine.parseBitfieldJson("{\"dropId\":\"abc\",\"total\":5,\"owned\":[0,2,4,99]}")
        assertNotNull(partial)
        assertEquals(5, partial!!.first)
        assertTrue(partial.second.get(0))
        assertFalse(partial.second.get(1))
        assertTrue(partial.second.get(2))
        assertFalse(partial.second.get(3))
        assertTrue(partial.second.get(4))
        assertEquals(3, partial.second.cardinality())
    }

    @Test
    fun dataMulePersistsAndRestoresAcrossInstances() {
        val temp = File.createTempFile("airchat_mule_", ".db")
        try {
            val now = System.currentTimeMillis()
            val payload = byteArrayOf(1, 2, 3, 4, 5, 6, 7)
            val writer = DataMuleManager()
            writer.attachPersistenceFile(temp)
            val saved = writer.enqueue(
                destinationHint = "camp-west",
                payloadPreview = "Meet at bridge|north",
                encryptedBytes = payload,
                priority = MulePriority.SOS,
                ttlMs = 10 * 60 * 1000L,
                nowMs = now
            )

            val reader = DataMuleManager()
            reader.attachPersistenceFile(temp)
            val loaded = reader.capsules.value
            assertEquals(1, loaded.size)
            val c = loaded.first()
            assertEquals(saved.capsuleId, c.capsuleId)
            assertEquals("camp-west", c.destinationHint)
            assertEquals("Meet at bridge|north", c.payloadPreview)
            assertArrayEquals(payload, c.encryptedBytes)
            assertEquals(MulePriority.SOS, c.priority)
        } finally {
            temp.delete()
            File(temp.parentFile, "${temp.name}.tmp").delete()
        }
    }

    @Test
    fun sharedDropIntakeNormalizesAndRejectsBlankText() {
        assertNull(SharedDropIntake.normalizeSharedText(null))
        assertNull(SharedDropIntake.normalizeSharedText("   \n\t  "))
        assertEquals("https://example.org/doc", SharedDropIntake.normalizeSharedText("  https://example.org/doc \n"))
    }
}
