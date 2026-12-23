package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.TranscriptMediaReference
import com.uzairansar.hermex.core.network.HermesApiClient
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `HermesMediaFileTests` / `TranscriptMediaPreviewViewModel` behaviours (e70feb0a / #1942):
 * a host that cannot range falls back to downloading the whole original; closing the preview
 * cancels that download; a playback failure keeps the original for export under its attachment
 * name.
 */
class TranscriptMediaPreviewControllerTest {

    @Test
    fun playbackFailureKeepsTheFallbackFileForExportUnderItsAttachmentName() = runBlocking {
        val directory = Files.createTempDirectory("hermes-preview").toFile()
        val server = MockWebServer()
        try {
            server.start()
            // Range probe answers 200 (an SSH workspace): fall back to a whole-file download.
            server.enqueue(MockResponse.Builder().code(200).body("whole").build())
            server.enqueue(MockResponse.Builder().code(200).body("whole").build())
            val api = HermesApiClient(server.url("/"), OkHttpClient())
            val controller = controller(api, directory, name = "clip.mp4")

            controller.load()

            val source = controller.state.value.videoSource
            assertTrue("expected a local fallback file but was $source", source is TranscriptVideoSource.LocalFile)
            val played = (source as TranscriptVideoSource.LocalFile).file
            assertEquals("clip.mp4", played.name)
            assertEquals("whole", played.readText())

            controller.playbackFailed(RuntimeException("cannot decode"))

            assertNotNull(controller.state.value.errorMessage)
            assertTrue(controller.state.value.exportsOriginalFile)
            val exported = controller.originalVideo()
            assertEquals(played.absolutePath, exported.file.absolutePath)
            assertEquals("clip.mp4", exported.file.name)
            assertEquals("whole", exported.file.readText())

            controller.cleanupTemporaryFiles()
            assertFalse(played.exists())
        } finally {
            server.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun closingThePreviewCancelsTheDownloadOfAVideoTheHostCannotRange() = runBlocking {
        val directory = Files.createTempDirectory("hermes-preview-cancel").toFile()
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(MockResponse.Builder().code(200).body("whole").build())
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("whole")
                    .bodyDelay(5, TimeUnit.SECONDS)
                    .build(),
            )
            val api = HermesApiClient(server.url("/"), OkHttpClient())
            val controller = controller(api, directory, name = null)
            val loading = launch(Dispatchers.Default) {
                try {
                    controller.load()
                } catch (_: CancellationException) {
                    // Closing the preview ends the in-flight fallback transfer.
                }
            }
            withTimeout(5_000) {
                while (!controller.state.value.isTransferring) delay(10)
            }
            assertTrue(controller.state.value.isTransferring)

            controller.cleanupTemporaryFiles()
            loading.join()

            val state = controller.state.value
            assertFalse(state.isTransferring)
            assertNull(state.videoSource)
            assertNull(state.errorMessage)
            assertTrue(
                "temporary files were left behind: ${directory.listFiles()?.toList()}",
                directory.listFiles().orEmpty().isEmpty(),
            )
        } finally {
            server.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun aRangedHostStreamsWithoutDownloadingTheWholeFile() = runBlocking {
        val directory = Files.createTempDirectory("hermes-preview-stream").toFile()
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
            val api = HermesApiClient(server.url("/"), OkHttpClient())
            val controller = controller(api, directory, name = "clip.mp4")

            controller.load()

            val state = controller.state.value
            assertTrue(state.videoSource is TranscriptVideoSource.Streaming)
            assertEquals(36_899_035L, state.originalByteCount)
            assertTrue(state.exportsOriginalFile)
            // Only the probe was sent; no whole-file download happened for playback.
            assertEquals(1, server.requestCount)
        } finally {
            server.close()
            directory.deleteRecursively()
        }
    }

    private fun controller(
        api: HermesApiClient,
        directory: java.io.File,
        name: String?,
    ): TranscriptMediaPreviewController =
        TranscriptMediaPreviewController(
            reference = TranscriptMediaReference("/tmp/hermes/recording.mp4"),
            name = name,
            temporaryDirectory = directory,
            loadMediaData = { null },
            openMedia = { path -> api.mediaFile(path, "session-1") },
        )
}
