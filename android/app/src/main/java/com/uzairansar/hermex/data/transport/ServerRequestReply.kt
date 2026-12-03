package com.uzairansar.hermex.data.transport

import kotlinx.serialization.json.JsonObject

/**
 * What a server-request answer came back with (iOS `HermesConversation.answer`'s `send` and
 * `proxy`, `Features/Hermes/HermesConversation.swift:385-427`).
 *
 * A bare response frame has no reply — its write is the answer — so the caller reads it as
 * [Replied] carrying the synthetic `{"status":"ok"}` iOS returns for a canonical host's
 * `respond(toRequest:result:)`. A call's reply is [Replied] with the host's own `result`,
 * whose `status` is `ok` or `expired` for `request.answer`.
 */
sealed interface ServerRequestReply {
    /** The host's `result` object. */
    data class Replied(val result: JsonObject) : ServerRequestReply

    /**
     * Nothing came back: the socket could not carry the write, or the host refused it. Which
     * of sent and not sent happened is unknowable, so the card warns instead of claiming one.
     */
    data object Uncertain : ServerRequestReply
}
