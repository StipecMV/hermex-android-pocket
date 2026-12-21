package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.UploadResponse
import com.uzairansar.hermex.transport.HermesMethod
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The `file.attach` contract (iOS 2.2.0 `BotAttachmentUpload.fileAttach`, issue #5).
 *
 * The host stores the bytes first — `POST /api/upload` already returns the absolute path and the
 * type it read — and `file.attach` only registers that stored file with the session. Its params
 * are exactly [PATH] and [MIME]: the host refuses any other key (a filename, a size, a session
 * id) with error [REFUSED_CODE]. That exact map is what [params] builds, and the only function
 * that may build it.
 *
 * Nothing here touches Compose: [errorMessage] and [afterAttachmentAttachFailure] are the
 * composer-error side of a failed upload or a refused attach, and neither touches the draft
 * (iOS keeps the typed text through a failed attachment, #1695).
 */
internal object AttachmentAttachPolicy {
    const val METHOD: String = HermesMethod.FileAttach

    const val PATH = "path"
    const val MIME = "mime"

    /** Error the host answers a `file.attach` that carries any key outside [KEYS]. */
    const val REFUSED_CODE = 4001

    /** The only keys a `file.attach` may carry. */
    val KEYS: Set<String> = setOf(PATH, MIME)

    /** What the host reads a file as when its upload reply named no type. */
    const val DEFAULT_MIME = "application/octet-stream"

    private val WINDOWS_ABSOLUTE = Regex("[A-Za-z]:[\\\\/].*")

    /** The exact params map: `path` and `mime`, never a third key. */
    fun params(path: String, mime: String): JsonObject = buildJsonObject {
        put(PATH, path)
        put(MIME, mime)
    }

    /**
     * The params for an upload reply, or null when it named no usable host path. iOS
     * `BotAttachmentUpload.verifiedPath` accepts a POSIX path or a Windows drive path, one line,
     * and nothing else; the type falls back to [DEFAULT_MIME] exactly as `send` does.
     */
    fun params(upload: UploadResponse): JsonObject? {
        val path = upload.path?.trim().orEmpty()
        val mime = upload.mime?.trim().orEmpty()
        if (!isHostAbsolute(path)) return null
        if (path.any { it == '\n' || it == '\r' || it == '\u0000' }) return null
        return params(path, mime.ifEmpty { DEFAULT_MIME })
    }

    /** Whether [path] is absolute on the host: `/…`, or a Windows host's `C:\…` / `C:/…`. */
    fun isHostAbsolute(path: String): Boolean =
        path.startsWith("/") || WINDOWS_ABSOLUTE.matches(path)

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "tif", "tiff",
    )

    /**
     * Whether a picked file is a photo the Hermes host stores through `/api/chat/image-upload`.
     * The picker's MIME type is the first signal; a provider that leaves it out still names an
     * image by its extension, as iOS `UTType(filenameExtension:)` does (#545).
     */
    fun isImage(mimeType: String?, filename: String?): Boolean {
        val mime = mimeType?.trim()?.lowercase().orEmpty()
        if (mime.startsWith("image/")) return true
        val extension = filename?.substringAfterLast('.', "")?.trim()?.lowercase().orEmpty()
        return extension in IMAGE_EXTENSIONS
    }

    /** The composer error a failed upload or a refused attach leaves on screen (#5). */
    fun errorMessage(failure: HostAttachmentFailure): String = when (failure) {
        HostAttachmentFailure.UploadFailed -> "The attachment did not upload. Tap Retry to try again."
        HostAttachmentFailure.Unreadable -> "The server did not return a host path for this attachment. Remove it and select it again."
        is HostAttachmentFailure.Refused -> "The host refused the attachment (${failure.code ?: "no code"}). Tap Retry to try again."
        HostAttachmentFailure.Unavailable -> "Connect to the server to attach a file."
    }
}

/**
 * The composer state after a failed attach: the error surface fills in and the draft stays
 * byte-for-byte what the user typed. [uploadsInFlight] and [pendingLocalUploadCount] are the
 * counts the caller just recomputed, because a failed attach keeps the cached file for Retry.
 */
internal fun ChatUiState.afterAttachmentAttachFailure(
    failure: HostAttachmentFailure,
    uploadsInFlight: Int,
    pendingLocalUploadCount: Int,
): ChatUiState = copy(
    error = AttachmentAttachPolicy.errorMessage(failure),
    attachmentUploadsInFlight = uploadsInFlight,
    pendingLocalUploadCount = pendingLocalUploadCount,
)

/** Why an attachment never reached the session, as `file.attach` sees it. */
internal sealed interface HostAttachmentFailure {
    /** `POST /api/upload` threw or replied with an error. */
    data object UploadFailed : HostAttachmentFailure

    /** The upload reply named no absolute host path (iOS `verifiedPath`). */
    data object Unreadable : HostAttachmentFailure

    /** The socket could not carry the call: not open, or not attached to a session. */
    data object Unavailable : HostAttachmentFailure

    /** `file.attach` was rejected; [code] is the host's error code, [message] its text. */
    data class Refused(val code: Int?, val message: String? = null) : HostAttachmentFailure
}
