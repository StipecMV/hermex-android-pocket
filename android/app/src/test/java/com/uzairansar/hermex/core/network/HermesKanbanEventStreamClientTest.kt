package com.uzairansar.hermex.core.network

import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Hermes plugin WebSocket (#532): plain JSON `{events, cursor}` frames decoded by
 * `decodeSocketFrame`, and the upgrade carrying the single-use ws-ticket at
 * `/api/plugins/kanban/events`.
 */
class HermesKanbanEventStreamClientTest {
    @Test
    fun socketFrameDecodesEventsAndDistinguishesIgnoredFromMalformed() {
        val frame = KanbanStreamFrameDecoder.decodeSocketFrame(
            """{"events":[{"id":9,"task_id":"CARD-1","kind":"updated","future":true}],"cursor":9}""",
        )
        assertTrue(frame is KanbanStreamFrame.Events)
        frame as KanbanStreamFrame.Events
        assertEquals(9, frame.cursor)
        assertEquals(null, frame.frameId)
        assertEquals("CARD-1", frame.events.single().cardId)
        assertEquals(9, frame.events.single().eventId)

        assertEquals(KanbanStreamFrame.Ignored, KanbanStreamFrameDecoder.decodeSocketFrame("{}"))
        assertEquals(KanbanStreamFrame.Malformed, KanbanStreamFrameDecoder.decodeSocketFrame("not-json"))
        assertEquals(KanbanStreamFrame.Malformed, KanbanStreamFrameDecoder.decodeSocketFrame("""{"events":[]}"""))
        assertEquals(KanbanStreamFrame.Malformed, KanbanStreamFrameDecoder.decodeSocketFrame("""{"cursor":4}"""))
        assertEquals(KanbanStreamFrame.Malformed, KanbanStreamFrameDecoder.decodeSocketFrame("""{"events":[],"cursor":-1}"""))
    }

    @Test
    fun streamMintsTicketIntoPluginSocketUpgradeAndEmitsEvents() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(
                                """{"events":[{"id":9,"task_id":"CARD-1","kind":"updated","unknown":true}],"cursor":9}""",
                            )
                        }
                    },
                )
                .build(),
        )
        server.start()
        try {
            var minted = 0
            val client = HermesKanbanEventStreamingClient(
                baseUrl = server.url("/"),
                client = OkHttpClient(),
                customHeaders = { emptyList() },
                mintTicket = {
                    minted += 1
                    "ticket-1"
                },
            )

            val frame = withTimeout(5_000) {
                client.stream(server.url("/api/plugins/kanban/events?board=release&since=4")).first()
            }

            assertTrue("expected events frame, got $frame", frame is KanbanStreamFrame.Events)
            frame as KanbanStreamFrame.Events
            assertEquals(9, frame.cursor)
            assertEquals("CARD-1", frame.events.single().cardId)
            assertEquals(1, minted)
            val upgrade = server.takeRequest()
            assertEquals("/api/plugins/kanban/events", upgrade.url.encodedPath)
            assertEquals("release", upgrade.url.queryParameter("board"))
            assertEquals("4", upgrade.url.queryParameter("since"))
            assertEquals("ticket-1", upgrade.url.queryParameter("ticket"))
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun streamClosesWithTheMintingFailureWhenNoTicketCanBeMinted() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val client = HermesKanbanEventStreamingClient(
                baseUrl = server.url("/"),
                client = OkHttpClient(),
                customHeaders = { emptyList() },
                mintTicket = { throw IOException("ws-ticket unavailable") },
            )

            val error = runCatching {
                withTimeout(5_000) {
                    client.stream(server.url("/api/plugins/kanban/events?board=release&since=4")).first()
                }
            }.exceptionOrNull()

            assertTrue("expected the mint failure, got $error", error is IOException)
            assertEquals(0, server.requestCount)
        } finally {
            runCatching { server.close() }
        }
    }
}
