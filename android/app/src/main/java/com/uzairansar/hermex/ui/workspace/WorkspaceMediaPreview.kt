package com.uzairansar.hermex.ui.workspace

import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.os.ParcelFileDescriptor
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexPillButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.min

/// Native Android stand-ins for the iOS Quick Look previews (`QuickLookFileView`,
/// `HermesMobile/Features/Shared/QuickLookFilePreview.swift`): PDF through Android's
/// `PdfRenderer`, audio and video through `MediaPlayer` / `VideoView`.
/// No third-party viewer dependency is added.

/** Writes the previewed bytes to a cache file so a platform renderer can open it by path. */
internal fun writeWorkspacePreviewFile(
    cacheDir: File,
    path: String,
    bytes: ByteArray,
): File {
    val directory = File(cacheDir, "workspace-preview").apply { mkdirs() }
    val rawName = WorkspaceFilePreviewPolicy.displayName(path)
    val safeName = rawName
        .replace(Regex("[^A-Za-z0-9._-]+"), "_")
        .trim('.', '_', '-')
        .take(64)
        .ifBlank { "preview" }
    val file = File(directory, safeName)
    file.writeBytes(bytes)
    return file
}

@Composable
internal fun WorkspacePdfPreview(
    bytes: ByteArray,
    path: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var error by remember(path, bytes) { mutableStateOf(false) }
    val pages by produceState<List<ImageBitmap>?>(initialValue = null, bytes) {
        value = withContext(Dispatchers.IO) {
            renderWorkspacePdfPages(context.cacheDir, path, bytes)
        }
        if (value == null) error = true
    }
    val rendered = pages
    when {
        rendered != null -> LazyColumn(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(rendered.size) { index ->
                Image(
                    bitmap = rendered[index],
                    contentDescription = WorkspaceFilePreviewPolicy.displayName(path),
                    modifier = Modifier.fillMaxWidth(),
                    contentScale = ContentScale.Fit,
                )
            }
        }
        error -> WorkspacePreviewUnavailableMessage(
            message = localizedString("Preview is not available for this file type."),
            modifier = modifier,
        )
        else -> Unit
    }
}

private fun renderWorkspacePdfPages(
    cacheDir: File,
    path: String,
    bytes: ByteArray,
): List<ImageBitmap>? {
    var file: File? = null
    return try {
        val written = writeWorkspacePreviewFile(cacheDir, path, bytes).also { file = it }
        ParcelFileDescriptor.open(written, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                (0 until renderer.pageCount).mapNotNull { index ->
                    renderer.openPage(index).use { page ->
                        val scale = min(
                            MAX_PDF_PAGE_DIMENSION / page.width.coerceAtLeast(1).toFloat(),
                            MAX_PDF_PAGE_DIMENSION / page.height.coerceAtLeast(1).toFloat(),
                        ).coerceAtMost(MAX_PDF_PAGE_SCALE)
                        val width = (page.width * scale).toInt().coerceAtLeast(1)
                        val height = (page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = android.graphics.Bitmap.createBitmap(
                            width,
                            height,
                            android.graphics.Bitmap.Config.ARGB_8888,
                        )
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap.asImageBitmap()
                    }
                }
            }
        }
    } catch (_: Throwable) {
        null
    } finally {
        runCatching { file?.delete() }
    }
}

@Composable
internal fun WorkspaceAudioPreview(
    bytes: ByteArray,
    path: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var isPlaying by remember(path, bytes) { mutableStateOf(false) }
    var isReady by remember(path, bytes) { mutableStateOf(false) }
    var failed by remember(path, bytes) { mutableStateOf(false) }
    var player by remember(path, bytes) { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(path, bytes) {
        val file = runCatching { writeWorkspacePreviewFile(context.cacheDir, path, bytes) }.getOrNull()
        val mediaPlayer = file?.let { written ->
            runCatching {
                MediaPlayer().apply {
                    setDataSource(written.absolutePath)
                    setOnPreparedListener { isReady = true }
                    setOnCompletionListener { mp ->
                        isPlaying = false
                        runCatching { mp.seekTo(0) }
                    }
                    setOnErrorListener { _, _, _ ->
                        failed = true
                        isPlaying = false
                        true
                    }
                    prepareAsync()
                }
            }.getOrNull()
        }
        if (mediaPlayer == null) failed = true
        player = mediaPlayer
        onDispose {
            runCatching {
                mediaPlayer?.stop()
                mediaPlayer?.release()
            }
            runCatching { file?.delete() }
            player = null
        }
    }
    if (failed) {
        WorkspacePreviewUnavailableMessage(
            message = localizedString("Preview is not available for this file type."),
            modifier = modifier,
        )
        return
    }
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HermexPillButton(
            label = if (isPlaying) localizedString("Pause") else localizedString("Resume"),
            onClick = {
                val current = player ?: return@HermexPillButton
                if (!isReady) return@HermexPillButton
                if (isPlaying) {
                    runCatching { current.pause() }
                    isPlaying = false
                } else {
                    runCatching { current.start() }
                    isPlaying = true
                }
            },
            enabled = isReady,
            filled = true,
        )
    }
}

@Composable
internal fun WorkspaceVideoPreview(
    bytes: ByteArray,
    path: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var failed by remember(path, bytes) { mutableStateOf(false) }
    var videoView by remember(path, bytes) { mutableStateOf<VideoView?>(null) }
    DisposableEffect(path, bytes) {
        val file = runCatching { writeWorkspacePreviewFile(context.cacheDir, path, bytes) }.getOrNull()
        onDispose {
            runCatching { videoView?.stopPlayback() }
            videoView = null
            runCatching { file?.delete() }
        }
    }
    if (failed) {
        WorkspacePreviewUnavailableMessage(
            message = localizedString("Preview is not available for this file type."),
            modifier = modifier,
        )
        return
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val file = runCatching { writeWorkspacePreviewFile(ctx.cacheDir, path, bytes) }.getOrNull()
            if (file == null) {
                failed = true
                VideoView(ctx)
            } else {
                VideoView(ctx).apply {
                    val controller = MediaController(ctx)
                    controller.setAnchorView(this)
                    setMediaController(controller)
                    setOnErrorListener { _, _, _ ->
                        failed = true
                        true
                    }
                    setVideoPath(file.absolutePath)
                    setOnPreparedListener { mp ->
                        mp.isLooping = false
                        runCatching { start() }
                    }
                    videoView = this
                }
            }
        },
    )
}

@Composable
internal fun WorkspacePreviewUnavailableMessage(
    message: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(message, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
    }
}

private const val MAX_PDF_PAGE_DIMENSION = 1_600f
private const val MAX_PDF_PAGE_SCALE = 3f
