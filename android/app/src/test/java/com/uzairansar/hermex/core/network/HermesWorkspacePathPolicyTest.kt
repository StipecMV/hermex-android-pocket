package com.uzairansar.hermex.core.network

import com.uzairansar.hermex.core.model.FileResponse
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesWorkspacePathPolicyTest {
    @Test
    fun trailingWhitespaceIsRefusedBeforeAnyRequestOnAHermesHost() = runBlocking {
        assertTrue(HermesWorkspacePathPolicy.hostWouldTrim("report.txt "))
        assertTrue(HermesWorkspacePathPolicy.hostWouldTrim("report.txt\u001F"))
        assertTrue(HermesWorkspacePathPolicy.hostWouldTrim("report.txt\u00A0"))
        assertFalse(HermesWorkspacePathPolicy.hostWouldTrim(" draft/ report.txt"))
        assertFalse(HermesWorkspacePathPolicy.hostWouldTrim("report.txt"))

        val server = MockWebServer()
        try {
            server.start()
            val client = HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true })
            val failures = listOf("report.txt ", "report.txt\u001F").map { path ->
                runCatching { client.file("s1", path) }.exceptionOrNull()
            }
            assertEquals(listOf(ApiError.InvalidResponse::class.java, ApiError.InvalidResponse::class.java),
                failures.map { it?.javaClass })
            val rawFailure = runCatching { client.rawFile("s1", "report.txt ") }.exceptionOrNull()
            assertTrue(rawFailure is ApiError.InvalidResponse)
            assertEquals(0, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun webuiStillAcceptsAnExactPathWithTrailingSpace() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                mockwebserver3.MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"path\":\"report.txt \",\"content\":\"ok\"}")
                    .build(),
            )
            val client = HermesApiClient(server.url("/"), OkHttpClient())
            val response: FileResponse = client.file("s1", "report.txt ")
            assertEquals("report.txt ", response.path)
            assertEquals("report.txt ", server.takeRequest().url.queryParameter("path"))
        } finally {
            server.close()
        }
    }
}
