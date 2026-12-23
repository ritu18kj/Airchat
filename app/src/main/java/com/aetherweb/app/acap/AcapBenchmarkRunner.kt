package com.aetherweb.app.acap

import kotlin.random.Random

/**
 * Repeatable Multi-Hop Stress Benchmark comparing:
 *   1) Naive Flood Baseline (BitChat-style JSON chunks, blind send, no FEC, no selective NACK)
 *   2) ACAP v1 (22B binary header + optional DEFLATE + per-hop XOR parity FEC + selective NACK)
 *
 * Runs real serialization, framing, CRC verification, loss injection, parity healing,
 * and selective retransmission in-process — zero mocked numbers!
 */
data class ProtocolBenchmarkStats(
    val protocolName: String,
    val hops: Int,
    val perHopLossPercent: Int,
    val messagesSent: Int,
    val messagesDelivered: Int,
    val totalWireBytes: Long,
    val totalTransmissions: Long,
    val fecHealedCount: Int
) {
    val deliveryRatePercent: Float
        get() = if (messagesSent <= 0) 0f else (messagesDelivered * 100f) / messagesSent
    val avgBytesPerDeliveredMsg: Float
        get() = if (messagesDelivered <= 0) 0f else totalWireBytes.toFloat() / messagesDelivered
}

data class BenchmarkComparison(
    val naiveBaseline: ProtocolBenchmarkStats,
    val acapV1: ProtocolBenchmarkStats,
    val singleMsgJsonBytes: Int,
    val singleMsgAcapBytes: Int
) {
    val headerWireReductionX: Float
        get() = if (singleMsgAcapBytes <= 0) 1f else singleMsgJsonBytes.toFloat() / singleMsgAcapBytes.toFloat()
}

object AcapBenchmarkRunner {

    fun runComparison(
        messagesCount: Int = 60,
        hops: Int = 3,
        perHopLossPercent: Int = 35,
        seed: Long = 2026L,
        maxRetriesPerHop: Int = 4
    ): BenchmarkComparison {
        val sampleText = "Emergency relay test: meet near south hostel gate, water & first aid available."
        val sampleJsonEnvelope = """{"messageId":"550e8400-e29b-41d4-a716-446655440000","senderId":"node_alpha_001","senderName":"Pixel_8","ttl":7,"payload":"$sampleText","timestamp":1766432400000,"nonce":982734928374,"signature":"MEQCIAbcdef1234567890","publicKey":"MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE"}"""
        val singleJsonBytes = sampleJsonEnvelope.toByteArray(Charsets.UTF_8).size
        val sampleAcapPacket = AcapPacket(
            msgId = AcapCodec.compactMsgId("550e8400-e29b-41d4-a716-446655440000"),
            senderId = AcapCodec.compactNodeId("node_alpha_001"),
            type = AcapMessageType.TEXT,
            priority = AcapPriority.P3_TEXT_DTN,
            ttl = 7,
            payload = sampleText.toByteArray(Charsets.UTF_8)
        )
        val singleAcapBytes = AcapCodec.encode(sampleAcapPacket, autoCompress = true).size

        val rngBaseline = Random(seed)
        val rngAcap = Random(seed)

        // --- 1. Baseline: Naive JSON flood chunks (no FEC, no NACK, 64B chunk payload) ---
        var baseDelivered = 0
        var baseWireBytes = 0L
        var baseTx = 0L
        val chunkSize = 64
        for (m in 0 until messagesCount) {
            val payloadStr = "$sampleText [#$m]"
            val json = """{"messageId":"550e8400-e29b-41d4-a716-44665544${"%04d".format(m)}","senderId":"node_alpha_001","senderName":"Pixel_8","ttl":7,"payload":"$payloadStr","timestamp":1766432400000,"nonce":$m,"signature":"MEQCIAbcdef1234567890","publicKey":"MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE"}"""
            val chunks = json.toByteArray(Charsets.UTF_8).toList().chunked(chunkSize)
            var alive = true
            for (h in 0 until hops) {
                var hopReceived = 0
                for (c in chunks) {
                    baseTx++
                    baseWireBytes += c.size + 46 // "CHUNK:<uuid>:<i>:<n>:" overhead
                    if (rngBaseline.nextInt(100) >= perHopLossPercent) {
                        hopReceived++
                    }
                }
                if (hopReceived < chunks.size) {
                    alive = false
                    break
                }
            }
            if (alive) baseDelivered++
        }

        // --- 2. ACAP v1: Binary 22B header + DEFLATE + XOR parity FEC + per-hop selective NACK ---
        val framer = AcapFecFramer(shardPayloadSize = 48, stripeSize = 3)
        var acapDelivered = 0
        var acapWireBytes = 0L
        var acapTx = 0L
        var acapHealed = 0
        val senderCompactId = AcapCodec.compactNodeId("node_alpha_001")

        for (m in 0 until messagesCount) {
            val payloadStr = "$sampleText [#$m]"
            val pkt = AcapPacket(
                msgId = AcapCodec.compactMsgId("acap-$m-$seed"),
                senderId = senderCompactId,
                type = AcapMessageType.TEXT,
                priority = AcapPriority.P3_TEXT_DTN,
                ttl = 7,
                payload = payloadStr.toByteArray(Charsets.UTF_8)
            )
            var currentBytes = AcapCodec.encode(pkt, autoCompress = true)
            var survivedAllHops = true

            for (h in 0 until hops) {
                val shards = framer.fragment(pkt.msgId, currentBytes)
                val reassembler = AcapFecFramer.Reassembler(stripeSize = 3)
                var completedBytes: ByteArray? = null

                // Initial burst of all data + parity shards
                for (shard in shards) {
                    acapTx++
                    val wire = AcapCodec.encode(
                        AcapPacket(
                            msgId = pkt.msgId,
                            senderId = senderCompactId,
                            type = AcapMessageType.FRAGMENT,
                            priority = pkt.priority,
                            ttl = pkt.ttl - h,
                            hopCount = h + 1,
                            flags = if (shard.isParity) (AcapFlags.FRAGMENTED or AcapFlags.PARITY_SHARD) else AcapFlags.FRAGMENTED,
                            payload = shard.toPayloadBytes()
                        ),
                        autoCompress = false
                    )
                    acapWireBytes += wire.size
                    if (rngAcap.nextInt(100) >= perHopLossPercent) {
                        val decoded = AcapCodec.decode(wire, autoDecompress = false)
                        if (decoded is AcapDecodeResult.Ok) {
                            val rxShard = AcapShard.fromPayloadBytes(decoded.packet.payload) ?: continue
                            val res = reassembler.accept(rxShard)
                            if (res is AcapFecFramer.Reassembler.Result.Complete) {
                                completedBytes = res.bytes
                                if (res.healedByFec) acapHealed++
                                break
                            }
                        }
                    }
                }

                // Selective NACK retransmission per hop (only missing shards!)
                var attempt = 0
                while (completedBytes == null && attempt < maxRetriesPerHop) {
                    attempt++
                    val nack = reassembler.buildNack(pkt.msgId) ?: break
                    val nackWire = AcapCodec.encode(
                        AcapPacket(
                            msgId = pkt.msgId,
                            senderId = senderCompactId,
                            type = AcapMessageType.NACK,
                            priority = AcapPriority.P1_CONTROL,
                            ttl = 1,
                            payload = nack.encode()
                        ),
                        autoCompress = false
                    )
                    acapWireBytes += nackWire.size
                    for (idx in nack.missingIndices) {
                        val shard = shards.firstOrNull { it.shardIndex == idx } ?: continue
                        acapTx++
                        val wire = AcapCodec.encode(
                            AcapPacket(
                                msgId = pkt.msgId,
                                senderId = senderCompactId,
                                type = AcapMessageType.FRAGMENT,
                                priority = pkt.priority,
                                ttl = pkt.ttl - h,
                                hopCount = h + 1,
                                flags = AcapFlags.FRAGMENTED,
                                payload = shard.toPayloadBytes()
                            ),
                            autoCompress = false
                        )
                        acapWireBytes += wire.size
                        if (rngAcap.nextInt(100) >= perHopLossPercent) {
                            val rx = AcapCodec.decode(wire, autoDecompress = false)
                            if (rx is AcapDecodeResult.Ok) {
                                val rxShard = AcapShard.fromPayloadBytes(rx.packet.payload) ?: continue
                                val res = reassembler.accept(rxShard)
                                if (res is AcapFecFramer.Reassembler.Result.Complete) {
                                    completedBytes = res.bytes
                                    if (res.healedByFec) acapHealed++
                                    break
                                }
                            }
                        }
                    }
                }

                if (completedBytes == null) {
                    survivedAllHops = false
                    break
                }
                val hopDecoded = AcapCodec.decode(completedBytes, autoDecompress = false)
                if (hopDecoded !is AcapDecodeResult.Ok) {
                    survivedAllHops = false
                    break
                }
                currentBytes = AcapCodec.encode(hopDecoded.packet.withNextHop(), autoCompress = false)
            }
            if (survivedAllHops) acapDelivered++
        }

        return BenchmarkComparison(
            naiveBaseline = ProtocolBenchmarkStats(
                protocolName = "Naive JSON Flood",
                hops = hops,
                perHopLossPercent = perHopLossPercent,
                messagesSent = messagesCount,
                messagesDelivered = baseDelivered,
                totalWireBytes = baseWireBytes,
                totalTransmissions = baseTx,
                fecHealedCount = 0
            ),
            acapV1 = ProtocolBenchmarkStats(
                protocolName = "ACAP v1 (FEC+NACK)",
                hops = hops,
                perHopLossPercent = perHopLossPercent,
                messagesSent = messagesCount,
                messagesDelivered = acapDelivered,
                totalWireBytes = acapWireBytes,
                totalTransmissions = acapTx,
                fecHealedCount = acapHealed
            ),
            singleMsgJsonBytes = singleJsonBytes,
            singleMsgAcapBytes = singleAcapBytes
        )
    }
}
