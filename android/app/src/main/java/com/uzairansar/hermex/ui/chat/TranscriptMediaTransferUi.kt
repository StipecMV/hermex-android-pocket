package com.uzairansar.hermex.ui.chat

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.core.model.TranscriptMediaReference
import com.uzairansar.hermex.core.network.HermesTemporaryFile
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexIconButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Downloads a Hermes video original to its temp file, then copies that file to the document the
 * user picked. Mirrors iOS `TranscriptMediaExportSupport.videoFile(for:named:)` + `fileExporter`
 * (#571): the bytes never pass through memory and the name is the attachment's own.
 */
@Composable
internal fun TranscriptMediaOriginalDownloadButton(
    reference: TranscriptMediaReference,
    name: String? = null,
    loadOriginal: suspend () -> HermesTemporaryFile,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val target = remember(reference.id, name) {
        TranscriptMediaExportSupport.videoFile(reference, name)
    }
    var pendingFile by remember(reference.id, name) { mutableStateOf<HermesTemporaryFile?>(null) }
    var isLoading by remember(reference.id, name) { mutableStateOf(false) }
    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(target.mimeType),
    ) { uri ->
        val file = pendingFile
        pendingFile = null
        if (uri != null && file != null) {
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                            file.file.inputStream().use { input -> input.copyTo(output) }
                        } ?: error("Could not open the selected file.")
                    }.isSuccess
                }
                Toast.makeText(
                    context,
                    if (saved) "Download complete" else context.localizedString("Download Failed"),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
    val downloadLabel = label ?: localizedString("Download")
    HermexIconButton(
        label = downloadLabel,
        symbol = if (isLoading) "…" else "↓",
        enabled = enabled && !isLoading,
        onClick = {
            scope.launch {
                isLoading = true
                val file = try {
                    loadOriginal()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Throwable) {
                    null
                } finally {
                    isLoading = false
                }
                if (file == null) {
                    Toast.makeText(
                        context,
                        context.localizedString("Could not load media."),
                        Toast.LENGTH_SHORT,
                    ).show()
                    return@launch
                }
                pendingFile = file
                createDocument.launch(target.filename)
            }
        },
        modifier = modifier.size(38.dp),
    )
}

/** Saves an already-downloaded video original to the gallery by streaming its file (#571). */
internal fun saveTranscriptMediaVideoFileToGallery(
    context: Context,
    reference: TranscriptMediaReference,
    file: java.io.File,
): String = runCatching {
    val resolver = context.contentResolver
    val extension = file.extension.ifBlank { reference.fileExtension ?: "mp4" }
    val fileName = file.name.takeIf { it.isNotBlank() }
        ?: reference.exportFilename(extension)
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
        put(
            MediaStore.MediaColumns.MIME_TYPE,
            when (extension.lowercase()) {
                "mov" -> "video/quicktime"
                "m4v" -> "video/x-m4v"
                "webm" -> "video/webm"
                else -> "video/mp4"
            },
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/Hermex")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
    }
    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        ?: error("Gallery did not create a video entry.")
    try {
        resolver.openOutputStream(uri)?.use { output ->
            file.inputStream().use { input -> input.copyTo(output) }
        } ?: error("Could not open gallery item.")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        "Video saved to gallery."
    } catch (error: Throwable) {
        runCatching { resolver.delete(uri, null, null) }
        throw error
    }
}.getOrElse { error ->
    "Could not save video: ${error.localizedMessage ?: "Unknown error."}"
}
