package com.aetherweb.app.hybrid

import android.graphics.Bitmap
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * Zero-bloat QR code decoder reusing the bundled zxing-core dependency.
 * Works with both system camera thumbnails and Android Photo Picker images
 * without adding CameraX or broad storage permissions.
 */
object QrCodeDecoder {
    fun decodeBitmap(bitmap: Bitmap): String? {
        val scaled = scaleDownIfNeeded(bitmap, maxDim = 1024)
        val width = scaled.width
        val height = scaled.height
        if (width <= 0 || height <= 0) return null
        val pixels = IntArray(width * height)
        scaled.getPixels(pixels, 0, width, 0, 0, width, height)
        val source = RGBLuminanceSource(width, height, pixels)
        val binary = BinaryBitmap(HybridBinarizer(source))
        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.CHARACTER_SET to "UTF-8"
        )
        return runCatching {
            MultiFormatReader().decode(binary, hints)?.text?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / largest.toFloat()
        val w = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }
}
