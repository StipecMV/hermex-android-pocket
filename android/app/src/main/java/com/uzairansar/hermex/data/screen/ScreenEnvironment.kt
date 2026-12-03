package com.uzairansar.hermex.data.screen

import android.graphics.BitmapFactory
import kotlinx.serialization.json.JsonObject

/**
 * A Screen's dependencies: which Profile's desktop it shows, what the header calls it, the
 * encrypted hold it saves under the server's address, the socket its stream dials, and the host
 * calls one attach makes. Port of what iOS `ScreenView.init` hands `ScreenSession`
 * (`ScreenView.swift:22-34`): a `BotClient` per screen, `ScreenHoldStore.shared`, and
 * `NativeRFBSocket`.
 */
internal class ScreenEnvironment(
    /** The Profile whose screen this is, as `display.*` names it. */
    val profile: String,
    /** What the header calls this screen: the Profile's name, as iOS's `title` (`ScreenView.swift:24-33`). */
    val title: String,
    /** The Keychain scope a hold is saved under: the server's own address. */
    val serverKey: String,
    val holds: ScreenHoldStore,
    /** The stream's socket, dialled with the URL a ticket minted. */
    val socketFactory: (url: String) -> RfbSocket,
    /** This session's host calls: one gateway connection per Screen. */
    private val callsFactory: (onLeaseEvent: (JsonObject) -> Unit) -> ScreenHostCalls,
) {
    fun calls(onLeaseEvent: (JsonObject) -> Unit): ScreenHostCalls = callsFactory(onLeaseEvent)
}

/**
 * Tight's JPEG rectangles, decoded by the platform: `BitmapFactory` here, Core Graphics on iOS
 * (`RFBDecoder.swift:534-541`).
 *
 * The frame arrives at its own size and is copied out before the bitmap is recycled, so the
 * decoder may hold the stride `BitmapFactory` chose.
 */
internal object BitmapRfbJpegDecoder : RfbJpegDecoder {
    override fun decode(bytes: ByteArray): RfbImage? {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            RfbImage(bitmap.width, bitmap.height, pixels)
        } finally {
            bitmap.recycle()
        }
    }
}
