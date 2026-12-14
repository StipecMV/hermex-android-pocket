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
 */
internal class HostAttachmentUploader(
    private val upload: suspend (File, String?) -> UploadResponse,
    private val attach: suspend (JsonObject) -> HostAttachmentFailure?,
) {
    /**
     * Uploads [file] and attaches what the host stored. [HostAttachmentResult.Attached] carries
     * the upload reply so the composer can show the chip; a failure names what went wrong.
     */
    suspend fun uploadAndAttach(file: File, mimeType: String?): HostAttachmentResult {
        val stored = try {
            upload(file, mimeType)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return HostAttachmentResult.Failed(HostAttachmentFailure.UploadFailed)
        }
        if (!stored.error.isNullOrBlank()) return HostAttachmentResult.Failed(HostAttachmentFailure.UploadFailed)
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
 * this is the only place that turns its reply into a [HostAttachmentFailure].
 */
internal fun hostAttachmentUploader(
    repository: ChatRepository,
    sessionId: String,
): HostAttachmentUploader = HostAttachmentUploader(
    upload = { file, mime -> repository.upload(sessionId, file, mime) },
    attach = { params ->
        when (val reply = repository.attachHostFile(params)) {
            is FileAttachReply.Accepted -> null
            is FileAttachReply.Refused -> HostAttachmentFailure.Refused(reply.code, reply.message)
            FileAttachReply.Unavailable -> HostAttachmentFailure.Unavailable
        }
    },
)
