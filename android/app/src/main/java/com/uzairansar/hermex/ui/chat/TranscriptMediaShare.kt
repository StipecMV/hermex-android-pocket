package com.uzairansar.hermex.ui.chat

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.uzairansar.hermex.core.model.TranscriptMediaDataClassifier
import com.uzairansar.hermex.core.model.TranscriptMediaKind
import com.uzairansar.hermex.core.model.TranscriptMediaReference
import com.uzairansar.hermex.ui.localization.localizedString
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * iOS `18529cac` (#1697/#414): the image lightbox's Share action writes the full-size media to a
 * temporary file under its own name and opens the system share sheet, which still offers Save to
 * Files; the caller deletes the file when the sheet closes.
 *
 * Android has no `UIActivityViewController`: the equivalent is `ACTION_SEND` over a
 * `FileProvider` uri from the app's `exports/` cache directory — the one session export shares
 * from. [mimeType] and [shareFileName] are pure so the payload is asserted in a JVM test;
 * [shareTranscriptMedia] only writes the file and opens the chooser.
 */
internal object TranscriptMediaSharePolicy {
    /** The cache directory `file_paths.xml` exposes as `exports/`. */
    const val DIRECTORY = "exports"

    fun mimeType(kind: TranscriptMediaKind): String = when (kind) {
        TranscriptMediaKind.Image -> "image/*"
        TranscriptMediaKind.Audio -> "audio/*"
        TranscriptMediaKind.Video -> "video/*"
        TranscriptMediaKind.Unsupported -> "application/octet-stream"
    }

    /** The media's own name, given the extension the bytes resolve to (iOS `payload.filename`). */
    fun shareFileName(reference: TranscriptMediaReference, bytes: ByteArray): String =
        reference.exportFilename(TranscriptMediaDataClassifier.suggestedExtension(reference, bytes))
}

/**
 * Writes [bytes] under the media's own name in the share cache directory and offers the file to
 * the system share sheet. Returns the written file so the caller can delete it when the preview
 * sheet closes. Mirrors iOS `TranscriptMediaImageLightbox.shareMedia` +
 * `FileShareSheet(fileURL:)`: a failed write or a missing activity surfaces to the sheet's error
 * message through the failed [Result].
 */
internal suspend fun shareTranscriptMedia(
    context: Context,
    reference: TranscriptMediaReference,
    bytes: ByteArray,
    kind: TranscriptMediaKind,
): Result<File> = runCatching {
    val file = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, TranscriptMediaSharePolicy.DIRECTORY).apply { mkdirs() }
        File(directory, TranscriptMediaSharePolicy.shareFileName(reference, bytes)).also { it.writeBytes(bytes) }
    }
    shareTranscriptMediaFile(context, file, kind).getOrThrow()
}

/**
 * Offers an already-written media file (under the FileProvider's `exports/` cache path) to the
 * system share sheet. iOS `QuickLookTemporaryFile` + `FileShareSheet` share the downloaded
 * original directly; the caller keeps ownership of [file] until its preview closes.
 */
internal suspend fun shareTranscriptMediaFile(
    context: Context,
    file: File,
    kind: TranscriptMediaKind,
): Result<File> = runCatching {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND)
        .setType(TranscriptMediaSharePolicy.mimeType(kind))
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, context.localizedString("Share")))
    file
}

/**
 * The media's export name: its displayed name when it already carries an extension, otherwise the
 * display name made safe for a file plus [extension] (iOS `exportPayload().filename`). A sent
 * attachment's [name] takes precedence when given (#571, `videoFile(for:named:)`).
 */
internal fun TranscriptMediaReference.exportFilename(extension: String, name: String? = null): String {
    val givenName = name
        ?.substringAfterLast('/')
        ?.substringAfterLast('\\')
        ?.trim()
        ?.takeIf { it.isNotBlank() }
    val rawName = givenName ?: displayName.trim().takeIf { it.isNotBlank() } ?: "hermex-media"
    if (rawName.substringAfterLast('.', missingDelimiterValue = "").isNotBlank()) return rawName
    val stem = rawName
        .replace(Regex("[^A-Za-z0-9._-]+"), "_")
        .trim('.', '_', '-')
        .take(80)
        .ifBlank { "hermex-media" }
    return "$stem.$extension"
}
