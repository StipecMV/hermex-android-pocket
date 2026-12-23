package com.uzairansar.hermex.core.network

import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response

/**
 * The temporary directory/file an original transfer writes to (`QuickLookTemporaryFile` in iOS,
 * #571): the file keeps its attachment name and the whole directory is removed on [delete].
 */
internal class HermesTemporaryFile(
    val file: File,
    private val ownedDirectory: File,
) {
    fun delete() {
        runCatching { file.delete() }
        runCatching { ownedDirectory.deleteRecursively() }
    }
}

/**
 * `HermesByteRange` from iOS `HermesMediaFile.swift` (e70feb0a / #1942): a 206 `Content-Range`
 * must start at the requested offset and cover the requested length, and returns the total size.
 */
internal object HermesByteRange {
    fun total(contentRange: String?, start: Long, length: Long?): Long {
        val parts = contentRange?.trim()?.split(' ', limit = 2).orEmpty()
        val span = if (parts.size == 2 && parts[0].lowercase() == "bytes") {
            parts[1].split('/', limit = 2)
        } else {
            emptyList()
        }
        val bounds = span.firstOrNull()?.split('-', limit = 2).orEmpty()
        val first = bounds.getOrNull(0)?.trim()?.toLongOrNull()
        val last = bounds.getOrNull(1)?.trim()?.toLongOrNull()
        val total = span.getOrNull(1)?.trim()?.toLongOrNull()
        if (
            span.size != 2 ||
            bounds.size != 2 ||
            first == null ||
            last == null ||
            total == null ||
            first != start ||
            first > last ||
            last >= total
        ) {
            throw ApiError.InvalidResponse("The server returned an invalid byte range.")
        }
        val expectedLast = length?.let { minOf(start + it, total) } ?: total
        if (last < expectedLast - 1) {
            throw ApiError.InvalidResponse("The server returned an invalid byte range.")
        }
        return total
    }
}

/**
 * iOS `HermesMediaFile` (e70feb0a / #1942): a Hermes video's playback reads ranges through the
 * app's signed-in HTTP client, and its original exports as a streamed file. Playback can stop
 * without ending the handle's download ability, so a playback failure still leaves the original
 * available to Save/Share.
 */
internal class HermesMediaFile(
    private val request: Request,
    fileExtension: String,
    private val api: HermesApiClient,
    private val validate: () -> Unit = {},
) {
    val fileExtension: String = fileExtension
        .lowercase()
        .filter { it in 'a'..'z' || it in '0'..'9' }
        .ifEmpty { "mp4" }

    @Volatile
    var onRefusal: ((Throwable) -> Unit)? = null

    @Volatile
    private var totalBytesValue: Long? = null

    val totalBytes: Long?
        get() = totalBytesValue

    private val lock = Any()
    private var isEnded = false
    private var streamingClosed = false
    private val allCalls = mutableSetOf<Call>()
    private val streamingCalls = mutableSetOf<Call>()

    /**
     * `bytes=0-1` probe: a 206 with a valid `Content-Range` means the host streams ranges; a 200
     * means the host cannot range (an SSH workspace) and the caller downloads the whole file.
     */
    suspend fun servesRanges(): Boolean {
        validate()
        val probe = request.newBuilder()
            .header("Range", "bytes=0-1")
            .build()
        val call = newCall(probe, streaming = false)
        try {
            val response = call.awaitMediaResponse()
            response.use { reply ->
                api.handleMediaUnauthorized(reply)
                return when (reply.code) {
                    206 -> {
                        val total = HermesByteRange.total(reply.header("Content-Range"), start = 0, length = 2)
                        totalBytesValue = total
                        validate()
                        true
                    }
                    200 -> {
                        validate()
                        false
                    }
                    else -> {
                        val body = reply.body.string().take(REFUSAL_DETAIL_LIMIT)
                        throw ApiError.Http(reply.code, body)
                    }
                }
            }
        } finally {
            releaseCall(call)
        }
    }

    /** Download the whole original to a temp directory under [name], reporting 0..1 progress. */
    suspend fun download(
        name: String,
        directory: File,
        progress: (Double) -> Unit = {},
    ): HermesTemporaryFile {
        validate()
        val file = HermesFileDownload.file(
            api = api,
            request = request,
            directory = directory,
            name = name,
            progress = progress,
            createCall = { newCall(it, streaming = false) },
            releaseCall = { releaseCall(it) },
        )
        validate()
        return file
    }

    /**
     * One synchronous range read for Android's `MediaDataSource` (the platform analogue of
     * iOS's `AVAssetResourceLoaderDelegate`). Called by MediaPlayer on a background thread.
     */
    fun readRange(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size <= 0) return 0
        if (position < 0) throw IOException("Invalid media position.")
        val total = totalBytesValue
        if (total != null && position >= total) return -1
        val requestedEnd = position + size - 1
        val last = if (total != null) minOf(requestedEnd, total - 1) else requestedEnd
        if (last < position) return -1
        val expected = (last - position + 1).toInt().coerceAtMost(size)
        val rangeRequest = request.newBuilder()
            .header("Range", "bytes=$position-$last")
            .build()
        val call = try {
            validate()
            newCall(rangeRequest, streaming = true)
        } catch (error: Throwable) {
            val failure = if (error is IOException) error else IOException(error.message, error)
            onRefusal?.invoke(failure)
            throw failure
        }
        return try {
            val response = call.execute()
            response.use { reply ->
                if (reply.code == 401) {
                    api.handleMediaUnauthorized(reply)
                }
                if (reply.code != 206) {
                    val body = reply.body.string().take(REFUSAL_DETAIL_LIMIT)
                    throw IOException("Unexpected media response ${reply.code}: $body")
                }
                HermesByteRange.total(reply.header("Content-Range"), position, expected.toLong())
                    .let { totalBytesValue = it }
                val body = reply.body.byteStream()
                var read = 0
                while (read < expected) {
                    val count = body.read(buffer, offset + read, expected - read)
                    if (count < 0) break
                    if (count == 0) continue
                    read += count
                }
                if (read == 0) -1 else read
            }
        } catch (error: CancellationException) {
            val failure = IOException("Media playback was cancelled.", error)
            onRefusal?.invoke(failure)
            throw failure
        } catch (error: Throwable) {
            val failure = if (error is IOException) error else IOException(error.message, error)
            if (!call.isCanceled()) onRefusal?.invoke(failure)
            throw failure
        } finally {
            releaseCall(call)
        }
    }

    /** Cancel the playback range reads, keeping the handle's original download usable. */
    fun stopStreaming() {
        val calls = synchronized(lock) {
            streamingClosed = true
            streamingCalls.toList().also { streamingCalls.clear() }
        }
        calls.forEach { it.cancel() }
    }

    /** End the handle: cancel every transfer and refuse further reads. */
    fun end() {
        val calls = synchronized(lock) {
            isEnded = true
            val running = allCalls.toList()
            allCalls.clear()
            streamingCalls.clear()
            running
        }
        calls.forEach { it.cancel() }
        onRefusal?.invoke(ApiError.InvalidResponse("This media is no longer available."))
    }

    private fun newCall(request: Request, streaming: Boolean): Call {
        val call = api.newMediaCall(request)
        synchronized(lock) {
            if (isEnded || (streaming && streamingClosed)) {
                call.cancel()
                throw ApiError.InvalidResponse("This media is no longer available.")
            }
            allCalls += call
            if (streaming) streamingCalls += call
        }
        return call
    }

    private fun releaseCall(call: Call) {
        synchronized(lock) {
            allCalls -= call
            streamingCalls -= call
        }
    }

    companion object {
        const val REFUSAL_DETAIL_LIMIT = 1024
    }
}

/**
 * iOS `HermesFileDownload.swift` and `HermesMediaFile.download`: stream a 200 response body to a
 * temporary file under its attachment name, with a 60 s idle timeout from the client (no whole
 * request deadline), and cancel it when the coroutine is cancelled.
 */
internal object HermesFileDownload {
    suspend fun file(
        api: HermesApiClient,
        request: Request,
        directory: File,
        name: String,
        progress: (Double) -> Unit = {},
        createCall: (Request) -> Call = { api.newMediaCall(it) },
        releaseCall: (Call) -> Unit = {},
    ): HermesTemporaryFile {
        val call = createCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            if (!continuation.isActive) {
                call.cancel()
                releaseCall(call)
                return@suspendCancellableCoroutine
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    releaseCall(call)
                    if (!continuation.isActive) return
                    val error = if (call.isCanceled()) CancellationException() else ApiError.Network(e)
                    continuation.resumeWith(Result.failure(error))
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!continuation.isActive) {
                        response.close()
                        releaseCall(call)
                        return
                    }
                    var temporary: HermesTemporaryFile? = null
                    var workingDirectory: File? = null
                    try {
                        response.use { reply ->
                            api.handleMediaUnauthorized(reply)
                            if (reply.code != 200) {
                                val body = reply.body.string().take(HermesMediaFile.REFUSAL_DETAIL_LIMIT)
                                throw ApiError.Http(reply.code, body)
                            }
                            val ownedDirectory = File(directory, "hermex-media-${UUID.randomUUID()}").apply {
                                if (!exists() && !mkdirs()) error("Could not prepare the media download.")
                            }
                            workingDirectory = ownedDirectory
                            val filename = name
                                .substringAfterLast('/')
                                .substringAfterLast('\\')
                                .takeIf { it.isNotEmpty() && it != "." && it != ".." }
                                ?: "File"
                            val destination = File(ownedDirectory, filename)
                            val total = reply.body.contentLength()
                            var lastPercent = -1
                            reply.body.byteStream().use { input ->
                                destination.outputStream().buffered().use { output ->
                                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                    var written = 0L
                                    while (true) {
                                        if (!continuation.isActive) throw CancellationException()
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        if (count == 0) continue
                                        output.write(buffer, 0, count)
                                        written += count
                                        if (total > 0) {
                                            val fraction = (written.toDouble() / total.toDouble()).coerceIn(0.0, 1.0)
                                            val percent = (fraction * 100).toInt()
                                            if (percent != lastPercent) {
                                                lastPercent = percent
                                                progress(fraction)
                                            }
                                        }
                                    }
                                }
                            }
                            if (destination.length() <= 0L) {
                                ownedDirectory.deleteRecursively()
                                throw ApiError.InvalidResponse("The server returned an empty media file.")
                            }
                            temporary = HermesTemporaryFile(destination, ownedDirectory)
                        }
                        val finished = temporary
                        if (finished == null) {
                            throw ApiError.InvalidResponse("The download did not finish.")
                        }
                        if (!continuation.isActive) {
                            finished.delete()
                        } else {
                            continuation.resumeWith(Result.success(finished))
                        }
                    } catch (error: Throwable) {
                        temporary?.delete() ?: workingDirectory?.deleteRecursively()
                        if (continuation.isActive) {
                            val failure = when {
                                error is CancellationException || call.isCanceled() -> CancellationException()
                                else -> error
                            }
                            continuation.resumeWith(Result.failure(failure))
                        }
                    } finally {
                        releaseCall(call)
                    }
                }
            })
        }
    }
}

private suspend fun Call.awaitMediaResponse(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    if (!continuation.isActive) {
        cancel()
        return@suspendCancellableCoroutine
    }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!continuation.isActive) return
            val error = if (call.isCanceled()) CancellationException() else ApiError.Network(e)
            continuation.resumeWith(Result.failure(error))
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) {
                continuation.resumeWith(Result.success(response))
            } else {
                response.close()
            }
        }
    })
}
