package com.uzairansar.hermex.core.network

import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `HermesMediaFileTests` and `HermesByteRange` (e70feb0a / #1942), ported to the Android
 * HTTP stack. A Hermes video's playback probes and reads HTTP ranges through the signed-in
 * client; its original streams to a temporary file under the attachment's name.
 */
class HermesMediaFileTest {

    @Test
    fun contentRangeMustStartAtTheOffsetAndCoverTheRequest() {
        assertEquals(36_899_035L, HermesByteRange.total("bytes 100-199/36899035", start = 100, length = 100))
        assertEquals(
            36_899_035L,
            HermesByteRange.total("bytes 36000000-36899034/36899035", start = 36_000_000, length = null),
        )
        assertEquals(1L, HermesByteRange.total("bytes 0-0/1", start = 0, length = 2))

        assertTrue(runCatching { HermesByteRange.total("bytes 0-99/36899035", 100, 100) }.isFailure)
        assertTrue(runCatching { HermesByteRange.total("bytes 100-149/36899035", 100, 100) }.isFailure)
        assertTrue(runCatching { HermesByteRange.total("bytes 100-36899000/36899035", 100, null) }.isFailure)
        assertTrue(runCatching { HermesByteRange.total(null, 0, 2) }.isFailure)
    }

    @Test
    fun servesRangesTrueOn206AndFalseOn200() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(206)
                    .addHeader("Content-Range", "bytes 0-1/36899035")
                    .body("ab")
                    .build(),
            )
            server.enqueue(MockResponse.Builder().code(200).body("whole").build())
            val api = HermesApiClient(server.url("/"), OkHttpClient())

            val ranged = api.mediaFile("/tmp/video.mp4", "session-1")
            assertTrue(ranged.servesRanges())
            assertEquals(36_899_035L, ranged.totalBytes)
            val probe = server.takeRequest()
            assertEquals("bytes=0-1", probe.headers["Range"])
            assertEquals("/api/media", probe.url.encodedPath)
            assertEquals("session-1", probe.url.queryParameter("session_id"))
            assertEquals("/tmp/video.mp4", probe.url.queryParameter("path"))

            val whole = api.mediaFile("/tmp/video.mp4", "session-1")
            assertFalse(whole.servesRanges())
            assertEquals("GET", server.takeRequest().method)
        } finally {
            server.close()
        }
    }

    @Test
    fun aHermesHostReadsFsDownloadUnderItsProfileAndSession() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(206)
                    .addHeader("Content-Range", "bytes 0-1/100")
                    .body("ab")
                    .build(),
            )
            val api = HermesApiClient(
                baseUrl = server.url("/"),
                client = OkHttpClient(),
                customHeaders = { listOf(CustomHeader("X-Host-Test", "1")) },
                isHermesHost = { true },
            )

            val media = api.mediaFile("/tmp/recording.mp4", "session-1", "research")
            assertTrue(media.servesRanges())
            val request = server.takeRequest()
            assertEquals("/api/fs/download", request.url.encodedPath)
            assertEquals("/tmp/recording.mp4", request.url.queryParameter("path"))
            assertEquals("research", request.url.queryParameter("profile"))
            assertEquals("session-1", request.url.queryParameter("session_id"))
            assertEquals("bytes=0-1", request.headers["Range"])
            assertEquals("1", request.headers["X-Host-Test"])
        } finally {
            server.close()
        }
    }

    @Test
    fun downloadStreamsToATemporaryFileUnderTheAttachmentName() = runBlocking {
        val directory = Files.createTempDirectory("hermes-media-test").toFile()
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(MockResponse.Builder().code(200).body("0123456789").build())
            val api = HermesApiClient(server.url("/"), OkHttpClient())
            val media = api.mediaFile("/tmp/video.mp4", "session-1")
            val progress = Collections.synchronizedList(mutableListOf<Double>())

            val temporary = media.download("clip.mp4", directory) { fraction -> progress += fraction }
            try {
                assertEquals("clip.mp4", temporary.file.name)
                assertEquals("0123456789", temporary.file.readText())
                assertTrue(progress.isNotEmpty())
                assertEquals(1.0, progress.last(), 0.001)
                assertEquals("GET", server.takeRequest().method)
            } finally {
                temporary.delete()
            }
        } finally {
            server.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun downloadCancelledBeforeItStartsStillEnds() = runBlocking {
        val directory = Files.createTempDirectory("hermes-media-cancel").toFile()
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("whole")
                    .bodyDelay(5, TimeUnit.SECONDS)
                    .build(),
            )
            val api = HermesApiClient(server.url("/"), OkHttpClient())
            val request = api.mediaDownloadRequest("session-1", "/tmp/video.mp4")
            var succeeded = false
            var error: Throwable? = null
            val job = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                try {
                    HermesFileDownload.file(
                        api = api,
                        request = request,
                        directory = directory,
                        name = "clip.mp4",
                    )
                    succeeded = true
                } catch (failure: Throwable) {
                    error = failure
                }
            }
            job.cancel()
            job.join()

            assertFalse("A cancelled download must not finish", succeeded)
            assertNotNull(error)
            assertTrue("expected cancellation but was $error", error is CancellationException)
        } finally {
            server.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun aRangeReadReturnsTheRequestedBytes() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(206)
                    .addHeader("Content-Range", "bytes 5-9/10")
                    .body("56789")
                    .build(),
            )
            val api = HermesApiClient(server.url("/"), OkHttpClient())
            val media = api.mediaFile("/tmp/video.mp4", "session-1")
            val buffer = ByteArray(8)

            val count = media.readRange(position = 5, buffer = buffer, offset = 0, size = 5)

            assertEquals(5, count)
            assertEquals("56789", buffer.copyOfRange(0, count).decodeToString())
            assertEquals("bytes=5-9", server.takeRequest().headers["Range"])
        } finally {
            server.close()
        }
    }
}
