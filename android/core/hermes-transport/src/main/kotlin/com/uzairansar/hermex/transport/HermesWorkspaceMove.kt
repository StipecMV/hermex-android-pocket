package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * A workspace move on a Hermes host (#651), as iOS `HermesChatTurnCoordinator.moveFolder` sends
 * it (`HermesChatTurnCoordinator.swift:619-631`): the canonical host takes the revision-fenced
 * `session.mutate` with `operation: "workspace"` and `payload {cwd}`
 * (`hermes-agent tui_gateway/contracts/canonical.py:89-115`,
 * `persistence/authority/runtime.py::_parse_policy`, `gateway/session_mutations.py:452-490`).
 *
 * The legacy `session.workspace.move` method stays the fallback for a host whose session is not
 * canonical; a canonical Hermes gateway answers it `-32601 unknown_method` — the literal
 * `unknown_method` banner this fix removes from the chat.
 */
object HermesWorkspaceMove {

    /** The refusal reasons that name a moved fence or write identity: one fresh-id retry may take. */
    val RETRYABLE_REASONS = setOf("revision_conflict", "stale_generation", "admission_conflict")

    /** The refusal reasons that carry the host's fresh revision/generation in `error.data`. */
    private val FRESH_FENCE_REASONS = setOf("revision_conflict", "stale_generation")

    /** The `payload` a workspace move carries (`_parse_policy`: exactly `cwd`). */
    fun payload(cwd: String): JsonObject = buildJsonObject { put("cwd", cwd) }

    /**
     * The fenced move: `session.mutate` with `operation: "workspace"` under [fence]
     * (`request_id`, `expected_revision`, `expected_generation`), the same envelope #558,
     * #563 and [HermesTurnRewind] fence their edits with.
     */
    fun mutate(fence: HermesSessionFence, cwd: String): HermesHostRequest = HermesHostRequest(
        method = HermesMethod.SessionMutate,
        params = HermesCalls.sessionMutate(
            profile = fence.profile,
            sessionId = fence.sessionId,
            requestId = fence.requestId,
            revision = fence.revision,
            operation = HermesCalls.MUTATION_WORKSPACE,
            payload = payload(cwd),
            generation = fence.generation,
        ),
    )

    /**
     * The fence one retry of a refused move may go under (as [HermesModelPick.retryFence]): the
     * host attaches the session's current `revision` and `execution_generation` to a
     * `revision_conflict` / `stale_generation` refusal ("so the client retries once without a
     * re-read", `gateway/session_controls.py:1077-1083`); an `admission_conflict` is another
     * write under the same `request_id`, so a fresh id suffices. Every retry mints a new
     * `request_id`: the host keys its receipts by it.
     */
    fun retryFence(
        fence: HermesSessionFence,
        reason: String?,
        revision: Int?,
        executionGeneration: Int?,
    ): HermesSessionFence? {
        val fresh = HermesSessionWrites.newRequestId()
        if (reason in FRESH_FENCE_REASONS) {
            if (revision == null && executionGeneration == null) return null
            return fence.copy(
                requestId = fresh,
                revision = revision ?: fence.revision,
                generation = executionGeneration ?: fence.generation,
            )
        }
        if (reason == "admission_conflict") return fence.copy(requestId = fresh)
        return null
    }

    /**
     * The folder the committed receipt names (`workspace_in_transaction` returns
     * `{'cwd': cwd, 'branch': …, 'git_repo_root': …, 'execution_generation': …}`), falling back
     * to the requested one when the receipt omits it.
     */
    fun resolvedCwd(result: JsonObject, requested: String): String =
        result.text("cwd") ?: requested

    /** Whether a committed reply is the workspace mutation's (never another operation's receipt). */
    fun isWorkspaceReply(result: JsonObject): Boolean {
        val operation = result.text("operation") ?: return true
        return operation == HermesCalls.MUTATION_WORKSPACE
    }

    /**
     * The copy a refused move shows. The raw wire code never reaches the screen; the host's own
     * `detail` wins where it names something the person can act on.
     */
    fun failureMessage(code: Int? = null, reason: String? = null, detail: String? = null): String {
        val hostWords = detail?.trim()?.takeIf { it.isNotBlank() }
        return when (reason) {
            "session_busy" -> "Wait for the current response to finish before changing workspace."
            "revision_conflict", "stale_generation", "admission_conflict" ->
                "This chat changed on the server. Reopen it and try again."
            "invalid_params" -> hostWords ?: "The host refused that workspace."
            "not_found", "permission_denied", "profile_mismatch", "invalid_project" ->
                "The host refused that change."
            "runtime_retired", "runtime_draining", "storage_unavailable" ->
                "Reconnect to the host and try again."
            else -> when (code) {
                400 -> hostWords ?: "The host refused that workspace."
                4017 -> "Hermes can't find that folder, so the session didn't move."
                else -> hostWords ?: "Could not change workspace."
            }
        }
    }

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}
