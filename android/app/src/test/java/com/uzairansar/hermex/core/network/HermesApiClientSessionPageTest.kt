package com.uzairansar.hermex.core.network

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `GET /api/sessions` page requests of a Hermes host (iOS `HermesREST.sessionList`,
 * `APIClientSessionListTests.swift:128-160`): every list parameter is sent, and the scheduled
 * source scope differs from the ordinary one.
 */
class HermesApiClientSessionPageTest {
    @Test
    fun ordinaryPageNamesEveryListParameter() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"sessions":[{"id":"s1","title":"One"}],"total":250}""")
                    .build(),
            )
            val client = HermesApiClient(server.url("/"), OkHttpClient())

            val page = client.hermesSessionPage("research", offset = 200)

            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/api/sessions", request.url.encodedPath)
            assertEquals("research", request.url.queryParameter("profile"))
            assertEquals("recent", request.url.queryParameter("order"))
            assertEquals("exclude", request.url.queryParameter("archived"))
            assertEquals("100", request.url.queryParameter("limit"))
            assertEquals("200", request.url.queryParameter("offset"))
            assertEquals("1", request.url.queryParameter("min_messages"))
            assertEquals("cron,kanban,oneshot,subagent,tool", request.url.queryParameter("exclude_sources"))
            assertNull(request.url.queryParameter("sources"))
            assertEquals(listOf("s1"), page.rows.map { it.id })
            assertEquals(250, page.total)
        } finally {
            server.close()
        }
    }

    @Test
    fun scheduledPageScopesToCronSources() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"sessions":[{"id":"job-1","source":"cron"}],"total":101}""")
                    .build(),
            )
            val client = HermesApiClient(server.url("/"), OkHttpClient())

            client.hermesSessionPage("default", offset = 100, scheduled = true)

            val request = server.takeRequest()
            assertEquals("default", request.url.queryParameter("profile"))
            assertEquals("100", request.url.queryParameter("offset"))
            assertEquals("cron", request.url.queryParameter("sources"))
            assertEquals("kanban,oneshot,subagent,tool", request.url.queryParameter("exclude_sources"))
            assertEquals("exclude", request.url.queryParameter("archived"))
        } finally {
            server.close()
        }
    }

    @Test
    fun archivedPageOmitsMinMessagesAndKeepsCronOut() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"sessions":[{"id":"old","archived":true,"title":"Old"}],"total":7}""")
                    .build(),
            )
            val client = HermesApiClient(server.url("/"), OkHttpClient())

            val page = client.hermesSessionPage("work", offset = 0, archived = true)

            val request = server.takeRequest()
            assertEquals("only", request.url.queryParameter("archived"))
            assertNull(request.url.queryParameter("min_messages"))
            assertEquals("kanban,oneshot,subagent,tool", request.url.queryParameter("exclude_sources"))
            assertEquals(7, page.total)
            assertEquals(true, page.rows.single().archived)
        } finally {
            server.close()
        }
    }
}
