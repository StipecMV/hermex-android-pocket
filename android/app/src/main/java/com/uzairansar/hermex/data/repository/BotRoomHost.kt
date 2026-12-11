package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.transport.HermesHostRequest
import kotlinx.serialization.json.JsonElement

/**
 * One room socket's answer to one call (iOS `BotTransport.call`'s result / `BotRoomFailure`).
 *
 * The line mirrors `BotModelHostReply` because the reader needs the same three facts iOS's
 * `command(_:validate:accept:)` (`BotRoomReader.swift:380-418`) does: a result to validate,
 * a refusal to describe — and, for the uncertain-outcome path, proof the call was or was not
 * written. [Unsent] is that proof's negative: the socket never became ready or nothing could
 * be written, so the call never left. A [Failed] with a [reason] is a `BotRoomFailure`
 * (`error.data.reason` is the vocabulary `authority_conflict` / `stale_generation` /
 * `room_history_expired` live in, `HermesGateway.swift:529`).
 */
sealed interface BotRoomHostReply {
    data class Answered(val result: JsonElement?) : BotRoomHostReply

    /** The host refused: its code, its machine reason and its own sentence. */
    data class Failed(
        val code: Int?,
        val reason: String? = null,
        val message: String? = null,
    ) : BotRoomHostReply

    /** The socket never became ready, or the write was refused locally: nothing was sent. */
    data object Unsent : BotRoomHostReply
}

/**
 * The wire one visible room owns (iOS `BotTransport` as `BotRoomReader.wire` uses it).
 *
 * One socket per reader, opened lazily by [open] and ended by [close] — exactly the
 * `HermesSocketBotModelCalls` lifetime (`BotClient.connect()` / `BotProfileEditor.close()`):
 * the reader claims it on open, drops it on leave, and a fresh one on reopen. Nothing here
 * throws: a socket that cannot carry the call is [BotRoomHostReply.Unsent], never a refusal
 * that never happened, so the reader can follow iOS and never resend a command whose outcome
 * it cannot prove.
 */
interface BotRoomHost {
    /** Dials the socket if it is closed and waits for `gateway.ready`; idempotent while ready. */
    suspend fun open()

    /** Writes one request and suspends for its answer; [BotRoomHostReply.Unsent] when nothing left. */
    suspend fun call(request: HermesHostRequest): BotRoomHostReply

    /** Ends the socket this host opened; the reader calls it when the screen leaves. */
    fun close()
}
