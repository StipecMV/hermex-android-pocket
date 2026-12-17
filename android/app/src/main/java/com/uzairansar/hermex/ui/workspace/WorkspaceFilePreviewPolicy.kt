package com.uzairansar.hermex.ui.workspace

/**
 * What the workspace preview does with a file, mirroring iOS `BinaryFilePreview`
 * (`HermesMobile/Features/Workspace/FileReference.swift`, v2.2.0 `BinaryFilePreview.init`).
 *
 * iOS hands [Pdf], [Audio], [Video] and [DownloadOnly] to Quick Look; Android maps each
 * to the closest native surface (PdfRenderer, MediaPlayer + VideoView) and keeps
 * [DownloadOnly] as the Quick Look fallback — downloaded under the same cap so Save As
 * and Share still work, shown as No Preview because no native viewer exists.
 */
enum class WorkspacePreviewKind {
    Text,
    Image,
    Pdf,
    Audio,
    Video,
    DownloadOnly,
    Unavailable,
}

object WorkspaceFilePreviewPolicy {
    private val rasterImageExtensions = setOf("png", "jpg", "jpeg", "gif", "webp", "ico", "bmp")

    /** iOS `BinaryFilePreview.quickLookExtensions` — downloaded (at most 25 MiB) for a preview. */
    private val quickLookExtensions = setOf(
        "aiff", "avi", "doc", "docx", "flac", "key", "m4a", "mov", "mp3", "mp4", "numbers",
        "pages", "pdf", "ppt", "pptx", "rtf", "svg", "usdz", "wav", "xls", "xlsx",
    )

    /** iOS `BinaryFilePreview.unavailableExtensions` — never downloaded to preview. */
    private val unavailableExtensions = setOf(
        "7z", "a", "bin", "bz2", "class", "db", "dmg", "dylib", "exe", "gz",
        "jar", "o", "pkg", "pyc", "rar", "sqlite", "tar", "tgz", "xz", "zip",
    )

    private val audioExtensions = setOf("aiff", "flac", "m4a", "mp3", "wav")
    private val videoExtensions = setOf("avi", "mov", "mp4")

    /** iOS `BotArtifactBuffer.maximumBytes` — the cap a Quick Look download returns without. */
    const val QUICK_LOOK_MAX_BYTES: Long = 25L * 1024L * 1024L

    fun extension(path: String?): String =
        path.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .substringAfterLast('.', missingDelimiterValue = "")
            .lowercase()

    fun displayName(path: String?): String {
        val name = path.orEmpty()
            .trimEnd('/', '\\')
            .substringAfterLast('/')
            .substringAfterLast('\\')
        return if (name.trim().isEmpty()) "Hermex File" else name
    }

    fun isRasterImage(path: String?): Boolean = extension(path) in rasterImageExtensions

    fun isMarkdown(path: String?): Boolean = extension(path) in setOf("md", "markdown", "mdown", "mkd")

    /** iOS `FilePreviewViewModel.isHTMLPath`: paths the preview renders as a web page. */
    fun isHTML(path: String?): Boolean = extension(path) in setOf("html", "htm")

    /**
     * iOS `FilePreviewView.htmlContent`: the report sheet's page for a workspace HTML file, or
     * null for a failure state when the text preview was truncated or the file is over the
     * report sheet's 25 MiB sandbox limit.
     */
    fun htmlPreviewPage(content: String?, isTruncated: Boolean): String? {
        val text = content ?: return null
        if (isTruncated) return null
        if (text.toByteArray(Charsets.UTF_8).size.toLong() > QUICK_LOOK_MAX_BYTES) return null
        return text
    }

    fun previewKind(path: String?): WorkspacePreviewKind {
        val extension = extension(path)
        if (extension in rasterImageExtensions) return WorkspacePreviewKind.Image
        if (extension in quickLookExtensions) {
            return when (extension) {
                "pdf" -> WorkspacePreviewKind.Pdf
                in audioExtensions -> WorkspacePreviewKind.Audio
                in videoExtensions -> WorkspacePreviewKind.Video
                else -> WorkspacePreviewKind.DownloadOnly
            }
        }
        if (extension in unavailableExtensions) return WorkspacePreviewKind.Unavailable
        return WorkspacePreviewKind.Text
    }

    /** iOS `BinaryFilePreview == .unavailable`: never downloaded to preview. */
    fun isKnownUnsupportedBinary(path: String?): Boolean =
        previewKind(path) == WorkspacePreviewKind.Unavailable

    /** iOS `loadsTextPreview(forPath:)`: text fetch for everything outside the image/binary kinds. */
    fun loadsTextPreview(path: String?): Boolean = previewKind(path) == WorkspacePreviewKind.Text

    /** Raw bytes load for images plus every Quick Look kind (PDF, audio, video, documents). */
    fun shouldLoadRawPreview(path: String?): Boolean = when (previewKind(path)) {
        WorkspacePreviewKind.Image,
        WorkspacePreviewKind.Pdf,
        WorkspacePreviewKind.Audio,
        WorkspacePreviewKind.Video,
        WorkspacePreviewKind.DownloadOnly,
        -> true
        WorkspacePreviewKind.Text,
        WorkspacePreviewKind.Unavailable,
        -> false
    }

    /** iOS `loadQuickLook` too-large rule: a known listing size over 25 MiB skips the download. */
    fun exceedsPreviewLimit(sizeBytes: Long?): Boolean =
        sizeBytes != null && sizeBytes > QUICK_LOOK_MAX_BYTES

    fun badgeLabel(path: String?, isDirectory: Boolean = false): String {
        if (isDirectory) return "DIR"
        return when (val extension = extension(path)) {
            "json" -> "JSON"
            "md", "markdown" -> "MD"
            "pdf" -> "PDF"
            "zip", "tar", "gz", "tgz", "7z", "rar" -> "ZIP"
            "png", "jpg", "jpeg", "gif", "webp", "ico", "bmp", "svg" -> "IMG"
            "mp3", "m4a", "wav", "aac", "flac", "ogg", "opus" -> "AUD"
            "mp4", "mov", "m4v", "webm", "mkv", "avi" -> "VID"
            "kt", "kts", "swift", "java", "js", "ts", "tsx", "jsx", "py", "rb", "go", "rs", "c", "h", "cpp", "cs" -> "CODE"
            "html", "htm", "css", "xml", "yaml", "yml" -> "DOC"
            "txt", "log" -> "TXT"
            else -> extension.uppercase().take(4).ifBlank { "FILE" }
        }
    }

    fun kindLabel(path: String?, isDirectory: Boolean = false): String {
        if (isDirectory) return "Folder"
        return when (badgeLabel(path)) {
            "IMG" -> "Image"
            "AUD" -> "Audio"
            "VID" -> "Video"
            "ZIP" -> "Archive"
            "CODE" -> "Source code"
            "DOC" -> "Document"
            "FILE" -> "File"
            else -> badgeLabel(path)
        }
    }

    fun mimeType(path: String?, isText: Boolean = false): String =
        if (isText) {
            "text/plain"
        } else {
            when (extension(path)) {
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "bmp" -> "image/bmp"
                "ico" -> "image/x-icon"
                "pdf" -> "application/pdf"
                "svg" -> "image/svg+xml"
                "aiff" -> "audio/aiff"
                "flac" -> "audio/flac"
                "m4a" -> "audio/mp4"
                "mp3" -> "audio/mpeg"
                "wav" -> "audio/wav"
                "avi" -> "video/x-msvideo"
                "mov" -> "video/quicktime"
                "mp4" -> "video/mp4"
                "doc" -> "application/msword"
                "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                "ppt" -> "application/vnd.ms-powerpoint"
                "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                "xls" -> "application/vnd.ms-excel"
                "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                "rtf" -> "application/rtf"
                "usdz" -> "model/vnd.usdz+zip"
                "zip" -> "application/zip"
                "json" -> "application/json"
                "md" -> "text/markdown"
                "html", "htm" -> "text/html"
                "css" -> "text/css"
                "js", "mjs", "cjs" -> "text/javascript"
                else -> "application/octet-stream"
            }
        }

    fun lineCount(content: String?): Int? {
        val text = content ?: return null
        if (text.isEmpty()) return 0
        return text.lineSequence().count()
    }
}
