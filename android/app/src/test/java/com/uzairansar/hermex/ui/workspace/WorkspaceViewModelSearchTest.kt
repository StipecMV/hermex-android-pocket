package com.uzairansar.hermex.ui.workspace

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.data.repository.WorkspaceRepository
import com.uzairansar.hermex.ui.chat.ComposerFilePathMatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The production path of issue #352: Files' search field asks the host's workspace search through
 * [WorkspaceViewModel], settles on the last query, draws a failed query as unavailable and opens
 * a hit without listing any folder.
 *
 * Ports iOS `FileBrowserViewModelTests` workspace search cases
 * (`HermesMobileTests/FileBrowserViewModelTests.swift:500-590`, v2.2.0).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkspaceViewModelSearchTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private fun hit(path: String, isDirectory: Boolean = false) = ComposerFilePathMatch(
        path = path,
        name = path.split('/').last(),
        parentPath = path.substringBeforeLast('/', missingDelimiterValue = ""),
        isDirectory = isDirectory,
    )

    @Test
    fun workspaceSearchSettlesOnTheLastQuery() = runBlocking {
        val server = WorkspaceHostServer()
        try {
            val gate = CompletableDeferred<Unit>()
            val asked = CopyOnWriteArrayList<String>()
            val viewModel = viewModel(
                server = server,
                search = WorkspaceFileSearch { query ->
                    asked += query
                    if (query == "Sou") {
                        // The cancelled older search still answers late; generation must drop it.
                        withContext(NonCancellable) { gate.await() }
                        listOf(hit("Sources/Old.swift"))
                    } else {
                        listOf(hit("Sources/$query.swift"))
                    }
                },
            )
            awaitState { !viewModel.state.value.isLoading }

            viewModel.updateSearchText("Sou")
            awaitState { asked.contains("Sou") }
            assertEquals(WorkspaceSearchState.Searching, viewModel.workspaceSearchState())

            viewModel.updateSearchText("Source")
            awaitState {
                viewModel.workspaceSearchState() ==
                    WorkspaceSearchState.Found(listOf(hit("Sources/Source.swift")))
            }
            gate.complete(Unit)
            delay(20)

            assertEquals(
                WorkspaceSearchState.Found(listOf(hit("Sources/Source.swift"))),
                viewModel.workspaceSearchState(),
            )
            assertEquals(listOf("Sou", "Source"), asked.toList())
        } finally {
            server.close()
        }
    }

    @Test
    fun shortAndPathShapedQueriesNeverAskTheHost() = runBlocking {
        val server = WorkspaceHostServer()
        try {
            val asked = CopyOnWriteArrayList<String>()
            val viewModel = viewModel(
                server = server,
                search = WorkspaceFileSearch { query ->
                    asked += query
                    emptyList()
                },
            )
            awaitState { !viewModel.state.value.isLoading }

            for (query in listOf("S", "HermesMobile/Fe")) {
                viewModel.updateSearchText(query)
                assertNull(query, viewModel.workspaceSearchState())
            }
            assertEquals(emptyList<String>(), asked.toList())
        } finally {
            server.close()
        }
    }

    @Test
    fun aFailedSearchIsUnavailableNotEmptyAndTryAgainSearchesAgain() = runBlocking {
        val server = WorkspaceHostServer()
        try {
            var fails = true
            val viewModel = viewModel(
                server = server,
                search = WorkspaceFileSearch {
                    if (fails) throw IllegalStateException("not connected")
                    emptyList()
                },
            )
            awaitState { !viewModel.state.value.isLoading }

            viewModel.updateSearchText("GitDiff")
            awaitState { viewModel.workspaceSearchState() == WorkspaceSearchState.Unavailable }

            fails = false
            viewModel.retryWorkspaceSearch()
            awaitState { viewModel.workspaceSearchState() == WorkspaceSearchState.Found(emptyList()) }
        } finally {
            server.close()
        }
    }

    @Test
    fun workspaceHitsAreFilesTheLoadedFolderDoesNotShow() = runBlocking {
        val server = WorkspaceHostServer(
            entries = listOf(
                """{"name":"ChatGuide.md","path":"ChatGuide.md","type":"file"}""",
                """{"name":"src","path":"src","type":"directory"}""",
            ),
        )
        try {
            val viewModel = viewModel(
                server = server,
                search = WorkspaceFileSearch {
                    listOf(
                        hit("src", isDirectory = true),
                        hit("ChatGuide.md"),
                        hit("docs/Chat Notes.md"),
                    )
                },
            )
            awaitState { !viewModel.state.value.isLoading }

            viewModel.updateSearchText("Chat")
            awaitState {
                viewModel.workspaceSearchState() ==
                    WorkspaceSearchState.Found(listOf(hit("docs/Chat Notes.md")))
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun openingAWorkspaceHitPreviewsTheFileWithoutListingFolders() = runBlocking {
        val server = WorkspaceHostServer()
        try {
            val viewModel = viewModel(server = server, search = null)
            awaitState { !viewModel.state.value.isLoading }
            val listingsBefore = server.listPaths.toList()

            viewModel.openWorkspaceHit(hit("src/Chat/ChatView.swift"))

            awaitState { viewModel.state.value.preview != null }
            assertEquals("src/Chat/ChatView.swift", viewModel.state.value.preview?.path)
            assertEquals(listOf("src/Chat/ChatView.swift"), server.filePaths.toList())
            assertEquals(listingsBefore, server.listPaths.toList())
        } finally {
            server.close()
        }
    }

    @Test
    fun openingAWorkspaceHitKeepsSpacesInThePathExact() = runBlocking {
        val server = WorkspaceHostServer()
        try {
            val viewModel = viewModel(server = server, search = null)
            awaitState { !viewModel.state.value.isLoading }

            viewModel.openWorkspaceHit(hit(" report.txt "))

            awaitState { viewModel.state.value.preview != null }
            assertEquals(" report.txt ", viewModel.state.value.preview?.path)
            assertEquals(listOf(" report.txt "), server.filePaths.toList())
        } finally {
            server.close()
        }
    }

    private fun viewModel(
        server: WorkspaceHostServer,
        search: WorkspaceFileSearch?,
    ): WorkspaceViewModel = WorkspaceViewModel(
        sessionId = "s1",
        repository = WorkspaceRepository(HermesApiClient(server.url("/"), OkHttpClient())),
        fileSearch = search,
        searchScope = if (search == null) null else "scope",
        searchDebounce = {},
    )

    private suspend fun awaitState(condition: () -> Boolean) {
        withTimeout(5_000) {
            while (!condition()) delay(10)
        }
    }

    /** A webui-shaped workspace host: `/api/workspaces`, `/api/list` and `/api/file`. */
    private class WorkspaceHostServer(
        private val entries: List<String> = listOf(
            """{"name":"README.md","path":"README.md","type":"file"}""",
        ),
    ) {
        private val server = MockWebServer()
        val listPaths = CopyOnWriteArrayList<String?>()
        val filePaths = CopyOnWriteArrayList<String?>()

        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    when (request.url.encodedPath) {
                        "/api/workspaces" -> json("""{"workspaces":[]}""")
                        "/api/list" -> {
                            listPaths += request.url.queryParameter("path")
                            json("""{"path":".","entries":[${entries.joinToString(",")}]}""")
                        }
                        "/api/file" -> {
                            val path = request.url.queryParameter("path")
                            filePaths += path
                            json("""{"path":"$path","content":"# Hit"}""")
                        }
                        else -> MockResponse.Builder().code(404).body("""{"error":"unexpected"}""").build()
                    }
            }
            server.start()
        }

        fun url(prefix: String) = server.url(prefix)

        fun close() = server.close()

        private fun json(body: String): MockResponse = MockResponse.Builder()
            .code(200)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()
    }
}
