package com.uzairansar.hermex.core.network

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** `GET /api/provider/quota` (#415/#433, iOS `APIClient+ProviderQuota.swift`). */
class ProviderQuotaClientTest {

    @Test
    fun `the quota read sends the provider and optional refresh flag`() {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body(
                        """
                        {"ok":true,"provider":"openrouter","display_name":"OpenRouter","status":"available",
                         "quota":{"limit_remaining":0,"usage":10.0296785,"limit":10}}
                        """.trimIndent(),
                    )
                    .build(),
            )
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"ok":true,"provider":"openai-codex","status":"unsupported","supported":false}""")
                    .build(),
            )
            runBlocking {
                val client = HermesApiClient(server.url("/"), OkHttpClient())

                val credits = client.providerQuota("openrouter", refresh = true)

                val first = server.takeRequest()
                assertEquals("GET", first.method)
                assertEquals("/api/provider/quota", first.url.encodedPath)
                assertEquals("openrouter", first.url.queryParameter("provider"))
                assertEquals("1", first.url.queryParameter("refresh"))
                assertEquals(0.0, credits.quota?.limitRemaining ?: -1.0, 0.0001)
                assertEquals(10.0296785, credits.quota?.usage ?: -1.0, 0.0001)
                assertEquals(10.0, credits.quota?.limit ?: -1.0, 0.0001)

                val unsupported = client.providerQuota("openai-codex")

                val second = server.takeRequest()
                assertEquals("/api/provider/quota", second.url.encodedPath)
                assertEquals("openai-codex", second.url.queryParameter("provider"))
                assertNull(second.url.queryParameter("refresh"))
                assertEquals("unsupported", unsupported.status)
                assertTrue(unsupported.quota == null)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `the endpoint keeps the configured server subpath`() {
        val url = Endpoint.ProviderQuota("anthropic").url("https://example.com/hermes/".toHttpUrl())

        assertEquals("/hermes/api/provider/quota", url.encodedPath)
        assertEquals("anthropic", url.queryParameter("provider"))
        assertNull(url.queryParameter("refresh"))
    }
}
