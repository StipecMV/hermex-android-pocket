package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.UploadResponse
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * iOS `1a9f409b` (#31): reopening a chat re-uploads each saved attachment from its durable copy
 * against the current session. The persisted server path is never trusted — the host keeps
 * uploads in a per-session inbox it deletes with the session.
 *
 * These tests fail on the pre-fix code: the composer restored the stale `path` verbatim and
 * issued no upload at all.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatDraftAttachmentRestoreTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun reopeningChatReUploadsTheSavedCopyAgainstTheCurrentSession() = runTest {
        val uploads = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        try {
            server.dispatcher = chatDispatcher(onUpload = { request ->
                uploads += request
                uploadAccepted()
            })
            server.start()

            val directory = File(temporaryFolder.root, ComposerDraftAttachmentStore.DIRECTORY_NAME).apply { mkdirs() }
            val copyName = "uuid-saved-note.txt"
            File(directory, copyName).writeText("hello copy")
            val store = InMemoryPendingStateStore(
                PersistedChatPendingState(
                    draft = "half a message",
                    draftAttachments = listOf(
                        PersistedDraftAttachment(
                            upload = UploadResponse(
                                filename = "note.txt",
                                path = "/host/session-inbox/dead/note.txt",
                                mime = "text/plain",
                                size = 10,
                            ),
                            fileName = copyName,
                        ),
                    ),
                ),
            )

            val viewModel = viewModel(server, store, directory)
            // The restore pass publishes the promoted attachment on the UI state and saves the
            // record only afterwards (#137). Watching the state alone can resume inside that gap
            // and read a store that still holds the stale path, so the test waits for the saved
            // record — the pass's last step — and then reads the state it already published.
            val persisted = awaitRestoredRecord(store, copyName, FRESH_PATH)
            val restored = viewModel.state.value

            assertEquals("half a message", restored.draft)
            assertEquals(listOf("note.txt"), restored.pendingAttachments.map { it.filename })
            assertNull(restored.pendingAttachments.single().path?.let { path -> path.takeIf { it == STALE_PATH } })
            assertEquals(0, restored.attachmentUploadsInFlight)

            val upload = uploads.single()
            assertEquals("/api/upload", upload.url.encodedPath)
            val body = upload.body?.utf8().orEmpty()
            assertTrue("copy bytes must be re-uploaded", body.contains("hello copy"))
            assertTrue("the current session id travels with the upload", body.contains("session-1"))

            // The record survives the pass with the new upload and its copy intact.
            assertEquals(FRESH_PATH, persisted.upload.path)
            assertEquals(copyName, persisted.fileName)
            assertTrue(File(directory, copyName).exists())
        } finally {
            server.close()
        }
    }

    @Test
    fun aCopyThatIsGoneIsDroppedFromTheDraftWithABanner() = runTest {
        val uploads = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        try {
            server.dispatcher = chatDispatcher(onUpload = { request ->
                uploads += request
                uploadAccepted()
            })
            server.start()

            val directory = File(temporaryFolder.root, ComposerDraftAttachmentStore.DIRECTORY_NAME).apply { mkdirs() }
            val store = InMemoryPendingStateStore(
                PersistedChatPendingState(
                    draft = "half a message",
                    draftAttachments = listOf(
                        PersistedDraftAttachment(
                            upload = UploadResponse(
                                filename = "note.txt",
                                path = STALE_PATH,
                                mime = "text/plain",
                                size = 10,
                            ),
                            fileName = "uuid-collected-away.txt",
                        ),
                    ),
                ),
            )

            val viewModel = viewModel(server, store, directory)
            val restored = withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    viewModel.state.first { state -> state.error?.contains("no longer available") == true }
                }
            }

            assertTrue(restored.pendingAttachments.isEmpty())
            assertEquals("half a message", restored.draft)
            assertEquals(0, restored.attachmentUploadsInFlight)
            assertTrue("a gone copy is never uploaded", uploads.isEmpty())
            assertTrue(store.state.draftAttachments.isEmpty())
        } finally {
            server.close()
        }
    }

    @Test
    fun aFailedReUploadKeepsTheRecordAndRetriesOnTheNextOpen() = runTest {
        val uploadSucceeds = AtomicBoolean(false)
        val uploads = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        try {
            server.dispatcher = chatDispatcher(
                onUpload = { request ->
                    uploads += request
                    if (uploadSucceeds.get()) {
                        uploadAccepted()
                    } else {
                        MockResponse.Builder().code(500).body("""{"error":"refused"}""").build()
                    }
                },
            )
            server.start()

            val directory = File(temporaryFolder.root, ComposerDraftAttachmentStore.DIRECTORY_NAME).apply { mkdirs() }
            val copyName = "uuid-saved-note.txt"
            File(directory, copyName).writeText("hello copy")
            val store = InMemoryPendingStateStore(
                PersistedChatPendingState(
                    draftAttachments = listOf(
                        PersistedDraftAttachment(
                            upload = UploadResponse(filename = "note.txt", path = STALE_PATH, mime = "text/plain", size = 10),
                            fileName = copyName,
                        ),
                    ),
                ),
            )

            val first = viewModel(server, store, directory)
            val failed = withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    first.state.first { state -> state.error?.contains("still saved in this draft") == true }
                }
            }
            assertTrue("nothing unverified is staged", failed.pendingAttachments.isEmpty())
            assertTrue(store.state.draftAttachments.single().awaitingRestore)
            assertTrue("the copy is kept for the retry", File(directory, copyName).exists())

            uploadSucceeds.set(true)
            val uploadsBeforeRetry = uploads.size
            val second = viewModel(server, store, directory)
            val retried = withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    second.state.first { state -> state.pendingAttachments.any { it.path == FRESH_PATH } }
                }
            }

            assertNotNull(retried.pendingAttachments.single())
            assertEquals(uploadsBeforeRetry + 1, uploads.size)
        } finally {
            server.close()
        }
    }

    private fun viewModel(
        server: MockWebServer,
        store: ChatPendingStatePersisting,
        directory: File,
    ): ChatViewModel {
        val repository = ChatRepository(
            client = HermesApiClient(server.url("/"), OkHttpClient()),
            cacheDao = RecordingCacheDao(),
            cacheOwnership = ServerCacheOwnership(),
            sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
        )
        return ChatViewModel(
            sessionId = "session-1",
            repository = repository,
            pendingStateStore = store,
            draftAttachmentStore = ComposerDraftAttachmentStore(directory),
        ).also { mainDispatcherRule.trackViewModel(it) }
    }

    /**
     * Waits for the record the restore pass saves for [copyName] to carry [path], then returns it.
     *
     * The pass publishes the promoted attachment on the UI state first and calls
     * `persistPendingState(durable = true)` after, all on the view-model coroutine; a test that
     * waits only on that state can resume between the two and read a store still holding the
     * stale record (issue #137). The saved record is the pass's final step, so it is the durable
     * condition to await.
     */
    private suspend fun awaitRestoredRecord(
        store: InMemoryPendingStateStore,
        copyName: String,
        path: String,
    ): PersistedDraftAttachment = withContext(Dispatchers.Default) {
        withTimeout(5_000) {
            var record = store.state.draftAttachments.firstOrNull { it.fileName == copyName }
            while (record?.upload?.path != path) {
                delay(POLL_INTERVAL_MILLIS)
                record = store.state.draftAttachments.firstOrNull { it.fileName == copyName }
            }
            checkNotNull(record)
        }
    }

    /** Every request the chat makes on open, plus a scripted `/api/upload`. */
    private fun chatDispatcher(onUpload: (RecordedRequest) -> MockResponse): Dispatcher =
        object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/upload" -> onUpload(request)
                "/api/session" -> json("""{"session":{"session_id":"session-1","title":"Chat","messages":[]}}""")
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

    private fun uploadAccepted(): MockResponse =
        json("""{"filename":"note.txt","path":"$FRESH_PATH","mime":"text/plain","size":10}""")

    private fun json(body: String): MockResponse =
        MockResponse.Builder()
            .code(200)
            .setHeader("Content-Type", "application/json")
            .body(body)
            .build()

    private class InMemoryPendingStateStore(
        /** Written on the view-model coroutine, read from the test thread: publish each save. */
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
        const val STALE_PATH = "/host/session-inbox/dead/note.txt"
        const val FRESH_PATH = "/fresh/session-inbox/note.txt"
        const val POLL_INTERVAL_MILLIS = 10L
    }
}
