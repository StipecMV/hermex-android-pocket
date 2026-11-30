package com.uzairansar.hermex.core.network

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginRedirectGuardTest {
    @Test
    fun refusesToReplayARedirectBodyOnAnotherOrigin() = runBlocking {
        val server = MockWebServer()
        val elsewhere = MockWebServer()
        try {
            server.start()
            elsewhere.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(307)
                    .addHeader("Location", elsewhere.url("/api/auth/login").toString())
                    .build(),
            )

            val client = HermesApiClient(server.url("/"), OkHttpClient())
            val error = runCatching { client.login("hunter2") }.exceptionOrNull()

            assertTrue("expected ApiError.InvalidResponse, got $error", error is ApiError.InvalidResponse)
            assertTrue(
                error!!.message.orEmpty().contains("Refusing to send the password"),
            )
            assertEquals("the other origin must never be contacted", 0, elsewhere.requestCount)
        } finally {
            server.close()
            elsewhere.close()
        }
    }

    @Test
    fun stillFollowsASameOriginRedirect() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(307)
                    .addHeader("Location", server.url("/api/auth/login/").toString())
                    .build(),
            )
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"ok":true}""")
                    .build(),
            )

            val client = HermesApiClient(server.url("/"), OkHttpClient())
            val response = client.login("hunter2")

            assertEquals(true, response.ok)
            assertEquals(2, server.requestCount)
        } finally {
            server.close()
        }
    }
}
