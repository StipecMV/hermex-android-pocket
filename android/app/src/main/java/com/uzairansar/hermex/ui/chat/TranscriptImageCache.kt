package com.uzairansar.hermex.ui.chat

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import com.uzairansar.hermex.core.model.TranscriptMediaReference
import com.uzairansar.hermex.core.model.TranscriptMediaSource
import com.uzairansar.hermex.core.network.ApiError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

/** The type a transcript media image loader returns; a load may throw so retries can classify it. */
internal typealias TranscriptMediaImageLoader = suspend (TranscriptMediaReference) -> ByteArray?

internal data class TranscriptMediaImageCacheKey(
    val namespace: String,
    val referenceId: String,
) {
    constructor(
        namespace: String,
        reference: TranscriptMediaReference,
    ) : this(namespace, reference.id)

    val cacheKey: String
        get() = "media|${namespace.toByteArray(Charsets.UTF_8).size}|$namespace|$referenceId"
}

internal data class TranscriptMediaImageLoadID(
    val key: TranscriptMediaImageCacheKey?,
    val attach: Int?,
)

internal object TranscriptMediaImageLoadPolicy {
    fun reusesLoadedImage(
        hasImage: Boolean,
        loadedKey: TranscriptMediaImageCacheKey?,
        key: TranscriptMediaImageCacheKey,
    ): Boolean = hasImage && loadedKey == key

    fun waitsForAttach(
        reference: TranscriptMediaReference,
        hasHermesLoader: Boolean,
        attachKey: Int?,
    ): Boolean {
        if (!hasHermesLoader || attachKey != null) return false
        return reference.source is TranscriptMediaSource.LocalPath
    }
}

/** How far a transcript row is from the viewport (iOS `ScrollReach`, #1830). */
enum class ScrollReach {
    Visible,
    Nearby,
    Far;

    companion object {
        fun of(
            frameTop: Float,
            frameBottom: Float,
            viewportTop: Float,
            viewportBottom: Float,
        ): ScrollReach {
            if (frameBottom > viewportTop && frameTop < viewportBottom) return Visible
            val margin = 2f * max(viewportBottom - viewportTop, 1f)
            if (frameBottom > viewportTop - margin && frameTop < viewportBottom + margin) return Nearby
            return Far
        }
    }
}

/**
 * Admission rule for loads that stop when the row is far away (iOS `LoadsUntilFarModifier`,
 * #1830): admit while visible, drop a load once the row is more than two screens away, and
 * keep an in-flight admission only while the same id is still near.
 */
internal object LoadsUntilFarPolicy {
    fun admission(currentId: String?, reach: ScrollReach?, id: String): String? = when (reach) {
        ScrollReach.Visible -> id
        ScrollReach.Far -> null
        ScrollReach.Nearby, null -> if (currentId == id) currentId else null
    }
}

/**
 * In-memory cache and in-flight load sharing for transcript pictures and video posters
 * (iOS `TranscriptImageCache.swift`, #1829/#1830). A transient failure (dropped connection,
 * timeout, 5xx) is retried with jittered backoff when retries are enabled; finished results are
 * cached by key alone, while in-flight loads are shared within one attach generation. Callers
 * are counted: cancelling one waiter keeps a load another row still waits for running, and the
 * load is cancelled only once no waiter remains.
 */
internal class TranscriptImageCache(
    private val retryDelaysMillis: List<Long> = listOf(500L, 2_000L, 5_000L),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val random: Random = Random.Default,
) {
    private class Flight(
        val deferred: kotlinx.coroutines.Deferred<ByteArray?>,
        val waiters: MutableSet<Any> = mutableSetOf(),
    )

    private val lock = Any()
    private val storage = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean =
            size > MAXIMUM_ENTRIES
    }
    private val inFlight = mutableMapOf<String, Flight>()

    suspend fun image(
        forKey: String,
        generation: Int? = null,
        retries: Boolean = true,
        load: suspend () -> ByteArray?,
    ): ByteArray? {
        synchronized(lock) { storage[forKey]?.let { return it } }
        val flightKey = generation?.let { "$forKey|generation:$it" } ?: forKey
        val waiter = Any()
        val flight: Flight = synchronized(lock) {
            val existing = inFlight[flightKey]
            if (existing != null) {
                existing.waiters += waiter
                existing
            } else {
                val delays = if (retries) retryDelaysMillis else emptyList()
                val deferred = scope.async {
                    val result = loadWithRetries(load, delays)
                    if (result != null) {
                        synchronized(lock) { storage[forKey] = result }
                    }
                    result
                }
                Flight(deferred = deferred, waiters = mutableSetOf(waiter)).also { inFlight[flightKey] = it }
            }
        }
        val image: ByteArray? = try {
            flight.deferred.await()
        } catch (error: CancellationException) {
            leave(flightKey, waiter, flight)
            throw error
        } catch (_: Throwable) {
            null
        }
        synchronized(lock) {
            if (inFlight[flightKey] === flight) inFlight.remove(flightKey)
            if (image != null) storage[forKey] = image
        }
        return image
    }

    private fun leave(flightKey: String, waiter: Any, flight: Flight) {
        val shouldCancel = synchronized(lock) {
            val current = inFlight[flightKey]
            if (current !== flight) {
                false
            } else {
                current.waiters.remove(waiter)
                if (current.waiters.isEmpty()) {
                    inFlight.remove(flightKey)
                    true
                } else {
                    false
                }
            }
        }
        if (shouldCancel) flight.deferred.cancel()
    }

    private suspend fun loadWithRetries(
        load: suspend () -> ByteArray?,
        delays: List<Long>,
    ): ByteArray? {
        var attempt = 0
        while (true) {
            try {
                return load()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (!isTransientLoadFailure(error) || attempt >= delays.size) return null
                val delayMillis = delays[attempt++]
                val jitter = 0.75 + random.nextDouble() * 0.5
                try {
                    delay((delayMillis * jitter).toLong().coerceAtLeast(0L))
                } catch (error: CancellationException) {
                    throw error
                }
            }
        }
    }

    companion object {
        private const val MAXIMUM_ENTRIES = 150

        val shared = TranscriptImageCache()

        fun isTransientLoadFailure(error: Throwable): Boolean = when (error) {
            is CancellationException -> false
            is ApiError.Http -> error.statusCode in 500..599
            is ApiError.Network -> isTransientCause(error.cause)
            is ApiError.Unauthorized,
            is ApiError.Decoding,
            is ApiError.InvalidResponse,
            is ApiError.ResponseTooLarge,
            is ApiError.InsecureTransport,
            -> false
            is IOException -> true
            else -> false
        }

        private fun isTransientCause(cause: Throwable?): Boolean = when (cause) {
            null -> false
            is ApiError -> isTransientLoadFailure(cause)
            is IOException -> true
            else -> false
        }
    }
}

/**
 * A video reply card's frame (iOS `TranscriptVideoPoster.swift` in `TranscriptImageCache.swift`,
 * #1822): one frame half a second in, falling back to the first frame for a shorter clip,
 * scaled to [MAXIMUM_PIXEL_SIZE] and JPEG-encoded. The clip's bytes are never kept.
 */
internal object TranscriptVideoPoster {
    const val FRAME_TIME_US = 500_000L
    const val MAXIMUM_PIXEL_SIZE = 512
    const val MAXIMUM_DOWNLOAD_BYTES = 25L * 1024L * 1024L

    fun cacheKey(forMediaKey: String): String = "poster|$forMediaKey"

    internal fun interface FrameExtractor {
        fun extract(videoFile: File, timeUs: Long, maxPixelSize: Int): ByteArray?
    }

    suspend fun posterData(
        fromVideoData: ByteArray,
        fileExtension: String,
        extractor: FrameExtractor = AndroidVideoFrameExtractor,
        temporaryDirectory: File? = null,
    ): ByteArray? = withContext(Dispatchers.IO) {
        val file = try {
            File.createTempFile(
                "transcript-poster-",
                ".${fileExtension.ifBlank { "mp4" }}",
                temporaryDirectory,
            )
        } catch (_: Throwable) {
            return@withContext null
        }
        try {
            file.writeBytes(fromVideoData)
            extractor.extract(file, FRAME_TIME_US, MAXIMUM_PIXEL_SIZE)
                ?: extractor.extract(file, 0L, MAXIMUM_PIXEL_SIZE)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { file.delete() }
        }
    }
}

private object AndroidVideoFrameExtractor : TranscriptVideoPoster.FrameExtractor {
    override fun extract(videoFile: File, timeUs: Long, maxPixelSize: Int): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoFile.absolutePath)
            val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST,
                    maxPixelSize,
                    maxPixelSize,
                )
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?.let { scaleDown(it, maxPixelSize) }
            } ?: return null
            val bitmap = if (frame.width > maxPixelSize || frame.height > maxPixelSize) {
                scaleDown(frame, maxPixelSize)
            } else {
                frame
            }
            val output = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 80, output)) return null
            output.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun scaleDown(bitmap: Bitmap, maxPixelSize: Int): Bitmap {
        val maxEdge = max(bitmap.width, bitmap.height)
        if (maxEdge <= maxPixelSize) return bitmap
        val scale = maxPixelSize.toFloat() / maxEdge
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
    }
}

internal object TranscriptMediaRemoteVideoPoster {
    suspend fun loadPoster(
        from: ByteArray,
        reference: TranscriptMediaReference,
        cacheNamespace: String,
        generation: Int?,
        cache: TranscriptImageCache = TranscriptImageCache.shared,
    ): ByteArray? {
        val mediaKey = TranscriptMediaImageCacheKey(cacheNamespace, reference).cacheKey
        val posterKey = TranscriptVideoPoster.cacheKey(mediaKey)
        return cache.image(forKey = posterKey, generation = generation, retries = false) {
            TranscriptVideoPoster.posterData(from, reference.videoFileExtension)
        }
    }
}
