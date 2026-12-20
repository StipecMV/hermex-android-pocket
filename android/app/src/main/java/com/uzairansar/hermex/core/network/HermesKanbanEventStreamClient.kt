package com.uzairansar.hermex.core.network

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * Hermes Kanban live updates over the dashboard's bundled plugin WebSocket
 * (`/api/plugins/kanban/events`, iOS `KanbanWebSocketEventClient` +
 * `HermesREST.kanbanEventsUpgrade`). The plugin streams `{"events":[...],"cursor":N}` JSON text
 * frames; there is no SSE route and no board `hello` frame.
 *
 * The dashboard gates the upgrade with the same pair as `/api/ws` (`?ticket=` from
 * `POST /api/auth/ws-ticket`): [mintTicket] supplies one single-use ticket per connection. When
 * minting or the upgrade fails the flow closes with the error, and the screen's retry/polling
 * fallback takes over (iOS `KanbanWebSocketEventClient` retries a refused upgrade once).
 */
class HermesKanbanEventStreamingClient(
    private val baseUrl: HttpUrl,
    client: OkHttpClient,
    private val onUnauthorized: (HttpUrl) -> Unit = {},
    private val customHeaders: () -> List<CustomHeader>,
    private val mintTicket: suspend () -> String?,
) : KanbanEventStreamingClient {
    private val client: OkHttpClient = client.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(PING_INTERVAL_SECONDS, TimeUnit.SECONDS)
        .addNetworkInterceptor(ServerTransportPolicyInterceptor())
        .addNetworkInterceptor(SameOriginCustomHeaderInterceptor(baseUrl, customHeaders))
        .build()

    override fun stream(url: HttpUrl): Flow<KanbanStreamFrame> = callbackFlow {
        val ticket = try {
            mintTicket()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            close(error)
            return@callbackFlow
        }
        val socketUrl = if (ticket.isNullOrBlank()) {
            url
        } else {
            url.newBuilder().addQueryParameter("ticket", ticket).build()
        }
        val request = Request.Builder()
            .url(socketUrl)
            .get()
            .header("Accept", "application/json")
            .build()
        val webSocket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    trySend(KanbanStreamFrameDecoder.decodeSocketFrame(text))
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    trySend(KanbanStreamFrameDecoder.decodeSocketFrame(bytes.utf8()))
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(NORMAL_CLOSURE, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    close(IOException("Kanban live updates closed (HTTP $code)."))
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val code = response?.code
                    if (code == 401 && response.request.url.isSameOriginAs(baseUrl)) {
                        onUnauthorized(baseUrl)
                    }
                    close(
                        if (code != null) {
                            IOException("Kanban live updates are unavailable (HTTP $code).")
                        } else {
                            ApiError.Network(t as? IOException ?: IOException(t.message ?: t.toString()))
                        },
                    )
                }
            },
        )
        awaitClose { webSocket.cancel() }
    }

    private companion object {
        const val NORMAL_CLOSURE = 1000
        const val PING_INTERVAL_SECONDS = 25L
    }
}

private fun HttpUrl.isSameOriginAs(other: HttpUrl): Boolean =
    scheme == other.scheme && host.equals(other.host, ignoreCase = true) && port == other.port
