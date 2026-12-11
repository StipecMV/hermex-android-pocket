package com.uzairansar.hermex.ui.bots

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import com.uzairansar.hermex.transport.HermesProfileCalls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max

/**
 * Turns a picked image into the `data:` URL `profiles.set_asset` carries (iOS
 * `BotProfileEditor.avatarDataURL`, `BotProfileEditor.swift:489-506`): the longest edge is drawn
 * down to 1024 px, PNG is tried first, then the same JPEG quality ladder, and the first encoding
 * that fits the host's 2 MB asset cap wins. Anything the decoder cannot read, or that never fits,
 * is null and the editor keeps the drawn face.
 */
object BotAvatarPhoto {
    /** iOS `avatarDataURL`'s 1024 px longest edge. */
    const val MAX_EDGE_PIXELS = 1_024

    /** The host's decoded asset cap; the data URL adds only a small header on top. */
    const val MAX_ENCODED_BYTES = 2_000_000

    /** iOS's JPEG ladder, in order. */
    private val JPEG_QUALITIES = intArrayOf(88, 72, 56, 40)

    suspend fun dataUrl(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull() ?: return@withContext null
        dataUrl(bytes)
    }

    /** The pure half: image bytes in, a `data:image/…` URL out (or null). */
    fun dataUrl(source: ByteArray): String? {
        val decoded = runCatching { BitmapFactory.decodeByteArray(source, 0, source.size) }.getOrNull()
            ?: return null
        val scaled = scaleDown(decoded)
        val png = runCatching { compress(scaled, Bitmap.CompressFormat.PNG, 100) }.getOrNull()
        if (png != null && png.size <= MAX_ENCODED_BYTES) {
            return "data:image/png;base64," + Base64.encodeToString(png, Base64.NO_WRAP)
        }
        for (quality in JPEG_QUALITIES) {
            val jpeg = runCatching { compress(scaled, Bitmap.CompressFormat.JPEG, quality) }.getOrNull() ?: continue
            if (jpeg.size <= MAX_ENCODED_BYTES) {
                return "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP)
            }
        }
        return null
    }

    private fun scaleDown(bitmap: Bitmap): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= MAX_EDGE_PIXELS) return bitmap
        val scale = MAX_EDGE_PIXELS.toDouble() / longest
        val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }

    private fun compress(bitmap: Bitmap, format: Bitmap.CompressFormat, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(format, quality, out)
        return out.toByteArray()
    }

    /** True when a produced data URL clears the same cap the transport admits. */
    fun admissible(dataUrl: String?): Boolean =
        dataUrl != null && HermesProfileCalls.isAvatarDataAdmissible(dataUrl)
}
