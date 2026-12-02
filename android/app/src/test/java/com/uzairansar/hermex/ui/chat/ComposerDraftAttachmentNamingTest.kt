package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import com.uzairansar.hermex.core.model.UploadResponse

/**
 * The naming and file-shape rules of the draft attachment store (#31).
 *
 * `ComposerDraftAttachmentStoreTest` covers adopt/read/sweep on the happy paths. These pin the
 * two properties a corrupted or hostile draft document relies on: a generated name is always
 * a plain file name inside the store, and a name that did not come from the store can never
 * resolve to anything.
 */
class ComposerDraftAttachmentNamingTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun store(): Pair<ComposerDraftAttachmentStore, File> {
        val directory = File(temporaryFolder.root, ComposerDraftAttachmentStore.DIRECTORY_NAME)
        return ComposerDraftAttachmentStore(directory) to directory
    }

    @Test
    fun aSuggestedPathKeepsOnlyItsLastComponent() {
        assertTrue(
            ComposerDraftAttachmentStore.generatedFileName("/data/user/0/cache/photo.jpg")
                .endsWith("-photo.jpg"),
        )
        assertTrue(
            ComposerDraftAttachmentStore.generatedFileName("C:\\Users\\me\\report.pdf")
                .endsWith("-report.pdf"),
        )
        assertTrue(
            ComposerDraftAttachmentStore.generatedFileName("  spaced notes.txt  ")
                .endsWith("-spaced notes.txt"),
        )
    }

    @Test
    fun aNameTheStoreCannotUseDegradesToAPlainDefault() {
        listOf(null, "", "   ", ".", "..", "/", "\\", "bad\u0000name").forEach { suggested ->
            val name = ComposerDraftAttachmentStore.generatedFileName(suggested)
            assertTrue("$suggested -> $name", name.endsWith("-attachment"))
            assertTrue("$suggested -> $name", ComposerDraftAttachmentStore.isPlainFileName(name))
        }
    }

    @Test
    fun twoAdoptionsOfTheSameFileNameNeverCollide() {
        val (store, directory) = store()
        directory.mkdirs()
        val first = requireNotNull(
            store.adopt(File(temporaryFolder.root, "one.txt").apply { writeText("one") }, "same.txt"),
        )
        val second = requireNotNull(
            store.adopt(File(temporaryFolder.root, "two.txt").apply { writeText("two") }, "same.txt"),
        )

        assertNotEquals(first, second)
        assertTrue(first.endsWith("-same.txt"))
        assertTrue(second.endsWith("-same.txt"))
        assertEquals("one", File(directory, first).readText())
        assertEquals("two", File(directory, second).readText())
    }

    @Test
    fun onlyUnpaddedPlainNamesAreAccepted() {
        assertTrue(ComposerDraftAttachmentStore.isPlainFileName("uuid-notes.txt"))
        assertFalse("leading space", ComposerDraftAttachmentStore.isPlainFileName(" uuid-notes.txt"))
        assertFalse("trailing space", ComposerDraftAttachmentStore.isPlainFileName("uuid-notes.txt "))
        assertFalse("empty", ComposerDraftAttachmentStore.isPlainFileName(""))
        assertFalse("blank", ComposerDraftAttachmentStore.isPlainFileName("   "))
        assertFalse("dot", ComposerDraftAttachmentStore.isPlainFileName("."))
        assertFalse("dot-dot", ComposerDraftAttachmentStore.isPlainFileName(".."))
        assertFalse("slash", ComposerDraftAttachmentStore.isPlainFileName("dir/notes.txt"))
        assertFalse("backslash", ComposerDraftAttachmentStore.isPlainFileName("dir\\notes.txt"))
        assertFalse("nul", ComposerDraftAttachmentStore.isPlainFileName("notes\u0000.txt"))
        assertFalse("null", ComposerDraftAttachmentStore.isPlainFileName(null))
    }

    @Test
    fun aPaddedNameCanNeverEscapeTheStoreButIsResolvedTrimmed() {
        val (store, directory) = store()
        directory.mkdirs()
        File(directory, "uuid-notes.txt").writeText("bytes")

        // Traversal and separators are still rejected; whitespace around a plain name is
        // trimmed by `file()`, so the store's predicate and its resolver disagree here.
        assertNull(store.file("../notes.txt"))
        assertEquals(DraftAttachmentCopyState.Missing, store.read("../notes.txt"))
        assertEquals(DraftAttachmentCopyState.Readable, store.read("uuid-notes.txt"))
        assertEquals(DraftAttachmentCopyState.Readable, store.read(" uuid-notes.txt"))
    }

    @Test
    fun aDirectoryIsNeverAdoptedOrReadAsACopy() {
        val (store, directory) = store()
        val source = File(temporaryFolder.root, "staged-directory").apply { mkdirs() }

        assertNull(store.adopt(source, "staged-directory"))

        directory.mkdirs()
        File(directory, "uuid-directory").mkdirs()
        assertEquals(DraftAttachmentCopyState.Missing, store.read("uuid-directory"))
    }

    @Test
    fun theSweepLeavesDirectoriesAlone() {
        val (store, directory) = store()
        directory.mkdirs()
        val now = 1_700_000_000_000L
        val stale = now - ComposerDraftAttachmentStore.ORPHAN_MAX_AGE_MILLIS - 1
        val subdirectory = File(directory, "nested").apply { mkdirs() }
        subdirectory.setLastModified(stale)
        val staleOrphan = File(directory, "uuid-stale.txt").apply { writeText("drop") }
        staleOrphan.setLastModified(stale)

        store.sweep(keeping = emptySet(), nowMillis = now)

        assertTrue("a directory is not an orphan copy", subdirectory.isDirectory)
        assertFalse(staleOrphan.exists())
    }

    @Test
    fun aCopyInsideItsGraceWindowSurvivesEvenWhenUnreferenced() {
        val (store, directory) = store()
        directory.mkdirs()
        val now = 1_700_000_000_000L
        val justInside = File(directory, "uuid-inside.txt").apply { writeText("keep") }
        justInside.setLastModified(now - ComposerDraftAttachmentStore.ORPHAN_MAX_AGE_MILLIS + 1)

        store.sweep(keeping = emptySet(), nowMillis = now)

        assertTrue(justInside.exists())
    }

    @Test
    fun aRecordKeyDistinguishesAttachmentsThatDifferOnlyInSize() {
        val small = UploadResponse(filename = "notes.txt", path = "/host/session-inbox/notes.txt", mime = "text/plain", size = 1024L)
        val large = small.copy(size = 2048L)

        assertNotEquals(
            DraftAttachmentRestorePolicy.attachmentKey(small),
            DraftAttachmentRestorePolicy.attachmentKey(large),
        )
    }

    @Test
    fun aRestoredNoticeIsSilentWhenNothingFailed() {
        assertNull(DraftAttachmentRestorePolicy.notice(retriedCount = 0, droppedCount = 0))
        // One number per sentence: the copy never needs a plural rule to read correctly.
        assertEquals(
            "Couldn't restore 1 saved attachment(s) yet. They're still saved in this draft.",
            DraftAttachmentRestorePolicy.notice(retriedCount = 1, droppedCount = 0),
        )
        assertEquals(
            "1 saved attachment(s) are no longer available and were removed from this draft.",
            DraftAttachmentRestorePolicy.notice(retriedCount = 0, droppedCount = 1),
        )
    }
}
