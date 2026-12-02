package com.uzairansar.hermex.move

import com.uzairansar.hermex.core.network.HermesApiClient
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The REST reads behind the scan and the reconcile: `GET /api/sessions` across Profiles, a
 * destination Profile's pages (`order=created`, archived included) and one row by key. The
 * shapes are the host's own — `sessions[].id`, `sessions[]._lineage_root_id`, `total`,
 * `all_profiles`, `active_profile`, and a row's `cwd` / `pinned` / `hidden` / `parent_session_id`.
 */
class HermesApiMoveReadsTest {

    @Test
    fun `the webui listing reads every profile and reports an ignored all_profiles`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                json(
                    """
                    {"sessions":[
                      {"session_id":"chat-1","profile":"work","title":"Plan","message_count":4,"pinned":true},
                      {"session_id":"chat-2","title":"Legacy","is_streaming":true}
                    ],"all_profiles":false,"active_profile":"default"}
                    """.trimIndent(),
                ),
            )

            val listing = HermesApiMoveReads(HermesApiClient(server.url("/"), OkHttpClient())).webuiListing()

            val request = server.takeRequest()
            assertEquals("/api/sessions", request.url.encodedPath)
            assertEquals("1", request.url.queryParameter("all_profiles"))
            assertEquals("1", request.url.queryParameter("include_archived"))
            assertEquals(false, listing.allProfiles)
            assertEquals("default", listing.activeProfile)
            assertEquals(listOf("chat-1", "chat-2"), listing.rows.map { it.id })
            assertEquals("work", listing.rows.first().profile)
            assertEquals(true, listing.rows[1].isRunning)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a scan page sends the hosted page contract and reads the lineage root too`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                json(
                    """
                    {"sessions":[
                      {"session_id":"tip","_lineage_root_id":"root"},
                      {"session_id":"plain"}
                    ],"total":250}
                    """.trimIndent(),
                ),
            )

            val page = HermesApiMoveReads(HermesApiClient(server.url("/"), OkHttpClient()))
                .scanPage("work", offset = 200, limit = 100)

            val request = server.takeRequest()
            assertEquals("work", request.url.queryParameter("profile"))
            assertEquals("created", request.url.queryParameter("order"))
            assertEquals("include", request.url.queryParameter("archived"))
            assertEquals("100", request.url.queryParameter("limit"))
            assertEquals("200", request.url.queryParameter("offset"))
            assertEquals(listOf("tip", "root", "plain"), page.ids)
            assertEquals(250, page.total)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a row reads its folder, flags and parent`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                json(
                    """
                    {"id":"chat-1","title":" Chat ","pinned":1,"hidden":0,"cwd":"/work/app/","parent_session_id":null}
                    """.trimIndent(),
                ),
            )

            val snapshot = HermesApiMoveReads(HermesApiClient(server.url("/"), OkHttpClient()))
                .snapshot("work", "chat-1")

            val request = server.takeRequest()
            assertEquals("/api/sessions/chat-1", request.url.encodedPath)
            assertEquals("work", request.url.queryParameter("profile"))
            val row = (snapshot as MoveSnapshotRead.Row).snapshot
            assertEquals("Chat", row.title)
            assertEquals(true, row.pinned)
            assertEquals(false, row.hidden)
            assertEquals("/work/app/", row.folder)
            assertNull(row.parent)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a 404 row is absent, not unreadable`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(MockResponse.Builder().code(404).body("""{"error":"not found"}""").build())
            server.enqueue(MockResponse.Builder().code(404).body("""{"error":"not found"}""").build())

            val reads = HermesApiMoveReads(HermesApiClient(server.url("/"), OkHttpClient()))

            assertEquals(MoveRowLookup.Absent, reads.sessionRow("work", "chat-1"))
            assertEquals(MoveSnapshotRead.Absent, reads.snapshot("work", "chat-1"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `a row answered under another id from a prefix match is absent`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"id":"chat-1-longer","title":"Other"}"""))

            val reads = HermesApiMoveReads(HermesApiClient(server.url("/"), OkHttpClient()))

            assertEquals(MoveRowLookup.Absent, reads.sessionRow("work", "chat-1"))
        } finally {
            server.close()
        }
    }

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()
}
