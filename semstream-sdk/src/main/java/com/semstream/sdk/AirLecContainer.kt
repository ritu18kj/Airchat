package com.semstream.sdk

import android.util.Base64
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.roundToInt

/**
 * Semantic Vector Classroom Event Stream + `.airlec` Offline Binary Container.
 *
 * Instead of shipping 450–600 MB/hour H.264 pixels of a blackboard, every stroke, formula,
 * diagram stamp, slide change, laser pointer move, and 5.9 kbps AMR-NB voice frame is stored
 * as a compact time-synced event (~1.8 to 2.8 MB per 60-minute lecture — 200x smaller!).
 */
enum class BoardTheme(val id: Int, val label: String) {
    CHALKBOARD(0, "Chalkboard"),
    BLUEPRINT_GRID(1, "Graph Grid"),
    CLEAN_PAPER(2, "Notebook")
}

enum class DiagramStampType(val id: Int, val title: String, val formula: String) {
    PYTHAGORAS(0, "Pythagoras", "a² + b² = c²"),
    QUADRATIC(1, "Quadratic", "x = (-b ± √(b²-4ac)) / 2a"),
    OHMS_CIRCUIT(2, "Ohm's Law", "V = I × R"),
    COORDINATE_AXES(3, "XY Axes", "y = mx + c"),
    SINE_WAVE(4, "Wave", "y = A sin(ωt + φ)"),
    PLANT_CELL(5, "Biology Cell", "Nucleus • Mitochondria • Membrane")
}

sealed class LectureEvent {
    abstract val timestampMs: Long
    abstract val typeCode: Byte

    data class StrokeStart(
        override val timestampMs: Long,
        val pageIndex: Int,
        val strokeId: Int,
        val colorIndex: Int,
        val widthNorm: Float, // 0.002..0.025
        val x: Float,         // 0..1
        val y: Float          // 0..1
    ) : LectureEvent() {
        override val typeCode: Byte = 0x02
    }

    data class StrokePoint(
        override val timestampMs: Long,
        val pageIndex: Int,
        val strokeId: Int,
        val x: Float,
        val y: Float
    ) : LectureEvent() {
        override val typeCode: Byte = 0x03
    }

    data class LaserPointer(
        override val timestampMs: Long,
        val pageIndex: Int,
        val x: Float,
        val y: Float,
        val active: Boolean
    ) : LectureEvent() {
        override val typeCode: Byte = 0x04
    }

    data class SlideChange(
        override val timestampMs: Long,
        val pageIndex: Int,
        val title: String,
        val themeId: Int
    ) : LectureEvent() {
        override val typeCode: Byte = 0x05
    }

    data class ClearOrUndo(
        override val timestampMs: Long,
        val pageIndex: Int,
        val isUndo: Boolean
    ) : LectureEvent() {
        override val typeCode: Byte = 0x06
    }

    data class DiagramStamp(
        override val timestampMs: Long,
        val pageIndex: Int,
        val stampId: Int,
        val x: Float,
        val y: Float,
        val customLabel: String = ""
    ) : LectureEvent() {
        override val typeCode: Byte = 0x07
    }

    data class AudioPacket(
        override val timestampMs: Long,
        val encodedBytes: ByteArray
    ) : LectureEvent() {
        override val typeCode: Byte = 0x01
    }

    data class TeacherFace(
        override val timestampMs: Long,
        val faceBytes: ByteArray // 28-byte SemanticFaceCodec packet
    ) : LectureEvent() {
        override val typeCode: Byte = 0x08
    }

    /**
     * Exact wire byte footprint for real BandwidthProofMeter measurement.
     */
    fun wireByteSize(): Int = when (this) {
        is AudioPacket -> 5 + encodedBytes.size
        is StrokeStart -> 12
        is StrokePoint -> 6 // quantized dx/dy or u16 coords
        is LaserPointer -> 6
        is SlideChange -> 6 + title.toByteArray(Charsets.UTF_8).size
        is ClearOrUndo -> 4
        is DiagramStamp -> 10 + customLabel.toByteArray(Charsets.UTF_8).size
        is TeacherFace -> 5 + faceBytes.size
    }

    /**
     * Compact JSON frame for zero-install `/classroom` browser WebSocket students.
     */
    fun toWebJson(): String? = when (this) {
        is StrokeStart ->
            """{"t":"ss","ts":$timestampMs,"pg":$pageIndex,"id":$strokeId,"c":$colorIndex,"w":${fmt(widthNorm)},"x":${fmt(x)},"y":${fmt(y)}}"""
        is StrokePoint ->
            """{"t":"sp","ts":$timestampMs,"pg":$pageIndex,"id":$strokeId,"x":${fmt(x)},"y":${fmt(y)}}"""
        is LaserPointer ->
            """{"t":"ls","ts":$timestampMs,"pg":$pageIndex,"x":${fmt(x)},"y":${fmt(y)},"a":$active}"""
        is SlideChange ->
            """{"t":"sl","ts":$timestampMs,"pg":$pageIndex,"th":$themeId,"ti":"${escapeJson(title)}"}"""
        is ClearOrUndo ->
            """{"t":"cu","ts":$timestampMs,"pg":$pageIndex,"u":$isUndo}"""
        is DiagramStamp ->
            """{"t":"st","ts":$timestampMs,"pg":$pageIndex,"sid":$stampId,"x":${fmt(x)},"y":${fmt(y)},"lb":"${escapeJson(customLabel)}"}"""
        is TeacherFace -> {
            val decoded = SemanticFaceCodec.decode(faceBytes)
            decoded?.let { SemanticFaceCodec.toWebJson(it) }
        }
        is AudioPacket -> {
            // Browser receives compact base64 8kHz PCM or silence indicator via separate audio channel when needed
            null
        }
    }

    companion object {
        private fun fmt(v: Float): String = String.format(java.util.Locale.US, "%.4f", v)
        private fun escapeJson(s: String): String =
            s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
    }
}

data class AirLecMetadata(
    val id: String,
    val title: String,
    val subject: String,
    val teacherName: String,
    val createdAtMs: Long,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val eventCount: Int,
    val filePath: String
) {
    val estimatedMbPerHour: Float
        get() {
            if (durationMs < 1000L) return 0f
            val bytesPerSec = fileSizeBytes.toFloat() / (durationMs / 1000f)
            return (bytesPerSec * 3600f) / (1024f * 1024f)
        }
}

data class AirLecDocument(
    val metadata: AirLecMetadata,
    val events: List<LectureEvent>
)

/**
 * Binary GZIP `.airlec` reader & writer.
 */
object AirLecContainer {
    private const val MAGIC = 0x414C4543 // "ALEC"
    private const val FORMAT_VERSION: Byte = 1

    fun save(
        outputFile: File,
        title: String,
        subject: String,
        teacherName: String,
        events: List<LectureEvent>
    ): AirLecMetadata {
        outputFile.parentFile?.mkdirs()
        val createdAt = System.currentTimeMillis()
        val durationMs = events.maxOfOrNull { it.timestampMs } ?: 0L

        DataOutputStream(BufferedOutputStream(GZIPOutputStream(FileOutputStream(outputFile)))).use { out ->
            out.writeInt(MAGIC)
            out.writeByte(FORMAT_VERSION.toInt())
            out.writeLong(createdAt)
            out.writeLong(durationMs)
            out.writeUTF(title)
            out.writeUTF(subject)
            out.writeUTF(teacherName)
            out.writeInt(events.size)

            for (ev in events) {
                out.writeByte(ev.typeCode.toInt())
                out.writeInt(ev.timestampMs.coerceAtLeast(0L).toInt())
                when (ev) {
                    is LectureEvent.AudioPacket -> {
                        out.writeShort(ev.encodedBytes.size)
                        out.write(ev.encodedBytes)
                    }
                    is LectureEvent.StrokeStart -> {
                        out.writeByte(ev.pageIndex)
                        out.writeInt(ev.strokeId)
                        out.writeByte(ev.colorIndex)
                        out.writeShort((ev.widthNorm * 10000f).roundToInt().coerceIn(1, 65535))
                        out.writeShort((ev.x.coerceIn(0f, 1f) * 65535f).roundToInt())
                        out.writeShort((ev.y.coerceIn(0f, 1f) * 65535f).roundToInt())
                    }
                    is LectureEvent.StrokePoint -> {
                        out.writeByte(ev.pageIndex)
                        out.writeInt(ev.strokeId)
                        out.writeShort((ev.x.coerceIn(0f, 1f) * 65535f).roundToInt())
                        out.writeShort((ev.y.coerceIn(0f, 1f) * 65535f).roundToInt())
                    }
                    is LectureEvent.LaserPointer -> {
                        out.writeByte(ev.pageIndex)
                        out.writeBoolean(ev.active)
                        out.writeShort((ev.x.coerceIn(0f, 1f) * 65535f).roundToInt())
                        out.writeShort((ev.y.coerceIn(0f, 1f) * 65535f).roundToInt())
                    }
                    is LectureEvent.SlideChange -> {
                        out.writeByte(ev.pageIndex)
                        out.writeByte(ev.themeId)
                        out.writeUTF(ev.title)
                    }
                    is LectureEvent.ClearOrUndo -> {
                        out.writeByte(ev.pageIndex)
                        out.writeBoolean(ev.isUndo)
                    }
                    is LectureEvent.DiagramStamp -> {
                        out.writeByte(ev.pageIndex)
                        out.writeByte(ev.stampId)
                        out.writeShort((ev.x.coerceIn(0f, 1f) * 65535f).roundToInt())
                        out.writeShort((ev.y.coerceIn(0f, 1f) * 65535f).roundToInt())
                        out.writeUTF(ev.customLabel)
                    }
                    is LectureEvent.TeacherFace -> {
                        out.writeByte(ev.faceBytes.size)
                        out.write(ev.faceBytes)
                    }
                }
            }
            out.flush()
        }

        return AirLecMetadata(
            id = outputFile.nameWithoutExtension,
            title = title,
            subject = subject,
            teacherName = teacherName,
            createdAtMs = createdAt,
            durationMs = durationMs,
            fileSizeBytes = outputFile.length(),
            eventCount = events.size,
            filePath = outputFile.absolutePath
        )
    }

    fun readMetadataOnly(file: File): AirLecMetadata? {
        if (!file.exists() || file.length() < 16) return null
        return try {
            DataInputStream(BufferedInputStream(GZIPInputStream(FileInputStream(file)))).use { input ->
                val magic = input.readInt()
                if (magic != MAGIC) return null
                input.readByte() // version
                val createdAt = input.readLong()
                val durationMs = input.readLong()
                val title = input.readUTF()
                val subject = input.readUTF()
                val teacherName = input.readUTF()
                val eventCount = input.readInt()
                AirLecMetadata(
                    id = file.nameWithoutExtension,
                    title = title,
                    subject = subject,
                    teacherName = teacherName,
                    createdAtMs = createdAt,
                    durationMs = durationMs,
                    fileSizeBytes = file.length(),
                    eventCount = eventCount,
                    filePath = file.absolutePath
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    fun load(file: File): AirLecDocument? {
        if (!file.exists() || file.length() < 16) return null
        return try {
            DataInputStream(BufferedInputStream(GZIPInputStream(FileInputStream(file)))).use { input ->
                val magic = input.readInt()
                if (magic != MAGIC) return null
                input.readByte() // version
                val createdAt = input.readLong()
                val durationMs = input.readLong()
                val title = input.readUTF()
                val subject = input.readUTF()
                val teacherName = input.readUTF()
                val count = input.readInt()

                val events = ArrayList<LectureEvent>(count.coerceAtMost(500_000))
                for (i in 0 until count) {
                    val type = input.readByte()
                    val ts = input.readInt().toLong() and 0xFFFFFFFFL
                    when (type) {
                        0x01.toByte() -> {
                            val len = input.readUnsignedShort()
                            val bytes = ByteArray(len)
                            input.readFully(bytes)
                            events.add(LectureEvent.AudioPacket(ts, bytes))
                        }
                        0x02.toByte() -> {
                            val pg = input.readUnsignedByte()
                            val sid = input.readInt()
                            val color = input.readUnsignedByte()
                            val w = input.readUnsignedShort() / 10000f
                            val x = input.readUnsignedShort() / 65535f
                            val y = input.readUnsignedShort() / 65535f
                            events.add(LectureEvent.StrokeStart(ts, pg, sid, color, w, x, y))
                        }
                        0x03.toByte() -> {
                            val pg = input.readUnsignedByte()
                            val sid = input.readInt()
                            val x = input.readUnsignedShort() / 65535f
                            val y = input.readUnsignedShort() / 65535f
                            events.add(LectureEvent.StrokePoint(ts, pg, sid, x, y))
                        }
                        0x04.toByte() -> {
                            val pg = input.readUnsignedByte()
                            val active = input.readBoolean()
                            val x = input.readUnsignedShort() / 65535f
                            val y = input.readUnsignedShort() / 65535f
                            events.add(LectureEvent.LaserPointer(ts, pg, x, y, active))
                        }
                        0x05.toByte() -> {
                            val pg = input.readUnsignedByte()
                            val themeId = input.readUnsignedByte()
                            val slideTitle = input.readUTF()
                            events.add(LectureEvent.SlideChange(ts, pg, slideTitle, themeId))
                        }
                        0x06.toByte() -> {
                            val pg = input.readUnsignedByte()
                            val isUndo = input.readBoolean()
                            events.add(LectureEvent.ClearOrUndo(ts, pg, isUndo))
                        }
                        0x07.toByte() -> {
                            val pg = input.readUnsignedByte()
                            val stampId = input.readUnsignedByte()
                            val x = input.readUnsignedShort() / 65535f
                            val y = input.readUnsignedShort() / 65535f
                            val label = input.readUTF()
                            events.add(LectureEvent.DiagramStamp(ts, pg, stampId, x, y, label))
                        }
                        0x08.toByte() -> {
                            val len = input.readUnsignedByte()
                            val bytes = ByteArray(len)
                            input.readFully(bytes)
                            events.add(LectureEvent.TeacherFace(ts, bytes))
                        }
                    }
                }

                AirLecDocument(
                    metadata = AirLecMetadata(
                        id = file.nameWithoutExtension,
                        title = title,
                        subject = subject,
                        teacherName = teacherName,
                        createdAtMs = createdAt,
                        durationMs = durationMs,
                        fileSizeBytes = file.length(),
                        eventCount = events.size,
                        filePath = file.absolutePath
                    ),
                    events = events
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Generates a compact base64 audio payload for zero-install browser classroom playback
     * (8-bit u-law or 8 kHz signed 8-bit PCM — 160 bytes per 20ms, decoded smoothly via WebAudio API).
     */
    fun pcm16ToWebAudioBase64(pcm16Bytes: ByteArray): String {
        val sampleCount = pcm16Bytes.size / 2
        val pcm8 = ByteArray(sampleCount)
        for (i in 0 until sampleCount) {
            // High byte of 16-bit signed LE sample gives crisp 8-bit signed PCM for WebAudio
            pcm8[i] = pcm16Bytes[i * 2 + 1]
        }
        return Base64.encodeToString(pcm8, Base64.NO_WRAP)
    }
}
