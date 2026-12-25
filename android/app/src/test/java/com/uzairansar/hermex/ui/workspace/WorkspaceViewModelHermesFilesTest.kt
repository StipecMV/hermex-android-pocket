package com.uzairansar.hermex.ui.workspace

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.data.repository.HermesWorkspaceFiles
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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

/**
 * The Files screen on a Hermes host (#651): the production [WorkspaceViewModel] over
 * [HermesWorkspaceFiles] lists the chat's own cwd, opens a text file through `/api/fs/read-text`
 * and walks into a folder through `/api/fs/list` — no webui workspace route is touched.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkspaceViewModelHermesFilesTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun theHermesFilesScreenListsTheChatsFolderAndOpensATextPreview() = runBlocking {
        val server = HermesHostServer()
        try {
            val viewModel = WorkspaceViewModel(
                sessionId = "s1",
                repository = HermesWorkspaceFiles(
                    HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true }),
                ),
            )
            awaitState { !viewModel.state.value.isLoading }

            val initial = viewModel.state.value
            assertNull(initial.error)
            assertTrue("a Hermes host has no saved workspace roots", initial.roots.isEmpty())
            assertNull(initial.currentPath)
            assertEquals(listOf("src", "README.md"), initial.entries.map { it.name })
            assertEquals(listOf("src", "README.md"), initial.entries.map { it.path })
            assertEquals(listOf("/home/hp-z6-workstation"), server.listPaths.toList())

            viewModel.open(initial.entries.last())
            awaitState { viewModel.state.value.preview != null || viewModel.state.value.error != null }
            assertEquals("README.md", viewModel.state.value.preview?.path)
            assertEquals("# Hello\n", viewModel.state.value.preview?.content)
            assertEquals(listOf("/home/hp-z6-workstation/README.md"), server.readPaths.toList())

            viewModel.open(initial.entries.first())
            awaitState { !viewModel.state.value.isLoading && viewModel.state.value.currentPath == "src" }
            assertEquals(listOf("src/Main.kt"), viewModel.state.value.entries.map { it.path })
            assertEquals("/home/hp-z6-workstation/src", server.listPaths.last())
            assertTrue(
                "no webui workspace route is called: ${server.paths}",
                server.paths.none { it.startsWith("/api/list") || it.startsWith("/api/workspaces") },
            )
        } finally {
            server.close()
        }
    }

    private suspend fun awaitState(condition: () -> Boolean) {
        withTimeout(5_000) {
            while (!condition()) delay(10)
        }
    }

    private class HermesHostServer {
        private val server = MockWebServer()
        val paths = CopyOnWriteArrayList<String>()
        val listPaths = CopyOnWriteArrayList<String?>()
        val readPaths = CopyOnWriteArrayList<String?>()

        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    paths += request.url.encodedPath
                    return when (request.url.encodedPath) {
                        "/api/sessions/s1" -> json("""{"id":"s1","cwd":"/home/hp-z6-workstation","profile":"default"}""")
                        "/api/fs/list" -> {
                            val path = request.url.queryParameter("path")
                            listPaths += path
                            if (path == "/home/hp-z6-workstation/src") {
                                json("""{"entries":[{"name":"Main.kt","path":"$path/Main.kt","isDirectory":false}]}""")
                            } else {
                                json(
                                    """{"entries":[""" +
                                        """{"name":"README.md","path":"$path/README.md","isDirectory":false},""" +
                                        """{"name":"src","path":"$path/src","isDirectory":true}]}""",
                                )
                            }
                        }
                        "/api/fs/read-text" -> {
                            val path = request.url.queryParameter("path")
                            readPaths += path
                            json("""{"binary":false,"byteSize":8,"language":"markdown","mimeType":"text/markdown","path":"$path","text":"# Hello\n","truncated":false}""")
                        }
                        else -> MockResponse.Builder().code(404).body("""{"detail":"No such API endpoint"}""").build()
                    }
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
