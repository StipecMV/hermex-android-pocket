package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.TranscriptMediaKind
import com.uzairansar.hermex.core.model.TranscriptMediaReference
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * iOS `18529cac` (#1697/#414): the lightbox's Share action offers the full-size media under its
 * own name through the system share sheet. These tests fail before the port: there was no share
 * payload — the button opened the file exporter only.
 */
class TranscriptMediaSharePolicyTest {

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

    @Test
    fun `a share keeps the media name or appends the extension its bytes resolve to`() {
        val named = TranscriptMediaReference("/tmp/photo.png")
        assertEquals("photo.png", TranscriptMediaSharePolicy.shareFileName(named, png))

        val extensionless = TranscriptMediaReference("/tmp/screenshot")
        assertEquals("screenshot.png", TranscriptMediaSharePolicy.shareFileName(extensionless, png))
        assertEquals("screenshot.jpg", TranscriptMediaSharePolicy.shareFileName(extensionless, jpeg))
    }

    @Test
    fun `a display name with characters a file cannot carry is made safe`() {
        val reference = TranscriptMediaReference("/tmp/report final (1)")

        assertEquals("report_final_1.png", TranscriptMediaSharePolicy.shareFileName(reference, png))
    }

    @Test
    fun `the share mime type follows the media kind`() {
        assertEquals("image/*", TranscriptMediaSharePolicy.mimeType(TranscriptMediaKind.Image))
        assertEquals("audio/*", TranscriptMediaSharePolicy.mimeType(TranscriptMediaKind.Audio))
        assertEquals("video/*", TranscriptMediaSharePolicy.mimeType(TranscriptMediaKind.Video))
        assertEquals(
            "application/octet-stream",
            TranscriptMediaSharePolicy.mimeType(TranscriptMediaKind.Unsupported),
        )
    }
}
