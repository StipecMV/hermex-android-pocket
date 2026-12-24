package com.uzairansar.hermex.data.transport

import kotlinx.serialization.json.JsonObject

/**
 * The answer to one call written on the chat's host socket that expects a receipt, refusal
 * included (iOS `HermesConversation.mutate`'s `write`, whose `BotSettingFailure.rejected`
 * carries the host's code).
 *
 * Unlike [ServerRequestReply], a JSON-RPC error keeps its code: Retry's cut needs to tell a
 * host that refused *that row* (4018) from one that is merely busy, because only the first
 * hides the button (iOS `retryWasRefused`).
 */
sealed interface HostCallReply {
    /** The host's `result` object. */
    data class Replied(val result: JsonObject) : HostCallReply

    /**
     * The host answered with a JSON-RPC error: its `code` and the `data.reason` / `data.detail`
     * it carried. Nothing was applied. A fence refusal (`revision_conflict` /
     * `stale_generation`) also carries the session's fresh `data.revision` and
     * `data.execution_generation` (iOS `HermesFenceRefusal`), so one retry needs no re-read.
     */
    data class Refused(
        val code: Int? = null,
        val reason: String? = null,
        val detail: String? = null,
        val revision: Int? = null,
        val generation: Int? = null,
        /** The JSON-RPC error's own `message`, the host's wording for the refusal (#612). */
        val message: String? = null,
    ) : HostCallReply

    /**
     * Nothing came back: no session is attached, the socket cannot carry the write, or the
     * host never answered. Which of sent and not sent happened is unknowable.
     */
    data object Uncertain : HostCallReply
}
