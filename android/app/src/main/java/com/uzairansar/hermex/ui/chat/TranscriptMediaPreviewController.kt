package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.TranscriptMediaDataClassifier
import com.uzairansar.hermex.core.model.TranscriptMediaKind
import com.uzairansar.hermex.core.model.TranscriptMediaReference
import com.uzairansar.hermex.core.model.TranscriptMediaSource
import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesMediaFile
import com.uzairansar.hermex.core.network.HermesTemporaryFile
import java.io.File
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class TranscriptMediaPreviewTarget(
    val reference: TranscriptMediaReference,
    val name: String? = null,
)

internal sealed interface TranscriptVideoSource {
    data class LocalFile(val file: File) : TranscriptVideoSource
    data class Streaming(val mediaFile: HermesMediaFile) : TranscriptVideoSource
}

internal data class TranscriptMediaPreviewState(
    /** Bytes for an image, audio clip, in-memory video, or unsupported file card. */
    val bytes: ByteArray? = null,
    /** Where a video plays from: a local temp file or a signed-in range stream. */
    val videoSource: TranscriptVideoSource? = null,
    val originalByteCount: Long? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val isPastPreviewCap: Boolean = false,
    val isTransferring: Boolean = false,
    val transferFraction: Double? = null,
    /** True while a Hermes media handle can download the original to a file. */
    val exportsOriginalFile: Boolean = false,
)

/**
 * Android counterpart of iOS `TranscriptMediaPreviewViewModel` (e70feb0a / #1942): a Hermes video
 * opens a [HermesMediaFile], probes whether the host serves byte ranges, and either streams the
 * asset or downloads the whole file as the fallback. The original export is one streamed download
 * to a temp file, shared by Save, Share, Save to Photos and playback fallback; a playback failure
 * keeps that handle alive for the original actions.
 */
internal class TranscriptMediaPreviewController(
    private val reference: TranscriptMediaReference,
    private val name: String? = null,
    private val temporaryDirectory: File,
    private val loadMediaData: suspend (TranscriptMediaReference) -> ByteArray?,
    private val openMedia: (suspend (String) -> HermesMediaFile?)? = null,
) {
    private val _state = MutableStateFlow(TranscriptMediaPreviewState())
    val state: StateFlow<TranscriptMediaPreviewState> = _state.asStateFlow()

    private var didLoad = false
    @Volatile
    private var loadGeneration = 0
    @Volatile
    private var originalGeneration = 0
    private var originalData: ByteArray? = null
    private var mediaFile: HermesMediaFile? = null
    private var originalFile: HermesTemporaryFile? = null
    private var byteVideoFile: File? = null
    private val originalMutex = Mutex()

    val exportsOriginalFile: Boolean
        get() = mediaFile != null

    suspend fun load(force: Boolean = false) {
        if (!force && didLoad) return
        loadGeneration += 1
        val generation = loadGeneration
        didLoad = true
        originalData = null
        if (force) {
            originalFile?.delete()
            originalFile = null
            val oldMedia = mediaFile
            mediaFile = null
            oldMedia?.end()
        }
        stopPlayback()
        _state.update {
            it.copy(
                bytes = null,
                videoSource = null,
                originalByteCount = null,
                errorMessage = null,
                isPastPreviewCap = false,
                exportsOriginalFile = mediaFile != null,
            )
        }

        if (!reference.isRasterImageCandidate && !reference.isVideoCandidate) {
            _state.update { it.copy(errorMessage = "Preview is not available for this media type.") }
            return
        }

        _state.update { it.copy(isLoading = true, errorMessage = null) }
        try {
            val source = reference.source
            if (reference.isVideoCandidate && source is TranscriptMediaSource.LocalPath && openMedia != null) {
                val media = openMedia(source.path)
                    ?: throw ApiError.InvalidResponse("This media is not available.")
                media.onRefusal = { error ->
                    if (mediaFile === media && _state.value.videoSource is TranscriptVideoSource.Streaming) {
                        playbackFailed(error)
                    }
                }
                mediaFile = media
                _state.update { it.copy(exportsOriginalFile = true) }
                val servesRanges = media.servesRanges()
                if (generation != loadGeneration) return
                if (servesRanges) {
                    _state.update {
                        it.copy(
                            videoSource = TranscriptVideoSource.Streaming(media),
                            originalByteCount = media.totalBytes,
                        )
                    }
                } else {
                    val file = originalVideo()
                    if (generation != loadGeneration) return
                    _state.update {
                        it.copy(
                            videoSource = TranscriptVideoSource.LocalFile(file.file),
                            originalByteCount = file.file.length(),
                        )
                    }
                }
                return
            }

            val data = loadMediaData(reference)
                ?: throw ApiError.InvalidResponse("Could not load media.")
            if (generation != loadGeneration) return
            originalData = data
            _state.update { it.copy(bytes = data, originalByteCount = data.size.toLong()) }

            if (reference.isVideoCandidate) {
                val file = writeTemporaryVideoFile(data)
                if (generation != loadGeneration) {
                    runCatching { file.delete() }
                    return
                }
                byteVideoFile = file
                _state.update { it.copy(videoSource = TranscriptVideoSource.LocalFile(file)) }
            } else if (
                reference.isExtensionlessRemoteMediaCandidate &&
                TranscriptMediaDataClassifier.resolvedKind(reference, data) == TranscriptMediaKind.Audio
            ) {
                // The audio player reads these bytes directly; no player file is needed.
            } else if (
                reference.isExtensionlessRemoteMediaCandidate &&
                TranscriptMediaDataClassifier.resolvedKind(reference, data) == TranscriptMediaKind.Video
            ) {
                val file = writeTemporaryVideoFile(data)
                if (generation != loadGeneration) {
                    runCatching { file.delete() }
                    return
                }
                byteVideoFile = file
                _state.update { it.copy(videoSource = TranscriptVideoSource.LocalFile(file)) }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (generation != loadGeneration) return
            stopPlayback()
            val pastCap = mediaFile == null && error is ApiError.ResponseTooLarge
            _state.update {
                it.copy(
                    errorMessage = error.message ?: "Could not load media.",
                    isPastPreviewCap = pastCap,
                )
            }
        } finally {
            if (generation == loadGeneration) {
                _state.update { it.copy(isLoading = false) }
            }
        }
    }

    /**
     * Downloads the original to a temp file under the attachment's name (iOS `originalVideo()`).
     * Concurrent callers share the one transfer; closing the preview ends it and refuses its file.
     */
    suspend fun originalVideo(): HermesTemporaryFile {
        originalFile?.let { return it }
        return originalMutex.withLock {
            originalFile?.let { return@withLock it }
            val generation = originalGeneration
            val media = mediaFile ?: throw ApiError.InvalidResponse("This media is not available.")
            val target = TranscriptMediaExportSupport.videoFile(reference, name)
            _state.update { it.copy(isTransferring = true, transferFraction = null) }
            try {
                val file = media.download(target.filename, temporaryDirectory) { fraction ->
                    if (originalGeneration == generation) {
                        _state.update {
                            it.copy(transferFraction = max(it.transferFraction ?: 0.0, fraction))
                        }
                    }
                }
                if (originalGeneration != generation) {
                    file.delete()
                    throw CancellationException()
                }
                originalFile = file
                file
            } finally {
                if (originalGeneration == generation) {
                    _state.update { it.copy(isTransferring = false, transferFraction = null) }
                }
            }
        }
    }

    /** A playback failure shows the error while the original download stays available. */
    fun playbackFailed(error: Throwable?) {
        loadGeneration += 1
        stopPlayback()
        _state.update {
            it.copy(
                isLoading = false,
                errorMessage = error?.message ?: "Could not load media.",
            )
        }
    }

    fun cleanupTemporaryFiles() {
        loadGeneration += 1
        originalGeneration += 1
        byteVideoFile?.let { runCatching { it.delete() } }
        byteVideoFile = null
        originalFile?.delete()
        originalFile = null
        val endedMedia = mediaFile
        mediaFile = null
        endedMedia?.end()
        originalData = null
        _state.update {
            it.copy(
                bytes = null,
                videoSource = null,
                originalByteCount = null,
                isLoading = false,
                isTransferring = false,
                transferFraction = null,
                exportsOriginalFile = false,
            )
        }
    }

    private fun stopPlayback() {
        byteVideoFile?.let { runCatching { it.delete() } }
        byteVideoFile = null
        mediaFile?.stopStreaming()
        _state.update { it.copy(videoSource = null) }
    }

    private suspend fun writeTemporaryVideoFile(data: ByteArray): File = withContext(Dispatchers.IO) {
        if (!temporaryDirectory.exists()) temporaryDirectory.mkdirs()
        File.createTempFile(
            "hermex-transcript-video-",
            ".${reference.videoFileExtension}",
            temporaryDirectory,
        ).also { it.writeBytes(data) }
    }
}
