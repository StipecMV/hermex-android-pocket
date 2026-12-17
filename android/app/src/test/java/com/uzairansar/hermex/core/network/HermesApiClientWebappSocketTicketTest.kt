package com.uzairansar.hermex.core.network

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `POST /api/webapp/socket-ticket?socket=gateway&profile=<p>` (iOS `HermesREST.profileTicket`,
 * #1906/#1606): Hermes 1.0.0 reads any non-empty body as a batched-ticket request and refuses
 * `{}` with `400 Batch ticket needs {sockets: [...]} or {socket, count}`, so the request must be
 * body-less; a 400 carrying the host's detail becomes [HostSocketTicketRefused] while a 400 about
 * `Invalid Host header` keeps its own refusal.
 */
class HermesApiClientWebappSocketTicketTest {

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
    fun theProfileTicketIsAPostWithSocketAndProfileAndNoBody() = runBlocking {
        withServer(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("""{"ticket":"bound-work","expires_in":30}""")
                .build(),
        ) { server ->
            val client = HermesApiClient(server.url("/hermes/"), OkHttpClient())

            val response = client.webappSocketTicket("work")

            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/hermes/api/webapp/socket-ticket", request.url.encodedPath)
            assertEquals("gateway", request.url.queryParameter("socket"))
            assertEquals("work", request.url.queryParameter("profile"))
            assertTrue(
                "Hermes 1.0.0 refuses any non-empty body on this route: was '${request.body?.utf8()}'",
                request.body == null || request.body!!.utf8().isEmpty(),
            )
            assertEquals("bound-work", response.ticket)
        }
    }

    @Test
    fun aBatchBodyRefusalCarriesTheHostsDetail() = runBlocking {
        val detail = "Batch ticket needs {sockets: [...]} or {socket, count}"
        withServer(
            MockResponse.Builder()
                .code(400)
                .addHeader("Content-Type", "application/json")
                .body("""{"detail":"$detail"}""")
                .build(),
        ) { server ->
            val client = HermesApiClient(server.url("/"), OkHttpClient())

            val error = runCatching { client.webappSocketTicket("work") }.exceptionOrNull()

            assertTrue("$error", error is HostSocketTicketRefused)
            assertEquals(detail, (error as HostSocketTicketRefused).detail)
            assertEquals("The server rejected the request: $detail", error.message)
        }
    }

    @Test
    fun anInvalidHostHeaderRefusalStaysAnHttpRefusal() = runBlocking {
        withServer(
            MockResponse.Builder()
                .code(400)
                .addHeader("Content-Type", "application/json")
                .body("""{"detail":"Invalid Host header. Set dashboard.public_url on the host."}""")
                .build(),
        ) { server ->
            val client = HermesApiClient(server.url("/"), OkHttpClient())

            val error = runCatching { client.webappSocketTicket("work") }.exceptionOrNull()

            assertTrue("$error", error is ApiError.Http)
            assertEquals(400, (error as ApiError.Http).statusCode)
        }
    }

    @Test
    fun theRouteChoosesThePlainTicketForASharedOrRelayedSocket() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"ticket":"plain"}""")
                    .build(),
            )
            val client = HermesApiClient(server.url("/"), OkHttpClient())

            val response = client.socketTicket(com.uzairansar.hermex.transport.HermesTicketRoute.WsTicket)

            val request = server.takeRequest()
            assertEquals("/api/auth/ws-ticket", request.url.encodedPath)
            assertEquals("{}", request.body?.utf8())
            assertEquals("plain", response.ticket)
        } finally {
            server.close()
        }
    }
}
