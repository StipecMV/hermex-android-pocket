package com.uzairansar.hermex.core.network

import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.repository.SessionRepository
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The failure half of the CLI/messaging import call (#42).
 *
 * `HermesApiClientSessionTest.importCliSessionPostsTheSessionIdAndDecodesTheAuthoritativeSession`
 * covers the success body. The session list leans on the error paths: a refused import must
 * surface as an [ApiError.Http] so the view model can fall back to the canonical detail route,
 * and a successful-but-empty response must read as "no session" rather than an empty row.
 */
class ImportCliSessionFailureTest {

    private fun client(server: MockWebServer): HermesApiClient =
        HermesApiClient(server.url("/"), OkHttpClient())

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()

    @Test
    fun aRefusedImportSurfacesTheHttpStatusAndBody() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(404)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"error":"unknown session"}""")
                    .build(),
            )

            val error = runCatching { client(server).importCliSession("gone") }.exceptionOrNull()

            assertTrue("expected an ApiError.Http, got $error", error is ApiError.Http)
            assertEquals(404, (error as ApiError.Http).statusCode)
            assertTrue(error.body.orEmpty().contains("unknown session"))

            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/session/import_cli", request.url.encodedPath)
            assertEquals("""{"session_id":"gone"}""", request.body?.utf8())
        } finally {
            server.close()
        }
    }

    @Test
    fun aServerErrorIsNotSwallowedIntoAnEmptySession() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(MockResponse.Builder().code(500).body("boom").build())

            val error = runCatching { client(server).importCliSession("cli-1") }.exceptionOrNull()

            assertTrue("expected an ApiError.Http, got $error", error is ApiError.Http)
            assertEquals(500, (error as ApiError.Http).statusCode)
        } finally {
            server.close()
        }
    }

    @Test
    fun anImportThatReturnsNoSessionReadsAsNull() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"imported":false,"session":null}"""))

            val response = client(server).importCliSession("cli-1")

            assertNull(response.session)
        } finally {
            server.close()
        }
    }

    @Test
    fun theRepositoryReturnsNullWhenTheImportCarriesNoSession() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"imported":false}"""))
            val repository = SessionRepository(
                client = client(server),
                cacheDao = RecordingCacheDao(),
                cacheOwnership = ServerCacheOwnership(),
            )

            assertNull(repository.importExternalSession("cli-1"))
        } finally {
            server.close()
        }
    }

    @Test
    fun theRepositoryReturnsTheImportedDetail() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                json(
                    """
                    {"imported":true,"session":{"session_id":"cli-9","title":"CLI run",
                    "session_source":"webui","is_cli_session":false,"message_count":3}}
                    """.trimIndent(),
                ),
            )
            val repository = SessionRepository(
                client = client(server),
                cacheDao = RecordingCacheDao(),
                cacheOwnership = ServerCacheOwnership(),
            )

            val detail = repository.importExternalSession("cli-9")

            assertEquals("CLI run", detail?.title)
            assertEquals("webui", detail?.sessionSource)
            assertEquals(3, detail?.messageCount)
            val request = server.takeRequest()
            assertNull(request.headers["Origin"])
            assertNull(request.headers["Referer"])
        } finally {
            server.close()
        }
    }
}
