package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Issue #545: the desktop gateway Webapp (hermes-agent 1.0.6) serves `/api/chat/image-upload`
 * but not the legacy webui `POST /api/upload`. Picking a photo there must stage it through the
 * host image route (iOS `BotAttachmentUpload.image`), not drop it on a 404, and the send must
 * name the stored path in `prompt.submit`'s `attachments`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopWebappPhotoAttachTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun aWebappPhotoAttachesThroughHostImageUploadAndSendsInPromptAttachments() = runTest {
        val legacyUploads = CopyOnWriteArrayList<RecordedRequest>()
        val imageUploads = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/upload" -> {
                        legacyUploads += request
                        MockResponse.Builder().code(404).body("Not Found").build()
                    }
                    "/api/chat/image-upload" -> {
                        imageUploads += request
                        json("""{"ok":true,"path":"$NATIVE_PATH","mime_type":"image/jpeg"}""")
                    }
                    "/api/session" -> json(
                        """{"session":{"session_id":"session-1","title":"Chat","profile":"default","messages":[]}}""",
                    )
                    "/api/models" -> json("""{"models":[]}""")
                    "/api/profiles" -> json("""{"profiles":[]}""")
                    "/api/workspaces" -> json("""{"workspaces":[]}""")
                    "/api/reasoning" -> json("""{"supported_efforts":[]}""")
                    "/api/commands" -> json("""{"commands":[]}""")
                    "/api/skills" -> json("""{"skills":[]}""")
                    "/api/session/yolo" -> json("""{"yolo_enabled":false}""")
                    else -> json("{}")
                }
            }
            server.start()

            val directory = File(temporaryFolder.root, ComposerDraftAttachmentStore.DIRECTORY_NAME).apply { mkdirs() }
            val transport = FakeChatHostTransport()
            transport.answer = { method, id ->
                when (method) {
                    HermesMethod.SessionResume -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("session_id", "session-1")
                            put("subscription_id", "sub-1")
                            put("running", false)
                            put("revision", 1)
                            put("execution_generation", 1)
                            put("messages", JsonArray(emptyList()))
                            put("pending", JsonArray(emptyList()))
                        },
                    )
                    HermesMethod.PromptSubmit -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("admission_id", "a1")
                            put("status", "started")
                        },
                    )
                    else -> null
                }
            }
            val repository = ChatRepository(
                client = HermesApiClient(server.url("/"), OkHttpClient()),
                cacheDao = RecordingCacheDao(),
                cacheOwnership = ServerCacheOwnership(),
                sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
                hostTransport = transport,
                hostSocketsEnabled = true,
                hostSessionScope = backgroundScope,
                isHermesWebapp = true,
            )
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = repository,
                pendingStateStore = InMemoryPendingStateStore(),
                draftAttachmentStore = ComposerDraftAttachmentStore(directory),
            ).also { mainDispatcherRule.trackViewModel(it) }

            viewModel.load()
            awaitUntil { viewModel.state.value.sessionProfile == "default" }
            viewModel.loadComposerConfig()
            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.isHostSessionCanonical }

            val photo = File(temporaryFolder.root, "photo.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            viewModel.attachCapturedPhoto(photo)
            awaitUntil {
                val state = viewModel.state.value
                state.pendingAttachments.any { it.path == NATIVE_PATH && it.isImage == true } &&
                    state.pendingLocalUploadCount == 0
            }

            assertTrue("the Webapp never serves the legacy webui upload route", legacyUploads.isEmpty())
            assertEquals(1, imageUploads.size)
            assertEquals("/api/chat/image-upload", imageUploads.single().url.encodedPath)
            assertEquals("default", imageUploads.single().url.queryParameter("profile"))
            assertTrue(imageUploads.single().body?.utf8().orEmpty().contains("\"data_url\":\"data:image/jpeg;base64,"))

            viewModel.updateDraft("What is this?")
            viewModel.send()
            awaitUntil { transport.sentOf(HermesMethod.PromptSubmit) != null }

            val submit = transport.sentOf(HermesMethod.PromptSubmit)!!
            assertEquals("What is this?", submit.params["text"]?.jsonPrimitive?.content)
            assertEquals(
                """[{"path":"$NATIVE_PATH","mime":"image/jpeg"}]""",
                submit.params["attachments"].toString(),
            )
            assertNotNull(submit.params["submission_id"])
        } finally {
            server.close()
        }
    }

    @Test
    fun aPhotoStillFallsBackToHostImageUploadWhenTheHostKindWasNotRecorded() = runTest {
        val legacyUploads = CopyOnWriteArrayList<RecordedRequest>()
        val imageUploads = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/upload" -> {
                        legacyUploads += request
                        MockResponse.Builder().code(404).body("Not Found").build()
                    }
                    "/api/chat/image-upload" -> {
                        imageUploads += request
                        json("""{"ok":true,"path":"$NATIVE_PATH","mime_type":"image/jpeg"}""")
                    }
                    "/api/session" -> json(
                        """{"session":{"session_id":"session-1","title":"Chat","profile":"default","messages":[]}}""",
                    )
                    "/api/models" -> json("""{"models":[]}""")
                    "/api/profiles" -> json("""{"profiles":[]}""")
                    "/api/workspaces" -> json("""{"workspaces":[]}""")
                    "/api/reasoning" -> json("""{"supported_efforts":[]}""")
                    "/api/commands" -> json("""{"commands":[]}""")
                    "/api/skills" -> json("""{"skills":[]}""")
                    "/api/session/yolo" -> json("""{"yolo_enabled":false}""")
                    else -> json("{}")
                }
            }
            server.start()

            val directory = File(temporaryFolder.root, ComposerDraftAttachmentStore.DIRECTORY_NAME).apply { mkdirs() }
            val transport = FakeChatHostTransport()
            transport.answer = { method, id ->
                if (method == HermesMethod.SessionResume) {
                    HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("session_id", "session-1")
                            put("subscription_id", "sub-1")
                            put("running", false)
                            put("revision", 1)
                            put("execution_generation", 1)
                            put("messages", JsonArray(emptyList()))
                            put("pending", JsonArray(emptyList()))
                        },
                    )
                } else {
                    null
                }
            }
            val repository = ChatRepository(
                client = HermesApiClient(server.url("/"), OkHttpClient()),
                cacheDao = RecordingCacheDao(),
                cacheOwnership = ServerCacheOwnership(),
                sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
                hostTransport = transport,
                hostSocketsEnabled = true,
                hostSessionScope = backgroundScope,
                isHermesWebapp = false,
            )
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = repository,
                pendingStateStore = InMemoryPendingStateStore(),
                draftAttachmentStore = ComposerDraftAttachmentStore(directory),
            ).also { mainDispatcherRule.trackViewModel(it) }

            viewModel.load()
            awaitUntil { viewModel.state.value.sessionProfile == "default" }
            viewModel.loadComposerConfig()
            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.isHostSessionCanonical }

            val photo = File(temporaryFolder.root, "photo.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            viewModel.attachCapturedPhoto(photo)
            awaitUntil {
                val state = viewModel.state.value
                state.pendingAttachments.any { it.path == NATIVE_PATH && it.isImage == true } &&
                    state.pendingLocalUploadCount == 0
            }

            assertEquals(1, legacyUploads.size)
            assertEquals(1, imageUploads.size)
            assertEquals("/api/chat/image-upload", imageUploads.single().url.encodedPath)
            assertEquals("default", imageUploads.single().url.queryParameter("profile"))
        } finally {
            server.close()
        }
    }

    private fun awaitUntil(condition: () -> Boolean) {
        val scheduler = mainDispatcherRule.dispatcher.scheduler
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) {
            scheduler.runCurrent()
            Thread.sleep(5)
        }
        scheduler.runCurrent()
        assertTrue("the awaited state did not arrive", condition())
    }

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .setHeader("Content-Type", "application/json")
        .body(body)
        .build()

    private class InMemoryPendingStateStore(
        @Volatile var state: PersistedChatPendingState = PersistedChatPendingState(),
    ) : ChatPendingStatePersisting {
        override fun load(): PersistedChatPendingState = state

        override fun save(state: PersistedChatPendingState, durable: Boolean) {
            this.state = state
        }

        override fun clear() {
            state = PersistedChatPendingState()
        }
    }

    private companion object {
        const val NATIVE_PATH =
            "/home/u/.hermes/cache/documents/native-inputs/3f/dashboard_20261221_194223_195f8b19_photo.jpg"
    }
}
