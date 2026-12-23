package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * A model/provider pick on a Hermes host (#563), as iOS `HermesCall.SessionMutation.Operation.model`
 * sends it (`BotChatControls.apply(.model)`, `BotChatControls.swift:212-221`): not the legacy
 * `config.set {key: "model", value: "id --provider p --session"}` picker verb — hermes-agent 1.0.6
 * refuses that one with `use_session_mutation_model` (`gateway/session_busy_controls.py:35`) —
 * but the revision-fenced `session.mutate` with `operation: "model"` and the
 * `payload {model, provider[, confirm]}` shape `persistence/authority/runtime.parse_mutation`
 * accepts (`_parse_model`, `runtime.py:359-363`).
 *
 * The host requires `expected_generation` for a model pick (`session_mutations.py:252`), so the
 * fence's generation travels whenever the snapshot named one. The answer's receipt names the
 * model it resolved (`result.model`), the `status: "deferred"` a pick on a running turn gets
 * (`gateway/session_mutations.py:232-239` — the next turn runs it, the running one keeps its
 * route), or `status: "confirmation_required"` with the host's own `confirm_message` and the
 * `confirm` token a second call must carry (`session_mutation_model.py::_selection_guard_refusal`).
 */
object HermesModelPick {

    /** Why a model pick was refused, as the host's `error.data.reason` words it. */
    const val REASON_USE_MUTATION = "use_session_mutation_model"

    /** The refusal reasons that name a moved fence or write identity: one fresh-id retry may take. */
    val RETRYABLE_REASONS = setOf("revision_conflict", "stale_generation", "admission_conflict")

    /** The refusal reasons that carry the host's fresh revision/generation in `error.data`. */
    private val FRESH_FENCE_REASONS = setOf("revision_conflict", "stale_generation")

    /** The `payload` a model pick carries (`_parse_model`: `model` + `provider`, optional `confirm`). */
    fun payload(
        modelId: String,
        provider: String,
        confirm: String? = null,
        reasoning: String? = null,
    ): JsonObject = buildJsonObject {
        put("model", modelId)
        put("provider", provider)
        if (!confirm.isNullOrBlank()) put("confirm", confirm)
        if (!reasoning.isNullOrBlank()) put("reasoning", reasoning)
    }

    /**
     * The fenced pick: `session.mutate` with `operation: "model"` under [fence]
     * (`request_id`, `expected_revision`, `expected_generation`), the same envelope #558 and
     * [HermesTurnRewind] fence their edits with.
     */
    fun mutate(
        fence: HermesSessionFence,
        modelId: String,
        provider: String,
        confirm: String? = null,
        reasoning: String? = null,
    ): HermesHostRequest = HermesHostRequest(
        method = HermesMethod.SessionMutate,
        params = HermesCalls.sessionMutate(
            profile = fence.profile,
            sessionId = fence.sessionId,
            requestId = fence.requestId,
            revision = fence.revision,
            operation = HermesCalls.MUTATION_MODEL,
            payload = payload(modelId, provider, confirm, reasoning),
            generation = fence.generation,
        ),
    )

    /**
     * The fence one retry of a refused pick may go under, or nil when the refusal is not one a
     * retry can answer. The host attaches the session's current `revision` and
     * `execution_generation` to a `revision_conflict` / `stale_generation` refusal "so the client
     * retries once without a re-read" (`gateway/session_controls.py:1077-1083`); an
     * `admission_conflict` is another write under the same `request_id`, so a fresh id suffices.
     * Every retry mints a new `request_id`: the host keys its receipts by it.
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

    /** A guarded model pick's confirmation ask: the host's own words and its one-time token. */
    data class ModelPickConfirmation(
        val message: String,
        val token: String?,
    )

    /**
     * The host's confirmation ask for a guarded target (an expensive or large-context model switch,
     * `session_mutation_model.py::_selection_guard_refusal`), nil when the reply is not one. Nothing
     * was written, so the caller shows these words instead of painting the pick as applied.
     */
    fun confirmation(result: JsonObject): ModelPickConfirmation? {
        if (result.text("status") != "confirmation_required") return null
        val message = result.text("confirm_message")?.takeIf { it.isNotBlank() }
            ?: "Confirm this model change on the host."
        return ModelPickConfirmation(
            message = message,
            token = result.text("confirm")?.takeIf { it.isNotBlank() },
        )
    }

    /** The host's confirmation words alone (iOS `BotChatControls.confirmation.message`). */
    fun confirmationMessage(result: JsonObject): String? = confirmation(result)?.message

    /**
     * The model the committed pick's receipt names (`session.mutation_model` sets it from the
     * resolved target), nil when the reply is a refusal report or names none. A `deferred` pick
     * names the target too; a receipt without a `model` falls back to the requested id.
     */
    fun resolvedModel(result: JsonObject, requested: String): String {
        if (result.text("status") in setOf("refused", "preview", "confirmation_required", "noop")) return requested
        return result.text("model") ?: requested
    }

    /** Whether a committed reply is the model mutation's (never another operation's receipt). */
    fun isModelReply(result: JsonObject): Boolean {
        val operation = result.text("operation") ?: return true
        return operation == HermesCalls.MUTATION_MODEL
    }

    /**
     * The copy a refused pick shows. The raw wire code never reaches the screen — above all
     * `use_session_mutation_model`, which is the host telling a legacy `config.set` client that a
     * pick is a `session.mutate` (#563), not something the person did wrong.
     */
    fun failureMessage(code: Int? = null, reason: String? = null, detail: String? = null): String {
        val hostWords = detail?.trim()?.takeIf { it.isNotBlank() }
        return when (reason) {
            REASON_USE_MUTATION -> "Update the host or the app to change models."
            "session_busy" -> "This chat is still responding. Try again when it finishes."
            "revision_conflict", "stale_generation", "admission_conflict" ->
                "This chat changed on the server. Reopen it and try again."
            "model_resolution_failed" -> hostWords ?: "The host could not resolve that model."
            "invalid_params" -> hostWords ?: "The host refused that model."
            "not_found", "permission_denied", "profile_mismatch" -> "The host refused that change."
            "runtime_retired", "runtime_draining", "storage_unavailable" ->
                "Reconnect to the host and try again."
            else -> when (code) {
                400 -> hostWords ?: "The host refused that model."
                else -> hostWords ?: "Could not switch models."
            }
        }
    }

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}
