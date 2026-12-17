package com.uzairansar.hermex.ui.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceFilePreviewPolicyTest {
    @Test
    fun recognizesIosMarkdownPreviewExtensions() {
        assertTrue(WorkspaceFilePreviewPolicy.isMarkdown("README.md"))
        assertTrue(WorkspaceFilePreviewPolicy.isMarkdown("guide.MARKDOWN"))
        assertTrue(WorkspaceFilePreviewPolicy.isMarkdown("notes.mdown"))
        assertTrue(WorkspaceFilePreviewPolicy.isMarkdown("draft.mkd"))
        assertFalse(WorkspaceFilePreviewPolicy.isMarkdown("notes.txt"))
    }

    @Test
    fun htmlFilesRenderAsAPageUnlessTruncatedOrOverTheLimit() {
        assertTrue(WorkspaceFilePreviewPolicy.isHTML("report.html"))
        assertTrue(WorkspaceFilePreviewPolicy.isHTML("/repo/Report.HTM"))
        assertFalse(WorkspaceFilePreviewPolicy.isHTML("README.md"))
        assertFalse(WorkspaceFilePreviewPolicy.isHTML("report.txt"))

        assertEquals("<h1>Hi</h1>", WorkspaceFilePreviewPolicy.htmlPreviewPage("<h1>Hi</h1>", isTruncated = false))
        assertNull(WorkspaceFilePreviewPolicy.htmlPreviewPage("<h1>Hi</h1>", isTruncated = true))
        assertNull(WorkspaceFilePreviewPolicy.htmlPreviewPage(null, isTruncated = false))
    }

    @Test
    fun classifiesRasterImagesLikeIosPreview() {
        assertTrue(WorkspaceFilePreviewPolicy.isRasterImage("/repo/image.PNG"))
        assertTrue(WorkspaceFilePreviewPolicy.isRasterImage("icon.ico"))
        assertFalse(WorkspaceFilePreviewPolicy.isRasterImage("diagram.svg"))
    }

    @Test
    fun classifiesKnownUnsupportedBinariesLikeIosPreview() {
        assertTrue(WorkspaceFilePreviewPolicy.isKnownUnsupportedBinary("archive.zip"))
        assertTrue(WorkspaceFilePreviewPolicy.isKnownUnsupportedBinary("/repo/data.sqlite"))
        assertFalse(WorkspaceFilePreviewPolicy.isKnownUnsupportedBinary("/repo/report.pdf"))
        assertFalse(WorkspaceFilePreviewPolicy.isKnownUnsupportedBinary("diagram.svg"))
        assertFalse(WorkspaceFilePreviewPolicy.isKnownUnsupportedBinary("README.md"))
    }

    @Test
    fun resolvesPreviewKindsLikeIosBinaryFilePreview() {
        // iOS BinaryFilePreview.quickLookExtensions, split into the kinds Android can draw natively.
        assertEquals(WorkspacePreviewKind.Pdf, WorkspaceFilePreviewPolicy.previewKind("/repo/report.PDF"))
        listOf("voice.mp3", "voice.m4a", "track.flac", "clip.wav", "clip.aiff").forEach {
            assertEquals(it, WorkspacePreviewKind.Audio, WorkspaceFilePreviewPolicy.previewKind(it))
        }
        listOf("clip.mp4", "clip.mov", "clip.avi").forEach {
            assertEquals(it, WorkspacePreviewKind.Video, WorkspaceFilePreviewPolicy.previewKind(it))
        }
        // Quick Look-only documents: downloaded for export, shown as No Preview on Android.
        listOf(
            "notes.docx", "notes.docx", "deck.key", "sheet.numbers", "doc.pages",
            "deck.ppt", "deck.pptx", "memo.rtf", "diagram.svg", "model.usdz",
            "sheet.xls", "sheet.xlsx",
        ).forEach {
            assertEquals(it, WorkspacePreviewKind.DownloadOnly, WorkspaceFilePreviewPolicy.previewKind(it))
        }
        // iOS BinaryFilePreview.unavailableExtensions: never downloaded.
        listOf("archive.zip", "archive.tar.gz", "app.exe", "lib.so.a", "data.sqlite", "pkg.dmg").forEach {
            assertEquals(it, WorkspacePreviewKind.Unavailable, WorkspaceFilePreviewPolicy.previewKind(it))
        }
        assertEquals(WorkspacePreviewKind.Image, WorkspaceFilePreviewPolicy.previewKind("photo.png"))
        assertEquals(WorkspacePreviewKind.Text, WorkspaceFilePreviewPolicy.previewKind("README.md"))
        assertEquals(WorkspacePreviewKind.Text, WorkspaceFilePreviewPolicy.previewKind("notes.txt"))
    }

    @Test
    fun officeDocumentsAreDownloadedForExportLikeIosQuickLookFallback() {
        assertTrue(WorkspaceFilePreviewPolicy.shouldLoadRawPreview("report.pdf"))
        assertTrue(WorkspaceFilePreviewPolicy.shouldLoadRawPreview("notes.docx"))
        assertTrue(WorkspaceFilePreviewPolicy.shouldLoadRawPreview("voice.mp3"))
        assertTrue(WorkspaceFilePreviewPolicy.shouldLoadRawPreview("clip.mp4"))
        assertFalse(WorkspaceFilePreviewPolicy.shouldLoadRawPreview("archive.zip"))
        assertFalse(WorkspaceFilePreviewPolicy.loadsTextPreview("report.pdf"))
        assertFalse(WorkspaceFilePreviewPolicy.loadsTextPreview("notes.docx"))
        assertTrue(WorkspaceFilePreviewPolicy.loadsTextPreview("README.md"))
    }

    @Test
    fun quickLookDownloadCapMatchesTheIos25MegabyteLimit() {
        assertEquals(25L * 1024L * 1024L, WorkspaceFilePreviewPolicy.QUICK_LOOK_MAX_BYTES)
        assertFalse(WorkspaceFilePreviewPolicy.exceedsPreviewLimit(null))
        assertFalse(WorkspaceFilePreviewPolicy.exceedsPreviewLimit(WorkspaceFilePreviewPolicy.QUICK_LOOK_MAX_BYTES))
        assertTrue(WorkspaceFilePreviewPolicy.exceedsPreviewLimit(WorkspaceFilePreviewPolicy.QUICK_LOOK_MAX_BYTES + 1))
    }

    @Test
    fun onlyLoadsRawBytesForRenderableBinaryPreviews() {
        assertTrue(WorkspaceFilePreviewPolicy.shouldLoadRawPreview("image.png"))
        assertFalse(WorkspaceFilePreviewPolicy.shouldLoadRawPreview("archive.zip"))
        assertTrue(WorkspaceFilePreviewPolicy.shouldLoadRawPreview("report.pdf"))
    }

    @Test
    fun resolvesMimeTypesForExport() {
        assertEquals("text/plain", WorkspaceFilePreviewPolicy.mimeType("README.md", isText = true))
        assertEquals("image/png", WorkspaceFilePreviewPolicy.mimeType("image.png"))
        assertEquals("application/pdf", WorkspaceFilePreviewPolicy.mimeType("report.pdf"))
        assertEquals("audio/mpeg", WorkspaceFilePreviewPolicy.mimeType("voice.mp3"))
        assertEquals("video/mp4", WorkspaceFilePreviewPolicy.mimeType("clip.mp4"))
        assertEquals(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            WorkspaceFilePreviewPolicy.mimeType("notes.docx"),
        )
        assertEquals("application/octet-stream", WorkspaceFilePreviewPolicy.mimeType("unknown.custom"))
    }

    @Test
    fun resolvesDisplayNameAndLineCount() {
        assertEquals("file.txt", WorkspaceFilePreviewPolicy.displayName("/tmp/workspace/file.txt"))
        assertEquals(" report.txt ", WorkspaceFilePreviewPolicy.displayName("/tmp/workspace/ report.txt "))
        assertEquals(" notes.md", WorkspaceFilePreviewPolicy.displayName("docs/ notes.md"))
        assertEquals("Hermex File", WorkspaceFilePreviewPolicy.displayName("  "))
        assertEquals(0, WorkspaceFilePreviewPolicy.lineCount(""))
        assertEquals(2, WorkspaceFilePreviewPolicy.lineCount("one\ntwo"))
        assertEquals(null, WorkspaceFilePreviewPolicy.lineCount(null))
    }

    @Test
    fun treatsEmptyTextContentAsAValidPreview() {
        assertTrue(shouldRenderWorkspaceTextPreview(""))
        assertTrue(shouldRenderWorkspaceTextPreview("content"))
        assertFalse(shouldRenderWorkspaceTextPreview(null))
        assertFalse(shouldRenderWorkspaceTextPreview("header\u0000binary"))
        assertFalse(shouldRenderWorkspaceTextPreview("\uFFFD".repeat(20)))
    }

    @Test
    fun fileBadgesAndKindLabelsReflectTheActualFileType() {
        assertEquals("DIR", WorkspaceFilePreviewPolicy.badgeLabel("/repo/src", isDirectory = true))
        assertEquals("JSON", WorkspaceFilePreviewPolicy.badgeLabel("settings.json"))
        assertEquals("IMG", WorkspaceFilePreviewPolicy.badgeLabel("photo.webp"))
        assertEquals("CODE", WorkspaceFilePreviewPolicy.badgeLabel("MainActivity.kt"))
        assertEquals("Audio", WorkspaceFilePreviewPolicy.kindLabel("voice.m4a"))
        assertEquals("Source code", WorkspaceFilePreviewPolicy.kindLabel("main.swift"))
    }

    @Test
    fun fileSizesUseReadableUnits() {
        assertEquals("999 bytes", fileSizeText(999))
        assertEquals("1.5 KB", fileSizeText(1_500))
        assertEquals("2.5 MB", fileSizeText(2_500_000))
    }
}
