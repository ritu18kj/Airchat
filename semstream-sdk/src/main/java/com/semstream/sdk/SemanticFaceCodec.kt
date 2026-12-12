package com.semstream.sdk

import android.annotation.SuppressLint
import android.util.Base64
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Exact 28-byte Semantic Face Expression Frame.
 *
 * At 15 FPS: 28 bytes * 15 = 420 bytes/sec = 3.36 kbps.
 * Combined with 5.9 kbps AMR-NB voice = ~9.3 kbps total (~4.1 MB/hr),
 * roughly 128x smaller than 720p H.264 video calling.
 */
data class SemanticFaceFrame(
    val sequence: Int = 0,
    val timestampMs: Long = System.currentTimeMillis(),
    val faceDetected: Boolean = false,
    val isSpeaking: Boolean = false,
    val yawDeg: Float = 0f,       // -60..+60 deg
    val pitchDeg: Float = 0f,     // -45..+45 deg
    val rollDeg: Float = 0f,      // -45..+45 deg
    val leftEyeOpen: Float = 1f,  // 0..1
    val rightEyeOpen: Float = 1f, // 0..1
    val mouthOpen: Float = 0f,    // 0..1
    val mouthSmile: Float = 0.2f, // 0..1
    val mouthWidth: Float = 0.5f, // 0..1
    val leftBrowRaise: Float = 0.5f,  // 0..1
    val rightBrowRaise: Float = 0.5f, // 0..1
    val gazeX: Float = 0f,        // -1..+1
    val gazeY: Float = 0f,        // -1..+1
    val voiceRms: Float = 0f,     // 0..1 (drives lip-sync even when face occluded)
    val avatarStyle: Int = 0,     // 0=Studio Ink, 1=Warm Portrait, 2=Cyber Wireframe
    val paletteId: Int = 0,       // 0..4 skin/accent theme
    val centerX: Float = 0.5f,    // 0..1
    val centerY: Float = 0.5f,    // 0..1
    val faceScale: Float = 0.5f   // 0..1
)

object SemanticFaceCodec {
    const val PACKET_SIZE_BYTES = 28
    private const val MAGIC: Byte = 0x53 // 'S'

    fun encode(frame: SemanticFaceFrame): ByteArray {
        val buf = ByteBuffer.allocate(PACKET_SIZE_BYTES)
        var flags = 0
        if (frame.faceDetected) flags = flags or 0x01
        if (frame.isSpeaking || frame.voiceRms > 0.08f) flags = flags or 0x02

        buf.put(MAGIC)                                              // [0]
        buf.put(flags.toByte())                                     // [1]
        buf.putShort((frame.sequence and 0xFFFF).toShort())         // [2..3]
        buf.putInt((frame.timestampMs and 0xFFFFFFFFL).toInt())     // [4..7]
        buf.put(quantizeSigned(frame.yawDeg, 60f))                  // [8]
        buf.put(quantizeSigned(frame.pitchDeg, 45f))                // [9]
        buf.put(quantizeSigned(frame.rollDeg, 45f))                 // [10]
        buf.put(quantizeUnit(frame.leftEyeOpen))                    // [11]
        buf.put(quantizeUnit(frame.rightEyeOpen))                   // [12]
        buf.put(quantizeUnit(frame.mouthOpen))                      // [13]
        buf.put(quantizeUnit(frame.mouthSmile))                     // [14]
        buf.put(quantizeUnit(frame.mouthWidth))                     // [15]
        buf.put(quantizeUnit(frame.leftBrowRaise))                  // [16]
        buf.put(quantizeUnit(frame.rightBrowRaise))                 // [17]
        buf.put(quantizeSigned(frame.gazeX, 1f))                    // [18]
        buf.put(quantizeSigned(frame.gazeY, 1f))                    // [19]
        buf.put(quantizeUnit(frame.voiceRms))                       // [20]
        buf.put((frame.avatarStyle and 0xFF).toByte())              // [21]
        buf.put((frame.paletteId and 0xFF).toByte())                // [22]
        buf.put(quantizeUnit(frame.centerX))                        // [23]
        buf.put(quantizeUnit(frame.centerY))                        // [24]
        buf.put(quantizeUnit(frame.faceScale))                      // [25]
        buf.put(0.toByte())                                         // [26] reserved

        val arr = buf.array()
        var xor = 0
        for (i in 0 until PACKET_SIZE_BYTES - 1) {
            xor = xor xor (arr[i].toInt() and 0xFF)
        }
        arr[27] = xor.toByte()                                      // [27] checksum
        return arr
    }

    fun decode(bytes: ByteArray): SemanticFaceFrame? {
        if (bytes.size < PACKET_SIZE_BYTES || bytes[0] != MAGIC) return null
        var xor = 0
        for (i in 0 until PACKET_SIZE_BYTES - 1) {
            xor = xor xor (bytes[i].toInt() and 0xFF)
        }
        if ((xor and 0xFF) != (bytes[27].toInt() and 0xFF)) return null

        val buf = ByteBuffer.wrap(bytes)
        buf.get() // magic
        val flags = buf.get().toInt() and 0xFF
        val seq = buf.short.toInt() and 0xFFFF
        val tsLow = buf.int.toLong() and 0xFFFFFFFFL

        return SemanticFaceFrame(
            sequence = seq,
            timestampMs = tsLow,
            faceDetected = (flags and 0x01) != 0,
            isSpeaking = (flags and 0x02) != 0,
            yawDeg = dequantizeSigned(buf.get(), 60f),
            pitchDeg = dequantizeSigned(buf.get(), 45f),
            rollDeg = dequantizeSigned(buf.get(), 45f),
            leftEyeOpen = dequantizeUnit(buf.get()),
            rightEyeOpen = dequantizeUnit(buf.get()),
            mouthOpen = dequantizeUnit(buf.get()),
            mouthSmile = dequantizeUnit(buf.get()),
            mouthWidth = dequantizeUnit(buf.get()),
            leftBrowRaise = dequantizeUnit(buf.get()),
            rightBrowRaise = dequantizeUnit(buf.get()),
            gazeX = dequantizeSigned(buf.get(), 1f),
            gazeY = dequantizeSigned(buf.get(), 1f),
            voiceRms = dequantizeUnit(buf.get()),
            avatarStyle = buf.get().toInt() and 0xFF,
            paletteId = buf.get().toInt() and 0xFF,
            centerX = dequantizeUnit(buf.get()),
            centerY = dequantizeUnit(buf.get()),
            faceScale = dequantizeUnit(buf.get())
        )
    }

    fun encodeBase64(frame: SemanticFaceFrame): String =
        Base64.encodeToString(encode(frame), Base64.NO_WRAP)

    fun decodeBase64(b64: String): SemanticFaceFrame? = try {
        decode(Base64.decode(b64, Base64.DEFAULT))
    } catch (_: Exception) {
        null
    }

    fun toWebJson(frame: SemanticFaceFrame): String {
        return """{"t":"face","fd":${frame.faceDetected},"sp":${frame.isSpeaking},""" +
            """"y":${fmt(frame.yawDeg)},"p":${fmt(frame.pitchDeg)},"r":${fmt(frame.rollDeg)},""" +
            """"le":${fmt(frame.leftEyeOpen)},"re":${fmt(frame.rightEyeOpen)},""" +
            """"mo":${fmt(frame.mouthOpen)},"ms":${fmt(frame.mouthSmile)},"mw":${fmt(frame.mouthWidth)},""" +
            """"lb":${fmt(frame.leftBrowRaise)},"rb":${fmt(frame.rightBrowRaise)},""" +
            """"rms":${fmt(frame.voiceRms)},"st":${frame.avatarStyle},"pal":${frame.paletteId}}"""
    }

    private fun fmt(v: Float): String = String.format(java.util.Locale.US, "%.3f", v)

    private fun quantizeSigned(value: Float, maxAbs: Float): Byte {
        val norm = (value / maxAbs).coerceIn(-1f, 1f)
        return (norm * 127f).roundToInt().coerceIn(-127, 127).toByte()
    }

    private fun dequantizeSigned(b: Byte, maxAbs: Float): Float =
        (b.toInt() / 127f) * maxAbs

    private fun quantizeUnit(value: Float): Byte =
        (value.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toByte()

    private fun dequantizeUnit(b: Byte): Float =
        (b.toInt() and 0xFF) / 255f
}

/**
 * On-device CameraX ImageAnalysis.Analyzer powered by bundled offline Google ML Kit Face Detection.
 * Extracts real head pose (yaw/pitch/roll), blinks, smile, eyebrow lift, and lip aperture at ~15 FPS.
 */
class FaceSemanticAnalyzer(
    private val targetFpsProvider: () -> Int = { 15 },
    private val voiceRmsProvider: () -> Float = { 0f },
    private val avatarStyleProvider: () -> Int = { 0 },
    private val paletteIdProvider: () -> Int = { 0 },
    private val onSemanticFrame: (SemanticFaceFrame) -> Unit
) : ImageAnalysis.Analyzer {

    companion object {
        private const val TAG = "FaceSemanticAnalyzer"
    }

    private val detector: FaceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.15f)
            .enableTracking()
            .build()
    )

    private var sequence = 0
    private var lastEmitMs = 0L
    private var isProcessing = false

    // EMA smoothing state for silky avatar motion
    private var smoothYaw = 0f
    private var smoothPitch = 0f
    private var smoothRoll = 0f
    private var smoothMouthOpen = 0f
    private var smoothSmile = 0.2f
    private var smoothLeftEye = 1f
    private var smoothRightEye = 1f
    private var smoothLeftBrow = 0.5f
    private var smoothRightBrow = 0.5f

    @SuppressLint("UnsafeOptInUsageError")
    override fun analyze(imageProxy: ImageProxy) {
        val now = System.currentTimeMillis()
        val minIntervalMs = (1000L / targetFpsProvider().coerceIn(4, 24))
        if (isProcessing || (now - lastEmitMs) < minIntervalMs) {
            imageProxy.close()
            return
        }

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        isProcessing = true
        lastEmitMs = now
        val rotation = imageProxy.imageInfo.rotationDegrees
        val imgWidth = if (rotation == 90 || rotation == 270) imageProxy.height else imageProxy.width
        val imgHeight = if (rotation == 90 || rotation == 270) imageProxy.width else imageProxy.height

        val inputImage = InputImage.fromMediaImage(mediaImage, rotation)
        detector.process(inputImage)
            .addOnSuccessListener { faces ->
                val primaryFace = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                val frame = buildFrameFromFace(primaryFace, imgWidth.coerceAtLeast(1), imgHeight.coerceAtLeast(1))
                onSemanticFrame(frame)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "ML Kit face detection frame skipped: ${e.message}")
            }
            .addOnCompleteListener {
                isProcessing = false
                imageProxy.close()
            }
    }

    private fun buildFrameFromFace(face: Face?, imgW: Int, imgH: Int): SemanticFaceFrame {
        val rms = voiceRmsProvider().coerceIn(0f, 1f)
        val seq = sequence++
        if (face == null) {
            return SemanticFaceFrame(
                sequence = seq,
                timestampMs = System.currentTimeMillis(),
                faceDetected = false,
                isSpeaking = rms > 0.08f,
                yawDeg = smoothYaw * 0.92f,
                pitchDeg = smoothPitch * 0.92f,
                rollDeg = smoothRoll * 0.92f,
                leftEyeOpen = 0.95f,
                rightEyeOpen = 0.95f,
                mouthOpen = (rms * 0.85f).coerceIn(0f, 1f),
                mouthSmile = 0.2f,
                voiceRms = rms,
                avatarStyle = avatarStyleProvider(),
                paletteId = paletteIdProvider()
            )
        }

        val box = face.boundingBox
        val faceH = box.height().toFloat().coerceAtLeast(1f)
        val faceW = box.width().toFloat().coerceAtLeast(1f)

        // Head pose angles from ML Kit (mirror yaw for natural selfie feel)
        val rawYaw = (-face.headEulerAngleY).coerceIn(-55f, 55f)
        val rawPitch = face.headEulerAngleX.coerceIn(-40f, 40f)
        val rawRoll = (-face.headEulerAngleZ).coerceIn(-40f, 40f)

        val rawLeftEye = face.leftEyeOpenProbability ?: 0.95f
        val rawRightEye = face.rightEyeOpenProbability ?: 0.95f
        val rawSmile = face.smilingProbability ?: 0.2f

        // Real lip aperture & mouth width from ML Kit facial contours
        val upperLipBottom = face.getContour(FaceContour.UPPER_LIP_BOTTOM)?.points
        val lowerLipTop = face.getContour(FaceContour.LOWER_LIP_TOP)?.points
        val upperLipTop = face.getContour(FaceContour.UPPER_LIP_TOP)?.points

        var contourMouthOpen = 0f
        if (!upperLipBottom.isNullOrEmpty() && !lowerLipTop.isNullOrEmpty()) {
            val midUpper = upperLipBottom[upperLipBottom.size / 2]
            val midLower = lowerLipTop[lowerLipTop.size / 2]
            val gapPx = abs(midLower.y - midUpper.y)
            contourMouthOpen = ((gapPx / faceH) * 6.5f).coerceIn(0f, 1f)
        }
        // Fuse visual lip aperture with voice RMS so speech lip-sync stays crisp in dim rooms
        val rawMouthOpen = maxOf(contourMouthOpen, rms * 0.82f).coerceIn(0f, 1f)

        var rawMouthWidth = 0.5f
        if (!upperLipTop.isNullOrEmpty() && upperLipTop.size >= 2) {
            val leftCorner = upperLipTop.first()
            val rightCorner = upperLipTop.last()
            val widthPx = hypot((rightCorner.x - leftCorner.x).toDouble(), (rightCorner.y - leftCorner.y).toDouble()).toFloat()
            rawMouthWidth = ((widthPx / faceW) * 1.35f).coerceIn(0.25f, 0.95f)
        }

        // Real eyebrow elevation relative to eyes
        val leftBrow = face.getContour(FaceContour.LEFT_EYEBROW_TOP)?.points
        val leftEye = face.getContour(FaceContour.LEFT_EYE)?.points
        val rightBrow = face.getContour(FaceContour.RIGHT_EYEBROW_TOP)?.points
        val rightEye = face.getContour(FaceContour.RIGHT_EYE)?.points

        val rawLeftBrow = computeBrowLift(leftBrow, leftEye, faceH)
        val rawRightBrow = computeBrowLift(rightBrow, rightEye, faceH)

        // Smooth motion (alpha = 0.42 for responsive yet jitter-free tracking)
        val a = 0.42f
        smoothYaw = lerp(smoothYaw, rawYaw, a)
        smoothPitch = lerp(smoothPitch, rawPitch, a)
        smoothRoll = lerp(smoothRoll, rawRoll, a)
        smoothLeftEye = lerp(smoothLeftEye, rawLeftEye, 0.65f)
        smoothRightEye = lerp(smoothRightEye, rawRightEye, 0.65f)
        smoothMouthOpen = lerp(smoothMouthOpen, rawMouthOpen, 0.6f)
        smoothSmile = lerp(smoothSmile, rawSmile, 0.35f)
        smoothLeftBrow = lerp(smoothLeftBrow, rawLeftBrow, 0.4f)
        smoothRightBrow = lerp(smoothRightBrow, rawRightBrow, 0.4f)

        return SemanticFaceFrame(
            sequence = seq,
            timestampMs = System.currentTimeMillis(),
            faceDetected = true,
            isSpeaking = rms > 0.08f || smoothMouthOpen > 0.18f,
            yawDeg = smoothYaw,
            pitchDeg = smoothPitch,
            rollDeg = smoothRoll,
            leftEyeOpen = smoothLeftEye,
            rightEyeOpen = smoothRightEye,
            mouthOpen = smoothMouthOpen,
            mouthSmile = smoothSmile,
            mouthWidth = rawMouthWidth,
            leftBrowRaise = smoothLeftBrow,
            rightBrowRaise = smoothRightBrow,
            gazeX = (smoothYaw / 45f).coerceIn(-0.8f, 0.8f),
            gazeY = (-smoothPitch / 35f).coerceIn(-0.8f, 0.8f),
            voiceRms = rms,
            avatarStyle = avatarStyleProvider(),
            paletteId = paletteIdProvider(),
            centerX = (box.exactCenterX() / imgW).coerceIn(0f, 1f),
            centerY = (box.exactCenterY() / imgH).coerceIn(0f, 1f),
            faceScale = (faceW / imgW).coerceIn(0.1f, 0.95f)
        )
    }

    private fun computeBrowLift(
        browPts: List<android.graphics.PointF>?,
        eyePts: List<android.graphics.PointF>?,
        faceH: Float
    ): Float {
        if (browPts.isNullOrEmpty() || eyePts.isNullOrEmpty()) return 0.5f
        val browY = browPts[browPts.size / 2].y
        val eyeY = eyePts.map { it.y }.average().toFloat()
        val distRatio = ((eyeY - browY) / faceH).coerceIn(0.04f, 0.22f)
        return ((distRatio - 0.06f) / 0.12f).coerceIn(0f, 1f)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun close() {
        try { detector.close() } catch (_: Exception) {}
    }
}
