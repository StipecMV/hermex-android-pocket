package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.TranscriptMediaReference
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * iOS `TranscriptMediaExportSupport.videoFile(for:named:)` (e70feb0a / #1942): a sent video's
 * original exports under its attachment name, keeping the reference's own video extension.
 */
class TranscriptMediaExportSupportTest {

    @Test
    fun aNamedVideoExportsUnderItsAttachmentName() {
        val target = TranscriptMediaExportSupport.videoFile(
            TranscriptMediaReference("/tmp/hermes/recording.mp4"),
            name = "clip.mp4",
        )

        assertEquals("clip.mp4", target.filename)
        assertEquals("video/mp4", target.mimeType)
    }

    @Test
    fun anExtensionlessNameGetsTheReferenceExtension() {
        val target = TranscriptMediaExportSupport.videoFile(
            TranscriptMediaReference("/tmp/hermes/recording.mov"),
            name = "demo run",
        )

        assertEquals("demo_run.mov", target.filename)
        assertEquals("video/quicktime", target.mimeType)
    }

    @Test
    fun withoutANameTheReferenceNameAndExtensionAreUsed() {
        val target = TranscriptMediaExportSupport.videoFile(TranscriptMediaReference("/tmp/hermes/clip.m4v"))

        assertEquals("clip.m4v", target.filename)
        assertEquals("video/x-m4v", target.mimeType)
    }

    @Test
    fun anExtensionlessVideoDefaultsToMp4() {
        val target = TranscriptMediaExportSupport.videoFile(TranscriptMediaReference("/tmp/hermes/clip"))

        assertEquals("clip.mp4", target.filename)
        assertEquals("video/mp4", target.mimeType)
    }

    @Test
    fun aPathInTheAttachmentNameUsesOnlyItsLastComponent() {
        val target = TranscriptMediaExportSupport.videoFile(
            TranscriptMediaReference("/tmp/hermes/recording.mp4"),
            name = "/var/tmp/holiday cut.mp4",
        )

        assertEquals("holiday cut.mp4", target.filename)
    }
}
