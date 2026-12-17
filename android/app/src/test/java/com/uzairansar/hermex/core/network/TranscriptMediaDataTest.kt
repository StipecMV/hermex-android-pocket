package com.uzairansar.hermex.core.network

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Test

/** An empty MEDIA file saves/shares whole, while limited preview reads refuse it (#1118/#1720). */
class TranscriptMediaDataTest {
    @Test
    fun emptyMediaExportsWholeButLimitedReadRefusesIt() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(MockResponse.Builder().code(200).body("").build())
            server.enqueue(MockResponse.Builder().code(200).body("").build())

            val client = HermesApiClient(server.url("/"), OkHttpClient())
            val exported = client.media("session-1", "empty.txt", allowsEmpty = true)
            assertTrue(exported.isEmpty())

            val refused = runCatching { client.media("session-1", "empty.txt") }.exceptionOrNull()
            assertTrue(refused is ApiError.InvalidResponse)
        } finally {
            server.close()
        }
    }
}
