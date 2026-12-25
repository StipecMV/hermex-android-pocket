package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Port of iOS `HermesChatTurnCoordinator.searchWorkspaceFiles(_:in:)`
 * (`HermesMobile/Features/Chat/HermesChatTurnCoordinator.swift:847-859`, v2.2.0): Files' search
 * sends `complete.path` as `{word: "@file:<query>", cwd, profile}` — the folder instead of the
 * session — on a socket of its own, and reads the reply's rows for browsing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HostWorkspaceFileSearchTest {
    @Test
    fun asksCompletePathWithTheFolderAndProfileOnASocketOfItsOwn() = runTest {
        val transport = FakeChatHostTransport()
        transport.answer = { method, id ->
            if (method == HermesMethod.CompletePath) {
                HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put(
                            "items",
                            JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("text", "@file:docs/Chat Notes.md")
                                        put("meta", "")
                                    },
                                    buildJsonObject {
                                        put("text", "@folder:src/")
                                        put("meta", "dir")
                                    },
                                ),
                            ),
                        )
                    },
                )
            } else {
                null
            }
        }
        val search = HostWorkspaceFileSearch(
            loadContext = { WorkspaceSearchContext(cwd = "/work/repo", profile = "default", sessionId = "local-abc") },
            openTransport = { transport },
        )

        val result = async { search.search("Chat Notes") }
        runCurrent()
        transport.ready()
        runCurrent()
        val matches = result.await()

        val sent = transport.sent.single()
        assertEquals(HermesMethod.CompletePath, sent.method)
        assertEquals(
            buildJsonObject {
                put("word", "@file:Chat Notes")
                put("session_id", "local-abc")
                put("profile", "default")
            },
            sent.params,
        )
        assertEquals(listOf("docs/Chat Notes.md", "src"), matches.map { it.path })
        assertEquals(listOf(false, true), matches.map { it.isDirectory })
        assertEquals("docs", matches.first().parentPath)
        assertEquals(1, transport.opened)
        assertEquals(1, transport.closed)
    }

    @Test
    fun withoutAStoredKeyTheFolderFormIsStillSent() = runTest {
        val transport = FakeChatHostTransport()
        transport.answer = { method, id ->
            if (method == HermesMethod.CompletePath) {
                HermesServerFrame.Response(id = id, result = buildJsonObject { put("items", JsonArray(emptyList())) })
            } else {
                null
            }
        }
        val search = HostWorkspaceFileSearch(
            loadContext = { WorkspaceSearchContext(cwd = "/work/repo", profile = "default") },
            openTransport = { transport },
        )
        val result = async { search.search("Chat") }
        runCurrent()
        transport.ready()
        runCurrent()
        result.await()

        assertEquals(
            buildJsonObject {
                put("word", "@file:Chat")
                put("cwd", "/work/repo")
                put("profile", "default")
            },
            transport.sent.single().params,
        )
    }

    @Test
    fun aMissingFolderIsUnavailableRatherThanEmpty() = runBlocking {
        val missingFolder = HostWorkspaceFileSearch(
            loadContext = { null },
            openTransport = { error("no socket must open without a folder") },
        )
        assertTrue(
            runCatching { missingFolder.search("Chat") }.exceptionOrNull() is WorkspaceFileSearchUnavailable,
        )
    }

    @Test
    fun aRefusedCallIsUnavailableRatherThanEmpty() = runTest {
        val transport = FakeChatHostTransport()
        transport.answer = { method, id ->
            if (method == HermesMethod.CompletePath) {
                HermesServerFrame.Failure(
                    id = id,
                    error = buildJsonObject {
                        put("code", -32000)
                        put("message", "workspace search is off")
                    },
                )
            } else {
                null
            }
        }
        val refused = HostWorkspaceFileSearch(
            loadContext = { WorkspaceSearchContext(cwd = "/work/repo", profile = "default") },
            openTransport = { transport },
        )
        val result = async { runCatching { refused.search("Chat") } }
        runCurrent()
        transport.ready()
        runCurrent()
        assertTrue(result.await().exceptionOrNull() is WorkspaceFileSearchUnavailable)
    }
}
