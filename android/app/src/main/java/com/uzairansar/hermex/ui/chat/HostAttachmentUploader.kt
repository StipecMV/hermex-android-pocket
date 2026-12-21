package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.UploadResponse
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.transport.FileAttachReply
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/**
 * One attachment's trip to the host: upload the bytes, then `file.attach` the stored path
 * (iOS `HermesChatTurnCoordinator.upload` → `BotAttachmentUpload.fileAttach`).
 *
 * The two steps are injected so the flow can be tested without a socket or a server: [upload]
 * is `ChatRepository.upload`, [attach] is the `file.attach` write. Only
 * [AttachmentAttachPolicy.params] builds the params, so a request can never gain a third key.
 * Cancellation always propagates; every other throwable becomes a [HostAttachmentFailure] so the
 * composer gets an error message instead of a crashed coroutine.
 *
 * A Hermes host's gateway Webapp has no legacy webui `/api/upload`; photos live at the host's
 * `/api/chat/image-upload` (`ChatRepository.uploadHostImage`, iOS `BotAttachmentUpload.image`).
 * When [uploadImage] is wired, an image is staged there instead of the old upload + `file.attach`
 * pair — directly when [preferImageUpload] is set for a known Webapp, or as a fallback when the
 * legacy upload fails on a host that (like hermes-agent 1.0.6) does not serve it (#545).
 */
internal class HostAttachmentUploader(
    private val upload: suspend (File, String?) -> UploadResponse,
    private val attach: suspend (JsonObject) -> HostAttachmentFailure?,
    private val uploadImage: (suspend (File, String?) -> UploadResponse?)? = null,
    private val preferImageUpload: Boolean = false,
) {
    /**
     * Uploads [file] and attaches what the host stored. [HostAttachmentResult.Attached] carries
     * the upload reply so the composer can show the chip; a failure names what went wrong.
     */
    suspend fun uploadAndAttach(file: File, mimeType: String?): HostAttachmentResult {
        val isImage = AttachmentAttachPolicy.isImage(mimeType, file.name)
        if (isImage && preferImageUpload && uploadImage != null) {
            return hostImageResult(file, mimeType, uploadImage)
        }
        val stored = try {
            upload(file, mimeType)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (isImage && uploadImage != null) return hostImageResult(file, mimeType, uploadImage)
            return HostAttachmentResult.Failed(HostAttachmentFailure.UploadFailed)
        }
        if (!stored.error.isNullOrBlank()) {
            if (isImage && uploadImage != null) return hostImageResult(file, mimeType, uploadImage)
            return HostAttachmentResult.Failed(HostAttachmentFailure.UploadFailed)
        }
        val params = AttachmentAttachPolicy.params(stored)
            ?: return HostAttachmentResult.Failed(HostAttachmentFailure.Unreadable)
        val refused = try {
            attach(params)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            HostAttachmentFailure.Unavailable
        }
        return if (refused == null) HostAttachmentResult.Attached(stored) else HostAttachmentResult.Failed(refused)
    }

    /**
     * A photo the host stores directly under its own image directory: no `file.attach` call is
     * made, because a canonical send names the stored path in `prompt.submit`'s `attachments`
     * (iOS `HermesChatTurnCoordinator.upload`). An answer without a usable host path is
     * unreadable, never staged under a relative path.
     */
    private suspend fun hostImageResult(
        file: File,
        mimeType: String?,
        uploadImage: suspend (File, String?) -> UploadResponse?,
    ): HostAttachmentResult {
        val stored = try {
            uploadImage(file, mimeType)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            null
        }
        if (stored == null || !stored.error.isNullOrBlank()) {
            return HostAttachmentResult.Failed(HostAttachmentFailure.UploadFailed)
        }
        if (AttachmentAttachPolicy.params(stored) == null) {
            return HostAttachmentResult.Failed(HostAttachmentFailure.Unreadable)
        }
        return HostAttachmentResult.Attached(stored)
    }
}

/** What [HostAttachmentUploader.uploadAndAttach] left the composer with. */
internal sealed interface HostAttachmentResult {
    /** The host accepted `file.attach`; [upload] is the stored file the chip shows. */
    data class Attached(val upload: UploadResponse) : HostAttachmentResult

    /** Nothing reached the session; the composer shows [failure] and keeps the draft. */
    data class Failed(val failure: HostAttachmentFailure) : HostAttachmentResult
}

/**
 * Wires the flow to the chat's repository: `POST /api/upload`, then `file.attach` over the
 * attached host socket. The socket call stays in `data/transport` ([ChatRepository.attachHostFile]);
 * this is the only place that turns its reply into a [HostAttachmentFailure]. Photos also get
 * the host's own `/api/chat/image-upload` route (`ChatRepository.uploadHostImage`), which a
 * gateway Webapp serves where `/api/upload` does not exist (#545).
 */
internal fun hostAttachmentUploader(
    repository: ChatRepository,
    sessionId: String,
    profileHint: String? = null,
): HostAttachmentUploader = HostAttachmentUploader(
    upload = { file, mime -> repository.upload(sessionId, file, mime) },
    attach = { params ->
        when (val reply = repository.attachHostFile(params)) {
            is FileAttachReply.Accepted -> null
            is FileAttachReply.Refused -> HostAttachmentFailure.Refused(reply.code, reply.message)
            FileAttachReply.Unavailable -> HostAttachmentFailure.Unavailable
        }
    },
    uploadImage = { file, mime -> repository.uploadHostImage(file, mime, profileHint) },
    preferImageUpload = repository.isHermesWebapp,
)
