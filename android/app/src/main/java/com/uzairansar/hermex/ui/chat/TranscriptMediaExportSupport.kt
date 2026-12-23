package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.TranscriptMediaReference

/** The filename and MIME type a video original exports under. */
internal data class TranscriptMediaVideoExport(
    val filename: String,
    val mimeType: String,
)

/**
 * iOS `TranscriptMediaExportSupport.videoFile(for:named:)` (e70feb0a / #1942): the original video
 * exports under the attachment's own name when it has one, keeping the reference's extension
 * (defaulting to `mp4`), and travels with its video MIME type.
 */
internal object TranscriptMediaExportSupport {
    fun videoFile(
        reference: TranscriptMediaReference,
        name: String? = null,
    ): TranscriptMediaVideoExport {
        val extension = reference.fileExtension ?: "mp4"
        val filename = reference.exportFilename(extension, name)
        val mimeType = when (extension) {
            "mov" -> "video/quicktime"
            "m4v" -> "video/x-m4v"
            "webm" -> "video/webm"
            else -> "video/mp4"
        }
        return TranscriptMediaVideoExport(filename = filename, mimeType = mimeType)
    }
}
