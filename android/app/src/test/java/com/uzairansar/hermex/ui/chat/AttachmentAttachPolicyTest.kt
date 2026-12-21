package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.UploadResponse
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Issue #5: `file.attach` carries exactly `path` and `mime` — the host refuses any other key
 * with error 4001 — and a failed upload or a refused attach becomes a composer error without
 * touching the draft.
 */
class AttachmentAttachPolicyTest {

    private val stored = UploadResponse(
        filename = "report.pdf",
        path = "/home/agent/.hermes/uploads/report.pdf",
        mime = "application/pdf",
        size = 42,
        isImage = false,
    )

    @Test
    fun methodIsFileAttach() {
        assertEquals("file.attach", AttachmentAttachPolicy.METHOD)
    }

    @Test
    fun paramsCarryExactlyPathAndMime() {
        val params = AttachmentAttachPolicy.params(stored) ?: error("expected params")

        assertEquals(AttachmentAttachPolicy.KEYS, params.keys)
        assertEquals(setOf("path", "mime"), params.keys)
        assertEquals("/home/agent/.hermes/uploads/report.pdf", params.getValue("path").jsonPrimitive.content)
        assertEquals("application/pdf", params.getValue("mime").jsonPrimitive.content)
        // The keys the host refuses (4001): the upload's own metadata must not leak into the call.
        for (rejected in listOf("filename", "size", "is_image", "session_id", "name", "data_url")) {
            assertFalse("file.attach must not send '$rejected'", params.containsKey(rejected))
        }
        assertEquals(2, params.size)
    }

    @Test
    fun paramsFallBackToOctetStreamWhenTheUploadNamesNoType() {
        val params = AttachmentAttachPolicy.params(stored.copy(mime = null)) ?: error("expected params")

        assertEquals("application/octet-stream", params.getValue("mime").jsonPrimitive.content)
    }

    @Test
    fun aRelativeOrMissingPathIsNotAttachable() {
        assertNull(AttachmentAttachPolicy.params(stored.copy(path = "report.pdf")))
        assertNull(AttachmentAttachPolicy.params(stored.copy(path = null)))
        assertNull(AttachmentAttachPolicy.params(stored.copy(path = "/tmp/report\n.pdf")))
        assertTrue(AttachmentAttachPolicy.isHostAbsolute("/tmp/report.pdf"))
        assertTrue(AttachmentAttachPolicy.isHostAbsolute("C:\\Users\\me\\report.pdf"))
        assertFalse(AttachmentAttachPolicy.isHostAbsolute("\\\\share\\report.pdf"))
    }

    @Test
    fun uploadThenAttachSendsTheStoredPathAndMimeOnly() = runTest {
        var attached: JsonObject? = null
        val uploader = HostAttachmentUploader(
            upload = { _, _ -> stored },
            attach = { params ->
                attached = params
                null
            },
        )

        val result = uploader.uploadAndAttach(File("/cache/report.pdf"), "application/pdf")

        assertTrue(result is HostAttachmentResult.Attached)
        assertEquals(stored, (result as HostAttachmentResult.Attached).upload)
        assertEquals(AttachmentAttachPolicy.params(stored), attached)
        assertEquals(setOf("path", "mime"), attached!!.keys)
    }

    @Test
    fun aFailedUploadNeverCallsAttachAndLeavesAComposerError() = runTest {
        var attachCalls = 0
        val uploader = HostAttachmentUploader(
            upload = { _, _ -> throw IllegalStateException("network down") },
            attach = { attachCalls += 1; null },
        )

        val result = uploader.uploadAndAttach(File("/cache/report.pdf"), null)

        assertEquals(HostAttachmentResult.Failed(HostAttachmentFailure.UploadFailed), result)
        assertEquals(0, attachCalls)
        assertTrue(AttachmentAttachPolicy.errorMessage(HostAttachmentFailure.UploadFailed).isNotBlank())
    }

    @Test
    fun aRefusedAttachSurfacesTheHosts4001AndKeepsTheDraft() = runTest {
        var attached: JsonObject? = null
        val uploader = HostAttachmentUploader(
            upload = { _, _ -> stored },
            attach = { params ->
                attached = params
                HostAttachmentFailure.Refused(code = AttachmentAttachPolicy.REFUSED_CODE, message = "unexpected key")
            },
        )

        val result = uploader.uploadAndAttach(File("/cache/report.pdf"), "application/pdf")
        val failure = (result as HostAttachmentResult.Failed).failure

        assertEquals(4001, ((failure as HostAttachmentFailure.Refused).code))
        assertEquals(setOf("path", "mime"), attached!!.keys)
        val failed = ChatUiState(draft = "keep this typed text").afterAttachmentAttachFailure(
            failure = failure,
            uploadsInFlight = 0,
            pendingLocalUploadCount = 1,
        )
        assertEquals("keep this typed text", failed.draft)
        assertTrue(failed.error!!.contains("4001"))
    }

    @Test
    fun anUploadReplyWithoutAHostPathIsUnreadableAttachNeverSent() = runTest {
        var attachCalls = 0
        val uploader = HostAttachmentUploader(
            upload = { _, _ -> stored.copy(path = "report.pdf") },
            attach = { attachCalls += 1; null },
        )

        val result = uploader.uploadAndAttach(File("/cache/report.pdf"), null)

        assertEquals(HostAttachmentResult.Failed(HostAttachmentFailure.Unreadable), result)
        assertEquals(0, attachCalls)
    }

    @Test
    fun photoDetectionUsesTheMimeTypeOrTheFileName() {
        assertTrue(AttachmentAttachPolicy.isImage("image/jpeg", "photo.jpg"))
        assertTrue(AttachmentAttachPolicy.isImage(null, "photo.HEIC"))
        assertTrue(AttachmentAttachPolicy.isImage("application/octet-stream", "scan.png"))
        assertFalse(AttachmentAttachPolicy.isImage("application/pdf", "report.pdf"))
        assertFalse(AttachmentAttachPolicy.isImage(null, "notes.txt"))
        assertFalse(AttachmentAttachPolicy.isImage(null, null))
    }

    @Test
    fun aWebappPhotoStagesThroughHostImageUploadWithoutLegacyUploadOrAttach() = runTest {
        var uploadCalls = 0
        var attachCalls = 0
        var imageCalls = 0
        val native = stored.copy(
            filename = "photo.jpg",
            path = "/home/u/.hermes/cache/documents/native-inputs/photo.jpg",
            mime = "image/jpeg",
            isImage = true,
        )
        val uploader = HostAttachmentUploader(
            upload = { _, _ -> uploadCalls += 1; throw IllegalStateException("/api/upload 404") },
            attach = { attachCalls += 1; null },
            uploadImage = { _, _ -> imageCalls += 1; native },
            preferImageUpload = true,
        )

        val result = uploader.uploadAndAttach(File("/cache/photo.jpg"), "image/jpeg")

        assertEquals(HostAttachmentResult.Attached(native), result)
        assertEquals(0, uploadCalls)
        assertEquals(0, attachCalls)
        assertEquals(1, imageCalls)
    }

    @Test
    fun aFailedLegacyUploadFallsBackToHostImageUploadForPhotos() = runTest {
        var attachCalls = 0
        val native = stored.copy(
            filename = "photo.jpg",
            path = "/home/u/.hermes/cache/documents/native-inputs/photo.jpg",
            mime = "image/jpeg",
            isImage = true,
        )
        val uploader = HostAttachmentUploader(
            upload = { _, _ -> throw IllegalStateException("/api/upload 404") },
            attach = { attachCalls += 1; null },
            uploadImage = { _, _ -> native },
        )

        val result = uploader.uploadAndAttach(File("/cache/photo.jpg"), "image/jpeg")

        assertEquals(HostAttachmentResult.Attached(native), result)
        assertEquals(0, attachCalls)
    }

    @Test
    fun aFailedLegacyUploadStillFailsADocumentWithoutTryingTheImageRoute() = runTest {
        var imageCalls = 0
        val uploader = HostAttachmentUploader(
            upload = { _, _ -> throw IllegalStateException("/api/upload 404") },
            attach = { null },
            uploadImage = { _, _ -> imageCalls += 1; stored },
        )

        val result = uploader.uploadAndAttach(File("/cache/report.pdf"), "application/pdf")

        assertEquals(HostAttachmentResult.Failed(HostAttachmentFailure.UploadFailed), result)
        assertEquals(0, imageCalls)
    }

    @Test
    fun aHostImageReplyWithoutAHostPathIsUnreadable() = runTest {
        val uploader = HostAttachmentUploader(
            upload = { _, _ -> throw IllegalStateException("/api/upload 404") },
            attach = { null },
            uploadImage = { _, _ -> stored.copy(path = "relative/photo.jpg", isImage = true) },
            preferImageUpload = true,
        )

        val result = uploader.uploadAndAttach(File("/cache/photo.jpg"), "image/jpeg")

        assertEquals(HostAttachmentResult.Failed(HostAttachmentFailure.Unreadable), result)
    }
}
