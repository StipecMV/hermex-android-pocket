package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesApiClient
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Files screen's Hermes-host file client (#651, iOS `HermesWorkspaceFileClient`): the folder
 * list, the text preview and the raw bytes over `/api/fs/list`, `/api/fs/read-text` and
 * `/api/fs/download`, rooted at the chat's own cwd (`GET /api/sessions/{key}`) with the screen's
 * relative paths — the webui routes (`/api/list`, `/api/file`, `/api/file/raw`, `/api/workspaces`)
 * do not exist on a Hermes host.
 */
class HermesWorkspaceFilesTest {

    @Test
    fun theRootListsTheChatsCwdAndKeepsRelativeEntryPaths() = runBlocking {
        val server = HostServer()
        try {
            val files = HermesWorkspaceFiles(client(server))

            val root = files.list("s1", null)
            assertNull(root.path)
            assertEquals(listOf("README.md", "src"), root.entries?.map { it.name })
            assertEquals(listOf("README.md", "src"), root.entries?.map { it.path })
            assertEquals(listOf(false, true), root.entries?.map { it.isDirectory })
            assertEquals(listOf(false, true), root.entries?.map { it.isBrowsableDirectory })
            assertEquals(listOf("/home/hp-z6-workstation"), server.listPaths.toList())

            val nested = files.list("s1", "src")
            assertEquals("src", nested.path)
            assertEquals(listOf("src/Main.kt"), nested.entries?.map { it.path })
            assertEquals("/home/hp-z6-workstation/src", server.listPaths.last())
            assertEquals("one session row read for the screen's reads", 1, server.sessionRows.get())
        } finally {
            server.close()
        }
    }

    @Test
    fun theTextPreviewReadsFsReadTextOfTheHostPath() = runBlocking {
        val server = HostServer()
        try {
            val files = HermesWorkspaceFiles(client(server))

            val preview = files.file("s1", "README.md")

            assertEquals("README.md", preview.path)
            assertEquals("# Hello\n", preview.content)
            assertEquals("markdown", preview.language)
            assertEquals(8L, preview.size)
            assertEquals(false, preview.isTruncated)
            assertEquals(listOf("/home/hp-z6-workstation/README.md"), server.readPaths.toList())
        } finally {
            server.close()
        }
    }

    @Test
    fun aBinaryReadTextCarriesNoContent() = runBlocking {
        val server = HostServer()
        try {
            val files = HermesWorkspaceFiles(client(server))

            val preview = files.file("s1", "blob.bin")

            assertNull(preview.content)
            assertTrue(preview.isTruncated.not())
        } finally {
            server.close()
        }
    }

    @Test
    fun theRawBytesGoThroughFsDownloadUnderTheHostProfile() = runBlocking {
        val server = HostServer()
        try {
            val files = HermesWorkspaceFiles(client(server))

            val bytes = files.rawFile("s1", "photo.png")

            assertArrayEquals("PNG".toByteArray(), bytes)
            assertEquals(listOf("/home/hp-z6-workstation/photo.png"), server.downloadPaths.toList())
            assertEquals(listOf("default"), server.downloadProfiles.toList())
            assertEquals(listOf<String?>(null), server.downloadSessions.toList())
        } finally {
            server.close()
        }
    }

    @Test
    fun aHermesHostHasNoSavedWorkspaceRoots() = runBlocking {
        val server = HostServer()
        try {
            assertTrue(HermesWorkspaceFiles(client(server)).workspaces().isEmpty())
            assertEquals(0, server.sessionRows.get())
        } finally {
            server.close()
        }
    }

    @Test
    fun aTrailingWhitespaceSelectionIsRefusedBeforeAnyRequest() = runBlocking {
        val server = HostServer()
        try {
            val files = HermesWorkspaceFiles(client(server))

            val error = runCatching { files.list("s1", "report ") }.exceptionOrNull()
            assertTrue("a trailing whitespace selection is refused", error is ApiError.InvalidResponse)
            assertTrue(server.listPaths.isEmpty())
        } finally {
            server.close()
        }
    }

    @Test
    fun aHostPathIsTheCwdPlusTheRelativePathAndUnsafeShapesAreRefused() {
        assertEquals("/home/hp-z6-workstation", hermesWorkspaceHostPath(null, "/home/hp-z6-workstation"))
        assertEquals("/home/hp-z6-workstation", hermesWorkspaceHostPath(null, "/home/hp-z6-workstation/"))
        assertEquals("/home/hp-z6-workstation", hermesWorkspaceHostPath(".", "/home/hp-z6-workstation"))
        assertEquals("/home/hp-z6-workstation/src/Main.kt", hermesWorkspaceHostPath("src/Main.kt", "/home/hp-z6-workstation"))
        assertEquals("/a", hermesWorkspaceHostPath("a", "/"))

        for (bad in listOf("/etc/passwd", "~/x", "../up", "a/../b", "a\u0000b", "report ", "x\t")) {
            assertThrows(bad, ApiError.InvalidResponse::class.java) { hermesWorkspaceHostPath(bad, "/home/hp-z6-workstation") }
        }
    }

    private fun client(server: HostServer): HermesApiClient =
        HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true })

    /** A Hermes host: one session row and the three `/api/fs/…` routes the Files screen reads. */
    private class HostServer {
        private val server = MockWebServer()
        val listPaths = CopyOnWriteArrayList<String?>()
        val readPaths = CopyOnWriteArrayList<String?>()
        val downloadPaths = CopyOnWriteArrayList<String?>()
        val downloadProfiles = CopyOnWriteArrayList<String?>()
        val downloadSessions = CopyOnWriteArrayList<String?>()
        val sessionRows = AtomicInteger(0)

        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    when (request.url.encodedPath) {
                        "/api/sessions/s1" -> {
                            sessionRows.incrementAndGet()
                            json("""{"id":"s1","cwd":"/home/hp-z6-workstation","profile":"default"}""")
                        }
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
                            if (path == "/home/hp-z6-workstation/blob.bin") {
                                json("""{"binary":true,"byteSize":3,"language":"","mimeType":"application/octet-stream","path":"$path","text":"","truncated":false}""")
                            } else {
                                json("""{"binary":false,"byteSize":8,"language":"markdown","mimeType":"text/markdown","path":"$path","text":"# Hello\n","truncated":false}""")
                            }
                        }
                        "/api/fs/download" -> {
                            downloadPaths += request.url.queryParameter("path")
                            downloadProfiles += request.url.queryParameter("profile")
                            downloadSessions += request.url.queryParameter("session_id")
                            MockResponse.Builder().code(200).body("PNG").build()
                        }
                        else -> MockResponse.Builder().code(404).body("""{"detail":"No such API endpoint"}""").build()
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
