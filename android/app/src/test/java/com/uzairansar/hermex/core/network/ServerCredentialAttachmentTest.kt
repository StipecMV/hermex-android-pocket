package com.uzairansar.hermex.core.network

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The credential each signed-in dashboard request carries (iOS `HermesConnection.bearing`,
 * v2.2.0): a browser sign-in's `Authorization: Bearer`, and an open dashboard's
 * `X-Hermes-Session-Token`, never the other way around (#708, #1314).
 */
class ServerCredentialAttachmentTest {
    @Test
    fun aBearerCredentialTravelsAsAuthorizationOnApiCalls() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(jsonResponse())
            val client = HermesApiClient(
                baseUrl = server.url("/"),
                client = OkHttpClient(),
                credentialProvider = { ServerCredential.Bearer("access-1") },
            )

            client.profilesActive()

            val request = server.takeRequest()
            assertEquals("/api/profiles/active", request.url.encodedPath)
            assertEquals("Bearer access-1", request.headers["Authorization"])
            assertNull(request.headers[HERMES_SESSION_TOKEN_HEADER])
        } finally {
            server.close()
        }
    }

    @Test
    fun anOpenDashboardsPageTokenTravelsAsTheSessionTokenHeader() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(jsonResponse())
            val client = HermesApiClient(
                baseUrl = server.url("/"),
                client = OkHttpClient(),
                credentialProvider = { ServerCredential.PageToken("page-1") },
            )

            client.profilesActive()

            val request = server.takeRequest()
            assertEquals("/api/profiles/active", request.url.encodedPath)
            assertEquals("page-1", request.headers[HERMES_SESSION_TOKEN_HEADER])
            assertNull(request.headers["Authorization"])
        } finally {
            server.close()
        }
    }

    @Test
    fun noCredentialSendsNeitherHeader() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(jsonResponse())
            val client = HermesApiClient(
                baseUrl = server.url("/"),
                client = OkHttpClient(),
                credentialProvider = { null },
            )

            client.profilesActive()

            val request = server.takeRequest()
            assertTrue(request.headers["Authorization"] == null)
            assertTrue(request.headers[HERMES_SESSION_TOKEN_HEADER] == null)
        } finally {
            server.close()
        }
    }

    @Test
    fun theCredentialIsReadPerRequestSoARefreshReachesExistingClients() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(jsonResponse())
            server.enqueue(jsonResponse())
            var credential: ServerCredential? = ServerCredential.Bearer("access-1")
            val client = HermesApiClient(
                baseUrl = server.url("/"),
                client = OkHttpClient(),
                credentialProvider = { credential },
            )

            client.profilesActive()
            credential = ServerCredential.Bearer("access-2")
            client.profilesActive()

            assertEquals("Bearer access-1", server.takeRequest().headers["Authorization"])
            assertEquals("Bearer access-2", server.takeRequest().headers["Authorization"])
        } finally {
            server.close()
        }
    }

    private fun jsonResponse(): MockResponse =
        MockResponse.Builder()
            .code(200)
            .addHeader("Content-Type", "application/json")
            .body("{}")
            .build()
}
