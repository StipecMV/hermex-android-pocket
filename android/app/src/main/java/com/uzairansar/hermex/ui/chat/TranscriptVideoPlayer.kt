package com.uzairansar.hermex.ui.chat

import android.content.Context
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.uzairansar.hermex.core.network.HermesMediaFile
import java.io.IOException

/**
 * Android counterpart of iOS `AVAssetResourceLoaderDelegate` playback (#571, `HermesMediaFile`):
 * MediaPlayer asks this source for byte ranges, which are read through the signed-in Hermes HTTP
 * client. The platform's `MediaDataSource` is API 23+, under this app's minSdk 26.
 */
internal class TranscriptMediaDataSource(
    private val mediaFile: HermesMediaFile,
) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int =
        mediaFile.readRange(position, buffer, offset, size)

    override fun getSize(): Long = mediaFile.totalBytes ?: -1L

    override fun close() {
        // The preview owns the handle; its cleanup ends the stream, so a recreated surface can
        // keep reading the same ranges (#571).
    }
}

@Composable
internal fun TranscriptVideoStreamingPlayer(
    mediaFile: HermesMediaFile,
    onFailure: (Throwable?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestOnFailure by rememberUpdatedState(onFailure)
    var surface by remember(mediaFile) { mutableStateOf<Surface?>(null) }
    AndroidView(
        factory = { context ->
            MediaSurfaceView(context) { holderSurface -> surface = holderSurface }
        },
        modifier = modifier,
        onRelease = { view -> view.clearSurfaceListener() },
    )
    val currentSurface = surface
    DisposableEffect(mediaFile, currentSurface) {
        if (currentSurface == null) {
            onDispose {}
        } else {
            val dataSource = TranscriptMediaDataSource(mediaFile)
            val player = MediaPlayer()
            try {
                player.setDataSource(dataSource)
                player.setSurface(currentSurface)
                player.setOnPreparedListener { preparedPlayer -> preparedPlayer.start() }
                player.setOnErrorListener { _, _, _ ->
                    latestOnFailure(IOException("Could not play this video."))
                    true
                }
                player.prepareAsync()
            } catch (error: Throwable) {
                latestOnFailure(error)
            }
            onDispose {
                runCatching { player.setSurface(null) }
                runCatching { player.release() }
                runCatching { dataSource.close() }
            }
        }
    }
}

private class MediaSurfaceView(
    context: Context,
    private val onSurface: (Surface?) -> Unit,
) : SurfaceView(context), SurfaceHolder.Callback {
    init {
        holder.addCallback(this)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        onSurface(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        onSurface(holder.surface)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        onSurface(null)
    }

    fun clearSurfaceListener() {
        runCatching { holder.removeCallback(this) }
        onSurface(null)
    }
}
