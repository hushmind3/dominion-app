package com.dominion.mobile.data.harness

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * Encodes a user-selected chat image for the paired PC engine's vision model.
 * Downscales to a bounded side and JPEG-compresses so phone screenshots stay
 * well inside the engine request limits. Returns null on undecodable data.
 */
internal object ChatImagePayload {
    const val MAX_SIDE = 1600
    const val MAX_JPEG_BYTES = 2_000_000

    fun encode(bytes: ByteArray): String? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE * 2) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }
            )
            if (decoded == null) null else {
                try {
                    val ratio = minOf(1.0, MAX_SIDE.toDouble() / maxOf(decoded.width, decoded.height))
                    val scaled = if (ratio < 1.0) Bitmap.createScaledBitmap(
                        decoded,
                        maxOf(1, (decoded.width * ratio).toInt()),
                        maxOf(1, (decoded.height * ratio).toInt()),
                        true
                    ) else decoded
                    try {
                        var quality = 82
                        var out = ByteArrayOutputStream()
                        while (true) {
                            out = ByteArrayOutputStream()
                            check(scaled.compress(Bitmap.CompressFormat.JPEG, quality, out))
                            if (out.size() <= MAX_JPEG_BYTES || quality <= 42) break
                            quality -= 10
                        }
                        if (out.size() > MAX_JPEG_BYTES) null else
                            "data:image/jpeg;base64," +
                                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    } finally {
                        if (scaled !== decoded) scaled.recycle()
                    }
                } finally {
                    decoded.recycle()
                }
            }
        }
    } catch (_: Throwable) {
        null
    }
}
