package com.uzairansar.hermex.data.screen

import kotlinx.coroutines.channels.Channel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException

/**
 * How a stream ended, for its owner to decide what comes next.
 *
 * Port of iOS `RFBStreamEnd` (`Networking/Screen/RFBClient.swift:5-11`). Stock hosts send `4000`
 * control taken, `4001` screen gone, `4401` bad ticket and `1003` protocol error.
 */
internal sealed class RfbStreamEnd(message: String) : Exception(message) {
    /** The other end closed with this WebSocket code. */
    class Closed(val code: Int) : RfbStreamEnd("the stream closed with $code")

    /**
     * A ping went a whole keepalive period without its pong or any frame. iOS sends that ping
     * itself (`RFBClient.swift:98-111`); OkHttp exposes no ping frame, so its own `pingInterval`
     * stands in for it and a silent peer arrives here as [Closed] or a failed read instead.
     */
    data object Silent : RfbStreamEnd("the stream went silent")
}

/**
 * The socket [ScreenStream] reads. Production wraps OkHttp's [WebSocket]; tests script one.
 *
 * Port of iOS `RFBSocket` (`RFBClient.swift:13-23`), less its `ping()`: OkHttp's public
 * `WebSocket` has no ping API, so the client's `pingInterval` is the keepalive (see
 * [RfbStreamEnd.Silent]).
 */
internal interface RfbSocket {
    /**
     * One binary frame's bytes. Throws [RfbStreamEnd.Closed] when the other end closes, and an
     * [IOException] for a refused upgrade or a dropped link.
     */
    suspend fun receive(): ByteArray

    suspend fun send(bytes: ByteArray)

    /**
     * Closes the socket as a dropped link would, leaving any takeover in place. Never a clean
     * close: the host hands back on 1000/1001, and only an explicit lease release may do that.
     */
    fun close()
}

/**
 * The production socket: an OkHttp WebSocket read as a queue of binary frames.
 *
 * Port of iOS `NativeRFBSocket` (`RFBClient.swift:118-161`). A text frame is a broken stream —
 * the bridge is binary-only — and the upgrade's status is kept, so a refused ticket reads as
 * [IOException] rather than a close the session would retry as a dropped link.
 */
internal class OkHttpRfbSocket(client: OkHttpClient, url: String) : RfbSocket {
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)

    private val webSocket: WebSocket =
        client.newWebSocket(Request.Builder().url(url).build(), Listener())

    override suspend fun receive(): ByteArray {
        val result = incoming.receiveCatching()
        result.exceptionOrNull()?.let { throw it }
        return result.getOrThrow()
    }

    override suspend fun send(bytes: ByteArray) {
        if (!webSocket.send(bytes.toByteString())) throw IOException("the stream socket is closed")
    }

    override fun close() {
        webSocket.close(INTERNAL_SERVER_ERROR, null)
    }

    private inner class Listener : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            incoming.trySend(bytes.toByteArray())
        }

        /** The bridge carries binary RFB only; a text frame can't be framed, so it ends the stream. */
        override fun onMessage(webSocket: WebSocket, text: String) {
            incoming.close(RfbFailure(RfbFailure.Reason.Malformed))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(INTERNAL_SERVER_ERROR, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            incoming.close(RfbStreamEnd.Closed(code))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val refused = response?.code
            incoming.close(if (refused != null) IOException("the stream upgrade was refused ($refused)") else t)
        }
    }

    companion object {
        /** The stream `url` opens, dialled on [client]. The caller supplies the URL a ticket minted. */
        fun open(client: OkHttpClient, url: String): RfbSocket = OkHttpRfbSocket(client, url)

        /** iOS `NativeRFBSocket.close()`'s code, which the host reads as a dropped link. */
        const val INTERNAL_SERVER_ERROR = 1011
    }
}
