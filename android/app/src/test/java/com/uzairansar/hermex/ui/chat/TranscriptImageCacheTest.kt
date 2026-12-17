package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.network.ApiError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.file.Files

/** Ported from iOS `TranscriptImageCacheTests.swift` (v2.5.0, #1829/#1830). */
class TranscriptImageCacheTest {
    private val payload = byteArrayOf(1, 2, 3, 4)

    @Test
    fun droppedConnectionIsTriedAgainAfterEachRetryDelayBeforeGivingUp() = runTest {
        val cache = TranscriptImageCache(retryDelaysMillis = listOf(1L, 1L), scope = this)
        var calls = 0

        val image = cache.image("dropped") {
            calls += 1
            throw ApiError.Network(IOException("network connection lost"))
        }

        assertEquals(3, calls)
        assertNull(image)
    }

    @Test
    fun busyServerThatAnswersOnARetryShowsThePicture() = runTest {
        val cache = TranscriptImageCache(retryDelaysMillis = listOf(1L, 1L), scope = this)
        var calls = 0

        val image = cache.image("row") {
            calls += 1
            if (calls < 2) throw ApiError.Http(503, null)
            payload
        }

        assertEquals(2, calls)
        assertArrayEquals(payload, image)
    }

    @Test
    fun finalRefusalIsNotTriedAgain() = runTest {
        val cache = TranscriptImageCache(retryDelaysMillis = listOf(1L, 1L), scope = this)
        var calls = 0

        val image = cache.image("gone") {
            calls += 1
            throw ApiError.Http(404, null)
        }

        assertEquals(1, calls)
        assertNull(image)
    }

    @Test
    fun loadThatReturnsNothingIsNotTriedAgain() = runTest {
        val cache = TranscriptImageCache(retryDelaysMillis = listOf(1L, 1L), scope = this)
        var calls = 0

        val image = cache.image("empty") {
            calls += 1
            null
        }

        assertEquals(1, calls)
        assertNull(image)
    }

    @Test
    fun loadWithoutRetriesAsksOnce() = runTest {
        val cache = TranscriptImageCache(retryDelaysMillis = listOf(1L, 1L), scope = this)
        var calls = 0

        val image = cache.image("poster", retries = false) {
            calls += 1
            throw ApiError.Http(503, null)
        }

        assertEquals(1, calls)
        assertNull(image)
    }

    @Test
    fun onlyNetworkFailuresAndServerErrorsCountAsTransient() {
        assertTrue(TranscriptImageCache.isTransientLoadFailure(ApiError.Network(IOException("lost"))))
        assertTrue(TranscriptImageCache.isTransientLoadFailure(ApiError.Http(500, null)))
        assertTrue(TranscriptImageCache.isTransientLoadFailure(ApiError.Http(503, null)))
        assertFalse(TranscriptImageCache.isTransientLoadFailure(ApiError.Unauthorized))
        assertFalse(TranscriptImageCache.isTransientLoadFailure(ApiError.Http(401, null)))
        assertFalse(TranscriptImageCache.isTransientLoadFailure(ApiError.Http(403, null)))
        assertFalse(TranscriptImageCache.isTransientLoadFailure(ApiError.Http(404, null)))
        assertFalse(TranscriptImageCache.isTransientLoadFailure(ApiError.InvalidResponse("bad")))
        assertFalse(TranscriptImageCache.isTransientLoadFailure(RuntimeException("bad")))
    }

    @Test
    fun inFlightLoadIsSharedByCallers() = runTest {
        val cache = TranscriptImageCache(scope = this)
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val load: suspend () -> ByteArray? = {
            calls += 1
            gate.await()
            payload
        }

        val first = async { cache.image("shared", load = load) }
        val second = async { cache.image("shared", load = load) }
        runCurrent()
        assertEquals(1, calls)
        gate.complete(Unit)

        assertArrayEquals(payload, first.await())
        assertArrayEquals(payload, second.await())
        assertEquals(1, calls)
        // Finished results are cached by key alone.
        assertArrayEquals(payload, cache.image("shared") { error("should not load") })
    }

    @Test
    fun newGenerationDoesNotJoinAnEarlierGenerationsLoad() = runTest {
        val cache = TranscriptImageCache(scope = this)
        var calls = 0
        val load: suspend () -> ByteArray? = {
            calls += 1
            payload
        }

        val first = async { cache.image("row", generation = 1, load = load) }
        val second = async { cache.image("row", generation = 2, load = load) }

        assertArrayEquals(payload, first.await())
        assertArrayEquals(payload, second.await())
        assertEquals(2, calls)
    }

    @Test
    fun cancellingOneWaiterKeepsALoadAnotherRowStillWaitsFor() = runTest {
        val cache = TranscriptImageCache(scope = this)
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val load: suspend () -> ByteArray? = {
            calls += 1
            gate.await()
            payload
        }

        val first = async { cache.image("shared", load = load) }
        val second = async { cache.image("shared", load = load) }
        runCurrent()
        first.cancelAndJoin()
        runCurrent()
        assertEquals(1, calls)
        gate.complete(Unit)

        assertArrayEquals(payload, second.await())
        assertEquals(1, calls)
    }

    @Test
    fun cancellingTheOnlyWaiterCancelsTheLoad() = runTest {
        val cache = TranscriptImageCache(scope = this)
        val gate = CompletableDeferred<Unit>()
        var cancelled = false
        val load: suspend () -> ByteArray? = {
            try {
                gate.await()
                payload
            } finally {
                cancelled = true
            }
        }

        val only = async { cache.image("shared", load = load) }
        runCurrent()
        only.cancelAndJoin()
        runCurrent()

        assertTrue(cancelled)
    }

    @Test
    fun onlyAHermesHostedImageWaitsForTheChatToAttach() {
        val remote = com.uzairansar.hermex.core.model.TranscriptMediaReference("https://example.com/cat.png")
        val hosted = com.uzairansar.hermex.core.model.TranscriptMediaReference("/tmp/hermes/cat.png")
        assertTrue(TranscriptMediaImageLoadPolicy.waitsForAttach(hosted, hasHermesLoader = true, attachKey = null))
        assertFalse(TranscriptMediaImageLoadPolicy.waitsForAttach(remote, hasHermesLoader = true, attachKey = null))
        assertFalse(TranscriptMediaImageLoadPolicy.waitsForAttach(hosted, hasHermesLoader = true, attachKey = 1))
        assertFalse(TranscriptMediaImageLoadPolicy.waitsForAttach(hosted, hasHermesLoader = false, attachKey = null))
    }

    @Test
    fun aFailedImageLoadsAgainWhenTheChatAttachesAndALoadedOneDoesNot() {
        val remote = com.uzairansar.hermex.core.model.TranscriptMediaReference("https://example.com/cat.png")
        val key = TranscriptMediaImageCacheKey("chat", remote)
        assertFalse(TranscriptMediaImageLoadPolicy.reusesLoadedImage(hasImage = false, loadedKey = null, key = key))
        assertTrue(TranscriptMediaImageLoadPolicy.reusesLoadedImage(hasImage = true, loadedKey = key, key = key))
        org.junit.Assert.assertNotEquals(
            TranscriptMediaImageLoadID(key, attach = null),
            TranscriptMediaImageLoadID(key, attach = 1),
        )
        org.junit.Assert.assertNotEquals(
            TranscriptMediaImageLoadID(key, attach = 1),
            TranscriptMediaImageLoadID(key, attach = 2),
        )
    }

    @Test
    fun scrollReachSeparatesVisibleNearbyAndFar() {
        assertEquals(ScrollReach.Visible, ScrollReach.of(100f, 200f, 0f, 1_000f))
        assertEquals(ScrollReach.Nearby, ScrollReach.of(2_900f, 3_000f, 0f, 1_000f))
        assertEquals(ScrollReach.Nearby, ScrollReach.of(-1_500f, -1_400f, 0f, 1_000f))
        assertEquals(ScrollReach.Far, ScrollReach.of(3_100f, 3_200f, 0f, 1_000f))
    }

    @Test
    fun loadsUntilFarAdmitsVisibleKeepsNearAndDropsFar() {
        assertEquals("a", LoadsUntilFarPolicy.admission(null, ScrollReach.Visible, "a"))
        assertEquals("a", LoadsUntilFarPolicy.admission("a", ScrollReach.Nearby, "a"))
        assertNull(LoadsUntilFarPolicy.admission("a", ScrollReach.Nearby, "b"))
        assertNull(LoadsUntilFarPolicy.admission("a", ScrollReach.Far, "a"))
        assertNull(LoadsUntilFarPolicy.admission(null, null, "a"))
    }

    @Test
    fun videoPosterKeyIsNamespacedUnderPoster() {
        val mediaKey = TranscriptMediaImageCacheKey("server|session", "https://example.com/clip.mp4").cacheKey
        assertEquals("poster|$mediaKey", TranscriptVideoPoster.cacheKey(mediaKey))
        assertEquals(25L * 1024L * 1024L, TranscriptVideoPoster.MAXIMUM_DOWNLOAD_BYTES)
        assertEquals(500_000L, TranscriptVideoPoster.FRAME_TIME_US)
    }

    @Test
    fun videoPosterUsesAHalfSecondFrameAndFallsBackToTheFirstFrame() = runTest {
        val directory = Files.createTempDirectory("hermex-poster-test").toFile()
        try {
            val requested = mutableListOf<Long>()
            val poster = TranscriptVideoPoster.posterData(
                fromVideoData = payload,
                fileExtension = "mp4",
                extractor = TranscriptVideoPoster.FrameExtractor { file, timeUs, _ ->
                    assertTrue(file.isFile)
                    requested += timeUs
                    if (timeUs == 500_000L) null else byteArrayOf(9, 8, 7)
                },
                temporaryDirectory = directory,
            )

            assertEquals(listOf(500_000L, 0L), requested)
            assertArrayEquals(byteArrayOf(9, 8, 7), poster)
            assertEquals(0, directory.listFiles()?.size ?: 0)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun videoPosterReturnsNullWhenNoFrameCanBeRead() = runTest {
        val directory = Files.createTempDirectory("hermex-poster-test").toFile()
        try {
            val poster = TranscriptVideoPoster.posterData(
                fromVideoData = payload,
                fileExtension = "mp4",
                extractor = TranscriptVideoPoster.FrameExtractor { _, _, _ -> null },
                temporaryDirectory = directory,
            )

            assertNull(poster)
        } finally {
            directory.deleteRecursively()
        }
    }
}
