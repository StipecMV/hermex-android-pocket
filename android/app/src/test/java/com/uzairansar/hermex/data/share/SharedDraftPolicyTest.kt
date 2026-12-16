package com.uzairansar.hermex.data.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile

class SharedDraftPolicyTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun draftTextPreservesTrimmedSubjectAndBody() {
        assertEquals(
            "Shared subject\n\nShared body",
            SharedDraftPolicy.draftText("  Shared subject  ", "\nShared body\n"),
        )
        assertEquals(
            "Same text",
            SharedDraftPolicy.draftText("Same text", "Same text"),
        )
    }

    @Test
    fun reviewCommentAppendsAsItsOwnParagraphEndingInNewline() {
        val markdown = "Sources/App.swift L10-L11\n```diff\n+new()\n```"
        assertEquals(
            "$markdown\n",
            SharedDraftPolicy.appendingDraftText("", markdown),
        )
        assertEquals(
            "Can you tighten these up?\n\n$markdown\n",
            SharedDraftPolicy.appendingDraftText("Can you tighten these up?", markdown),
        )
        assertEquals(
            "Already ending in a newline\n\n$markdown\n",
            SharedDraftPolicy.appendingDraftText("Already ending in a newline\n", markdown),
        )
    }

    @Test
    fun attachmentSelectionRejectsEmptyOversizeAndCountOverflow() {
        val empty = temporaryFolder.newFile("empty")
        val oversized = temporaryFolder.newFile("oversized")
        RandomAccessFile(oversized, "rw").use { file ->
            file.setLength(SharedDraftPolicy.MAXIMUM_SHARED_ATTACHMENT_BYTES + 1)
        }
        val valid = (1..12).map { index ->
            val file = temporaryFolder.newFile("valid-$index").apply { writeBytes(byteArrayOf(1)) }
            SharedAttachment(uri = "content://valid/$index", cachedPath = file.absolutePath)
        }

        val selection = selectSharedAttachments(
            listOf(
                SharedAttachment(uri = "content://empty", cachedPath = empty.absolutePath),
                SharedAttachment(uri = "content://oversized", cachedPath = oversized.absolutePath),
            ) + valid,
        )

        assertEquals(valid.take(10), selection.accepted)
        assertEquals(4, selection.rejected.size)
        assertTrue(selection.rejected.containsAll(valid.takeLast(2)))
    }

    @Test
    fun cacheCopyAcceptsExactLimit() {
        val destination = File(temporaryFolder.root, "accepted")

        val byteCount = copyAcceptedSharedAttachment(
            input = ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)),
            destination = destination,
            maximumBytes = 4,
        )

        assertEquals(4L, byteCount)
        assertTrue(destination.isFile)
        assertEquals(listOf<Byte>(1, 2, 3, 4), destination.readBytes().toList())
    }

    @Test
    fun cacheCopyRejectsEmptyAndOversizeWithoutOrphans() {
        val emptyDestination = File(temporaryFolder.root, "empty-copy")
        val oversizedDestination = File(temporaryFolder.root, "oversized-copy")

        assertNull(
            copyAcceptedSharedAttachment(
                input = ByteArrayInputStream(byteArrayOf()),
                destination = emptyDestination,
                maximumBytes = 4,
            ),
        )
        assertNull(
            copyAcceptedSharedAttachment(
                input = ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5)),
                destination = oversizedDestination,
                maximumBytes = 4,
            ),
        )

        assertFalse(emptyDestination.exists())
        assertFalse(oversizedDestination.exists())
    }

    @Test
    fun rejectedCacheCleanupStaysInsideAppCacheDirectory() {
        val cacheDirectory = temporaryFolder.newFolder("cache")
        val cachedFile = File(cacheDirectory, "rejected").apply { writeBytes(byteArrayOf(1)) }
        val outsideFile = temporaryFolder.newFile("outside").apply { writeBytes(byteArrayOf(1)) }

        deleteSharedAttachmentCaches(
            attachments = listOf(
                SharedAttachment(uri = "content://cached", cachedPath = cachedFile.absolutePath),
                SharedAttachment(uri = "content://outside", cachedPath = outsideFile.absolutePath),
            ),
            cacheDirectory = cacheDirectory,
        )

        assertFalse(cachedFile.exists())
        assertTrue(outsideFile.exists())
    }

    /**
     * iOS 112ca1c6 rejects a shared item whose size the provider already reported as over
     * the limit without reading any of its bytes. A `content://` stream is never opened for
     * such an item, so nothing is copied and no partial cache file is left behind.
     */
    @Test
    fun declaredOversizeShareIsRejectedWithoutOpeningOrReadingItsStream() {
        val destination = File(temporaryFolder.root, "declared-oversized")
        var openedStreams = 0
        val source = SharedAttachmentSource(
            declaredByteCount = SharedDraftPolicy.MAXIMUM_SHARED_ATTACHMENT_BYTES + 1,
        ) {
            openedStreams += 1
            ByteArrayInputStream(byteArrayOf(1))
        }

        assertNull(copyAcceptedSharedAttachment(source = source, destination = destination))
        assertEquals(0, openedStreams)
        assertFalse(destination.exists())
    }

    @Test
    fun declaredEmptyShareIsRejectedWithoutOpeningItsStream() {
        val destination = File(temporaryFolder.root, "declared-empty")
        var openedStreams = 0
        val source = SharedAttachmentSource(declaredByteCount = 0L) {
            openedStreams += 1
            ByteArrayInputStream(byteArrayOf())
        }

        assertNull(copyAcceptedSharedAttachment(source = source, destination = destination))
        assertEquals(0, openedStreams)
        assertFalse(destination.exists())
    }

    @Test
    fun acceptedShareIsStreamedInBoundedChunksInsteadOfOneRead() {
        val destination = File(temporaryFolder.root, "streamed")
        val totalBytes = 4 * 1_024 * 1_024
        val requestedChunkSizes = mutableListOf<Int>()
        val source = SharedAttachmentSource(declaredByteCount = null) {
            object : InputStream() {
                private var remaining = totalBytes

                override fun read(): Int = if (remaining-- > 0) 9 else -1

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    requestedChunkSizes += length
                    if (remaining <= 0) return -1
                    val count = minOf(length, remaining)
                    buffer.fill(9.toByte(), offset, offset + count)
                    remaining -= count
                    return count
                }
            }
        }

        assertEquals(
            totalBytes.toLong(),
            copyAcceptedSharedAttachment(source = source, destination = destination),
        )
        assertEquals(totalBytes.toLong(), destination.length())
        assertTrue(requestedChunkSizes.size > 1)
        assertTrue(
            "each read must be bounded by the copy buffer, saw $requestedChunkSizes",
            requestedChunkSizes.all { it <= SHARED_ATTACHMENT_COPY_BUFFER_BYTES },
        )
        assertEquals(9, destination.inputStream().use { it.read() })
    }

    @Test
    fun undeclaredOversizeShareIsCutOffMidStreamAndLeavesNoPartialFile() {
        val destination = File(temporaryFolder.root, "undeclared-oversized")
        val maximumBytes = 8L
        val source = SharedAttachmentSource(declaredByteCount = null) {
            object : InputStream() {
                private var remaining = 64

                override fun read(): Int = if (remaining-- > 0) 5 else -1

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (remaining <= 0) return -1
                    val count = minOf(length, remaining, 4)
                    buffer.fill(5.toByte(), offset, offset + count)
                    remaining -= count
                    return count
                }
            }
        }

        assertNull(
            copyAcceptedSharedAttachment(
                source = source,
                destination = destination,
                maximumBytes = maximumBytes,
            ),
        )
        assertFalse(destination.exists())
    }
}
