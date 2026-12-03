package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Retry on a failed Hermes turn's outcome row (#261), as iOS `retryHermesFailedTurn`
 * (`ChatViewModel.swift:6440-6449`) sends it: the host's own prompt again, cut at the failed
 * prompt's row, in the two steps `HermesChatTurnCoordinator.rewind` (`:995-1046`) takes on a
 * canonical host — a fenced `session.mutate {operation: "rewind"}` and then `prompt.submit`.
 *
 * This is not the dashboard's `prompt.submit` with `truncate_before_row_id`, which is
 * `HermesCall.promptRewind` and cuts and sends in one call: a canonical host has no such
 * field, and a webui host has no `session.mutate`.
 */
object HermesTurnRewind {
    /**
     * The host refused to cut that row (`HermesChatTurnCoordinator.rewind`, iOS
     * `BotSettingFailure.rejected(4018, _)`): Retry hides for it, since the same cut fails on
     * every tap (iOS `retryWasRefused`).
     */
    const val UNCUTTABLE_CODE = 4018

    /**
     * The cut: `session.mutate` with the `rewind` operation, `payload.target_message_id` the
     * host's `messages.id` of the failed turn's prompt (iOS
     * `SessionMutation.Operation.rewind.payload`).
     */
    fun mutate(fence: HermesSessionFence, targetMessageId: Int): HermesHostRequest =
        HermesHostRequest(
            method = HermesMethod.SessionMutate,
            params = HermesCalls.sessionMutate(
                profile = fence.profile,
                sessionId = fence.sessionId,
                requestId = fence.requestId,
                revision = fence.revision,
                operation = HermesCalls.MUTATION_REWIND,
                payload = buildJsonObject { put("target_message_id", targetMessageId) },
                generation = fence.generation,
            ),
        )

    /**
     * The send after the cut (iOS `engine.write(.promptSubmit(sessionID:text:fence:))`,
     * `:1010-1011`): `queued`, so a host setting never turns it into a steer or a redirect,
     * with the `submission_id` a canonical host dedupes a resent send by and the Profile that
     * fences it.
     */
    fun submit(sessionId: String, text: String, submissionId: String, profile: String?): JsonObject =
        HermesCalls.promptSubmit(
            sessionId = sessionId,
            text = text,
            submissionId = submissionId,
            fenceProfile = profile,
        )

    /** Whether the host refused this cut as one it can never take (iOS `rejected(4018, _)`). */
    fun refusesCut(code: Int?): Boolean = code == UNCUTTABLE_CODE

    /**
     * Whether the send's receipt admits a turn (iOS `BotPromptMode.send.outcome(reply,
     * canonical: true)`, `BotPromptMode.swift:47-57`): an `admission_id`, and a `status` of
     * `queued` or `started`. Any other receipt claims nothing ran.
     */
    fun admitted(reply: JsonObject): Boolean {
        (reply["admission_id"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: return false
        return when ((reply["status"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull) {
            "queued", "started" -> true
            else -> false
        }
    }
}
