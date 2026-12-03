package com.uzairansar.hermex.core.network

import com.uzairansar.hermex.core.model.WsTicketResponse
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `POST /api/auth/ws-ticket` (#158): the one call that turns a signed-in dashboard into a socket
 * upgrade. iOS sends `{}` and reads `ticket` (`HermesREST.gatewayUpgrade`), so both are asserted
 * against a real server rather than a stub.
 *
 * The route is not in the vendored `Endpoints.swift`, so it stays a path constant beside
 * `/api/auth/me` — `ci/endpoint_parity.py` fails if it becomes an `Endpoint` entry.
 */
class HermesApiClientWsTicketTest {

    private suspend fun withServer(response: MockResponse, assertions: suspend (MockWebServer) -> Unit) {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(response)
            assertions(server)
        } finally {
            server.close()
        }
    }

    @Test
    fun theTicketIsRequestedAsAPostWithAnEmptyJsonObject() = runBlocking {
        withServer(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("""{"ticket":"single-use-abc","expires_in":30}""")
                .build(),
        ) { server ->
            val client = HermesApiClient(server.url("/"), OkHttpClient())

            val response = client.wsTicket()

            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/auth/ws-ticket", request.url.encodedPath)
            assertEquals("{}", request.body?.utf8())
            assertEquals("single-use-abc", response.ticket)
            assertEquals(30, response.expiresIn)
        }
    }

    /** A hermes-webui has no such route; the caller turns the status into "no socket here". */
    @Test
    fun aHostWithoutTheRouteSurfacesTheStatus() = runBlocking {
        withServer(MockResponse.Builder().code(404).body("""{"error":"not found"}""").build()) { server ->
            val client = HermesApiClient(server.url("/"), OkHttpClient())

            val error = runCatching { client.wsTicket() }.exceptionOrNull()

            assertEquals(404, (error as ApiError.Http).statusCode)
        }
    }

    /** An older dashboard answering only `{ticket}` still reads: every field is optional. */
    @Test
    fun aReplyWithoutTheExpiryStillReads() = runBlocking {
        withServer(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("""{"ticket":"only-the-ticket"}""")
                .build(),
        ) { server ->
            val client = HermesApiClient(server.url("/"), OkHttpClient())

            val response: WsTicketResponse = client.wsTicket()

            assertEquals("only-the-ticket", response.ticket)
            assertNull(response.expiresIn)
            assertNull(response.error)
        }
    }
}
