package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.UploadResponse
import com.uzairansar.hermex.core.network.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The durable-copy half of iOS `1a9f409b` (#31): a staged attachment's copy is what a draft
 * restores from, so the store must never resolve a name it did not generate, must tell a gone
 * copy from an unreadable one, and must not collect a copy a record still references.
 */
class ComposerDraftAttachmentStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun store(): Pair<ComposerDraftAttachmentStore, File> {
        val directory = File(temporaryFolder.root, ComposerDraftAttachmentStore.DIRECTORY_NAME)
        return ComposerDraftAttachmentStore(directory) to directory
    }

    @Test
    fun aReadableCopyIsReadableAndAGoneOneIsMissing() {
        val (store, directory) = store()
        directory.mkdirs()
        val name = ComposerDraftAttachmentStore.generatedFileName("notes.txt")
        File(directory, name).writeText("hello copy")

        assertEquals(DraftAttachmentCopyState.Readable, store.read(name))
        assertEquals(DraftAttachmentCopyState.Missing, store.read(name.replace(".txt", "-gone.txt")))
    }

    @Test
    fun aNameThatCanNeverResolveIsMissingAndNeverEscapesTheDirectory() {
        val (store, directory) = store()
        directory.mkdirs()
        File(temporaryFolder.root, "outside.txt").writeText("must not be read")

        assertNull(store.file("../outside.txt"))
        assertNull(store.file("nested/outside.txt"))
        assertNull(store.file(".."))
        assertNull(store.file(""))
        assertNull(store.file(null))
        assertEquals(DraftAttachmentCopyState.Missing, store.read("../outside.txt"))
    }

    @Test
    fun adoptMovesTheBytesUnderAPlainGeneratedName() {
        val (store, directory) = store()
        val source = File(temporaryFolder.root, "cache-attachment.txt").apply { writeText("bytes") }

        val name = store.adopt(source, source.name)

        assertNotNull(name)
        assertTrue(ComposerDraftAttachmentStore.isPlainFileName(name))
        assertFalse(source.exists())
        assertEquals("bytes", File(directory, requireNotNull(name)).readText())
        assertEquals(DraftAttachmentCopyState.Readable, store.read(name))
    }

    @Test
    fun sweepDeletesOnlyUnreferencedCopiesOlderThanTheGraceWindow() {
        val (store, directory) = store()
        directory.mkdirs()
        val now = 1_700_000_000_000L
        val old = now - ComposerDraftAttachmentStore.ORPHAN_MAX_AGE_MILLIS - 1
        val referenced = File(directory, "uuid-referenced.txt").apply { writeText("keep") }
        val recentOrphan = File(directory, "uuid-recent.txt").apply { writeText("keep") }
        val staleOrphan = File(directory, "uuid-stale.txt").apply { writeText("drop") }
        listOf(referenced, recentOrphan, staleOrphan).forEach { it.setLastModified(old) }
        recentOrphan.setLastModified(now - 1_000)

        store.sweep(keeping = setOf(referenced.name), nowMillis = now)

        assertTrue(referenced.exists())
        assertTrue(recentOrphan.exists())
        assertFalse(staleOrphan.exists())
    }

    @Test
    fun aSendOrRemoveDropsTheCopyItReferenced() {
        val (store, directory) = store()
        val name = requireNotNull(store.adopt(File(temporaryFolder.root, "a.txt").apply { writeText("x") }, "a.txt"))

        store.delete(name)
        store.delete(name)

        assertFalse(File(directory, name).exists())
    }

    @Test
    fun theRecordKeyIsStableForOneStagedAttachment() {
        val upload = UploadResponse(filename = "a.txt", path = "/host/inbox/a.txt", mime = "text/plain", size = 5)
        val same = UploadResponse(filename = "a.txt", path = "/host/inbox/a.txt", mime = "text/plain", size = 5)
        val other = upload.copy(path = "/host/other-session/a.txt")

        assertEquals(DraftAttachmentRestorePolicy.attachmentKey(upload), DraftAttachmentRestorePolicy.attachmentKey(same))
        assertFalse(DraftAttachmentRestorePolicy.attachmentKey(upload) == DraftAttachmentRestorePolicy.attachmentKey(other))
    }

    @Test
    fun theBannerSaysWhichHalfOfTheRestoreFailed() {
        assertNull(DraftAttachmentRestorePolicy.notice(retriedCount = 0, droppedCount = 0))
        assertTrue(
            requireNotNull(DraftAttachmentRestorePolicy.notice(retriedCount = 2, droppedCount = 0))
                .contains("still saved in this draft"),
        )
        assertTrue(
            requireNotNull(DraftAttachmentRestorePolicy.notice(retriedCount = 0, droppedCount = 1))
                .contains("no longer available"),
        )
        assertTrue(
            requireNotNull(DraftAttachmentRestorePolicy.notice(retriedCount = 1, droppedCount = 1))
                .contains("Check this draft's attachments"),
        )
    }

    @Test
    fun aSavedDraftDocumentRoundTripsAndAPreFixOneStillLoads() {
        val record = PersistedDraftAttachment(
            upload = UploadResponse(filename = "a.txt", path = "/host/inbox/a.txt", mime = "text/plain", size = 5),
            fileName = "uuid-a.txt",
        )
        val encoded = HermesJson.encodeToString(
            PersistedChatPendingState(draft = "half a message", draftAttachments = listOf(record)),
        )
        val decoded = HermesJson.decodeFromString<PersistedChatPendingState>(encoded)
        assertEquals("half a message", decoded.draft)
        assertEquals(listOf(record), decoded.draftAttachments)

        // A document written before the fix carries the metadata-only list and no copies.
        val legacy = """{"draft":"old","pendingAttachments":[{"filename":"b.txt","path":"/host/inbox/b.txt"}]}"""
        val legacyDecoded = HermesJson.decodeFromString<PersistedChatPendingState>(legacy)
        assertEquals("old", legacyDecoded.draft)
        assertEquals("/host/inbox/b.txt", legacyDecoded.pendingAttachments.single().path)
        assertTrue(legacyDecoded.draftAttachments.isEmpty())
    }
}
