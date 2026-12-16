package com.uzairansar.hermex.core.auth

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * The loopback receiver for one browser sign-in, ported from iOS
 * `HermesLoopbackListener` (HermesMobile v2.2.0): binds `127.0.0.1` on an ephemeral port,
 * keeps the first `GET /callback` whose `state` matches, and answers every callback with
 * `302 <bounce>` (iOS uses `hermexsignin://done` to close its sheet). The code is set before
 * the bounce goes out.
 */
class HermesLoopbackListener(
    private val bounce: String,
    private val state: String,
) {
    private val lock = Any()
    private var listener: ServerSocket? = null
    private var worker: Thread? = null

    /** The code from the first callback carrying the expected `state`; null until one arrives. */
    @Volatile
    var code: String? = null
        private set

    /** Binds loopback on an ephemeral port and returns it once the listener is ready. */
    @Throws(IOException::class)
    fun start(): Int {
        val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        listener = socket
        worker = thread(isDaemon = true, name = "hermex-browser-signin-loopback") {
            acceptLoop(socket)
        }
        return socket.localPort
    }

    fun stop() {
        val socket = listener
        listener = null
        runCatching { socket?.close() }
        worker?.interrupt()
        worker = null
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val connection = try {
                socket.accept()
            } catch (_: IOException) {
                break
            }
            runCatching { connection.use(::handle) }
        }
    }

    private fun handle(connection: Socket) {
        connection.soTimeout = REQUEST_READ_TIMEOUT_MILLIS
        val input = connection.getInputStream()
        val buffered = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        var target: String? = null
        while (target == null && buffered.size() < REQUEST_LINE_LIMIT) {
            val read = try {
                input.read(buffer)
            } catch (_: IOException) {
                -1
            }
            if (read < 0) break
            buffered.write(buffer, 0, read)
            target = requestTarget(buffered.toByteArray())
        }
        val response = if (target == null) {
            NOT_FOUND_RESPONSE
        } else {
            handleTarget(target)
        }
        val output = connection.getOutputStream()
        output.write(response.toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun handleTarget(target: String): String {
        val url = "http://127.0.0.1$target".toHttpUrlOrNull()
        if (url?.encodedPath != "/callback") return NOT_FOUND_RESPONSE
        val stateValue = url.queryParameter("state")
        val codeValue = url.queryParameter("code")
        synchronized(lock) {
            if (code == null && stateValue == state && !codeValue.isNullOrEmpty()) {
                code = codeValue
            }
        }
        return "HTTP/1.1 302 Found\r\nLocation: $bounce\r\nCache-Control: no-store\r\n" +
            "Content-Length: 0\r\nConnection: close\r\n\r\n"
    }

    companion object {
        /** The most a request may send before its request line ends. */
        const val REQUEST_LINE_LIMIT = 16_384
        private const val REQUEST_READ_TIMEOUT_MILLIS = 5_000

        private const val NOT_FOUND_RESPONSE =
            "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"

        /** The request target of `request`'s request line (`GET <target> HTTP/1.1`), or nil until that line has ended. */
        fun requestTarget(request: ByteArray): String? {
            var end = -1
            for (index in 0 until request.size - 1) {
                if (request[index] == '\r'.code.toByte() && request[index + 1] == '\n'.code.toByte()) {
                    end = index
                    break
                }
            }
            if (end < 0) return null
            val line = String(request, 0, end, Charsets.UTF_8)
            return line.split(' ').filter { it.isNotEmpty() }.drop(1).firstOrNull() ?: "/"
        }
    }
}
