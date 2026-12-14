package com.uzairansar.hermex.data.transport

/**
 * The host's answer to one `file.attach` write (iOS `HermesGateway.send`'s reply path).
 *
 * The transport layer names the answer only; what the composer shows for it is the chat's
 * decision (`AttachmentAttachPolicy.errorMessage`), so nothing here knows about screens.
 */
sealed interface FileAttachReply {
    /**
     * The host registered the stored file with the session. [refText] is the host's
     * one-line `@file:` reference the caller appends to the prompt verbatim (iOS
     * `BotAttachmentUpload.fileAttach`'s reply), and [path] the host path it names.
     * Both are nil where an older host answered with a bare acknowledgement.
     */
    data class Accepted(val refText: String? = null, val path: String? = null) : FileAttachReply

    /** The host refused the call; [code] is its JSON-RPC error code (`4001` for a bad key set). */
    data class Refused(val code: Int?, val message: String? = null) : FileAttachReply

    /** The socket could not carry the call: closed, or no session attached. */
    data object Unavailable : FileAttachReply
}
