package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ApprovalChoice
import com.uzairansar.hermex.core.model.PendingApproval
import com.uzairansar.hermex.core.model.PendingClarification
import com.uzairansar.hermex.transport.HermesCalls
import com.uzairansar.hermex.ui.bots.ApprovalScope
import com.uzairansar.hermex.ui.bots.BotApprovalRequest
import com.uzairansar.hermex.transport.HermesEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Writes one call on the chat's host socket; the transport owns the socket (issue #2). */
fun interface HostPromptSender {
    fun send(method: String, params: JsonObject)
}

enum class HostPromptKind { Approval, Clarify }

/**
 * One prompt the host is waiting on, from `approval.request` / `clarify.request`
 * (iOS `HermesCanonicalPrompts.envelope` + `BotPendingRequest`).
 *
 * A canonical host keys the answer by `prompt_id`; a dashboard gateway still sends the
 * older `request_id`, which is answered with `request_id` (`HermesCalls.approvalRespond`).
 */
data class HostPrompt(
    val promptId: String,
    val kind: HostPromptKind,
    /** True when the host named the prompt by `prompt_id`; false for the legacy `request_id`. */
    val canonical: Boolean,
    val title: String?,
    val body: String?,
    val command: String?,
    val choices: List<String>,
    val pendingCount: Int,
    /**
     * The host's `execution_generation` on a canonical prompt (#684): `approval.respond` and
     * `clarify.respond` take it as the fence — the canonical handler refuses any other key set
     * (4001 `invalid_params`), so a prompt answered without it read as "outcome unknown".
     */
    val executionGeneration: Int? = null,
    /** What Allow session and Always allow cover, as the host sent them. */
    val patternKeys: List<String> = emptyList(),
    val toolName: String? = null,
    /** The tool's own folder, which takes precedence over the session's. */
    val workingDirectory: String? = null,
    /** The sandbox folder or website a Hermes 1.0 approval names (#1911). */
    val target: BotApprovalRequest.Target? = null,
    /** The host's risk sentence for a sandbox target. */
    val risk: String? = null,
) {
    /** The approval card's model, so the one Compose card renders host and webui prompts alike. */
    val pendingApproval: PendingApproval
        get() = PendingApproval(
            approvalId = promptId,
            command = command ?: body,
            description = body ?: title,
            patternKeys = patternKeys,
        )

    /**
     * What Allow session and Always allow cover on this Hermes chat (iOS
     * `BotApprovalRequest.scopeLine`, `BotPendingRequest.swift:104-112`): only the choices the
     * host offered are described.
     */
    val scopeLine: ApprovalScope.Line?
        get() = if (target != null) {
            null
        } else {
            ApprovalScope.line(
                keys = patternKeys,
                description = body ?: title,
                command = command,
                toolName = toolName,
                host = ApprovalScope.Host.Hermes(
                    offersSession = choices.contains("session"),
                    offersAlways = choices.contains("always"),
                ),
            )
        }

    val pendingClarification: PendingClarification
        get() = PendingClarification(
            clarifyId = promptId,
            question = body ?: title,
            choicesOffered = choices,
        )
}

/**
 * The prompt events as chat state and as the answer the host expects.
 *
 * Everything here is pure so the payload shapes are pinned by tests: `prompt_id` first,
 * `request_id` only for a host that never sent one, and settlement keyed by the same id.
 */
object HostPrompts {
    private val CHOICE_WIRE = mapOf(
        ApprovalChoice.Once to "once",
        ApprovalChoice.Session to "session",
        ApprovalChoice.Always to "always",
        ApprovalChoice.Deny to "deny",
    )

    fun choiceWire(choice: ApprovalChoice): String = CHOICE_WIRE.getValue(choice)

    /** The prompt `event` announces, or nil when it names no id we could answer. */
    fun request(event: HermesEvent.PromptRequest): HostPrompt? {
        val payload = event.payload
        val canonicalId = payload.text("prompt_id")
        val legacyId = payload.text("request_id")
        val id = canonicalId ?: legacyId ?: return null
        val kind = when (event.kind) {
            HermesEvent.PromptRequest.Kind.Approval -> HostPromptKind.Approval
            HermesEvent.PromptRequest.Kind.Clarify -> HostPromptKind.Clarify
        }
        val body = payload.text("body")
            ?: payload.text("description")
            ?: payload.text("question")
        val target = if (kind == HostPromptKind.Approval) BotApprovalRequest.target(payload) else null
        return HostPrompt(
            promptId = id,
            kind = kind,
            canonical = canonicalId != null,
            title = payload.text("title"),
            body = body,
            command = payload.text("command"),
            choices = payload.list("choices").let { offered ->
                if (target == null) offered else offered.filter { it != "session" }
            },
            pendingCount = (payload["pending_count"]?.jsonPrimitive?.intOrNull ?: 1).coerceAtLeast(1),
            executionGeneration = payload["execution_generation"]?.jsonPrimitive?.intOrNull,
            patternKeys = payload.list("pattern_keys").ifEmpty { listOfNotNull(payload.text("pattern_key")) },
            toolName = payload.text("tool_name"),
            workingDirectory = payload.text("cwd"),
            target = target,
            risk = target?.let { payload.text("risk") },
        )
    }

    /** Whether `event` says `prompt` is gone: its own id, or any prompt of its kind. */
    fun settles(event: HermesEvent.PromptSettled, prompt: HostPrompt): Boolean {
        val kind = when (event.kind) {
            HermesEvent.PromptSettled.Kind.Approval -> HostPromptKind.Approval
            HermesEvent.PromptSettled.Kind.Clarify -> HostPromptKind.Clarify
        }
        if (kind != prompt.kind) return false
        val settledId = event.promptId ?: return true
        return settledId == prompt.promptId
    }

    /**
     * `approval.respond`: `prompt_id` on a canonical host, the legacy `request_id` otherwise.
     * `HermesCalls.approvalRespond` writes exactly one of the two, never both.
     */
    fun approvalParams(sessionId: String, prompt: HostPrompt, choice: ApprovalChoice): JsonObject {
        val params = HermesCalls.approvalRespond(
            sessionId = sessionId,
            requestId = prompt.promptId,
            choice = choiceWire(choice),
            promptId = prompt.promptId.takeIf { prompt.canonical },
        )
        if (!prompt.canonical) return params
        // #684: the canonical handler's key set is exactly {session_id, execution_generation,
        // prompt_id, choice} — a prompt answered without its generation is refused.
        return prompt.executionGeneration?.let { generation ->
            JsonObject(params + ("execution_generation" to JsonPrimitive(generation)))
        } ?: params
    }

    /**
     * `clarify.respond`: `{session_id, prompt_id, answer}` (iOS `HermesCall.clarifyRespond`).
     * Nil for a prompt that named no `prompt_id`: there is no canonical shape to answer it
     * with, so the webui `clarify.lock` path keeps that host.
     */
    fun clarifyParams(sessionId: String, prompt: HostPrompt, answer: String): JsonObject? {
        val trimmed = answer.trim()
        if (!prompt.canonical || trimmed.isEmpty()) return null
        return buildJsonObject {
            put("session_id", sessionId)
            put("prompt_id", prompt.promptId)
            put("answer", trimmed)
            // #684: same canonical key set as approval.respond — the generation rides along.
            prompt.executionGeneration?.let { put("execution_generation", it) }
        }
    }

    /**
     * `clarify.respond` for a skipped prompt (#703): the same canonical envelope with an empty
     * `answer` — [clarifyParams] refuses empty text (it is the Send path), and a Stop needs the
     * host to settle the prompt as skipped. Nil for a prompt that named no `prompt_id`.
     */
    fun clarifySkipParams(sessionId: String, prompt: HostPrompt): JsonObject? {
        if (!prompt.canonical) return null
        return buildJsonObject {
            put("session_id", sessionId)
            put("prompt_id", prompt.promptId)
            put("answer", "")
            prompt.executionGeneration?.let { put("execution_generation", it) }
        }
    }

    private fun JsonObject.text(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.list(key: String): List<String> =
        (this[key] as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { element ->
                (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            }
            .orEmpty()
}

/**
 * The one prompt on screen, kept the way iOS `HermesChatRequests.open` does: a prompt stays
 * until the host settles it or the user answers it. A second prompt of the same kind replaces
 * the first, because the host is waiting on the latest.
 */
class HostPromptSlot {
    var pending: HostPrompt? = null
        private set

    /** The note the host's last withdrawal left, or nil while no note is shown. */
    var withdrawal: RequestWithdrawal? = null
        private set

    /** Returns the prompt now on screen, or nil for an event we cannot answer. */
    fun receive(event: HermesEvent.PromptRequest): HostPrompt? {
        val prompt = HostPrompts.request(event) ?: return pending
        pending = prompt
        // A live request takes the withdrawn card's slot, so its note goes (iOS `receive`).
        withdrawal = null
        return prompt
    }

    /** True when `event` cleared the prompt on screen. */
    fun settle(event: HermesEvent.PromptSettled): Boolean {
        val prompt = pending ?: return false
        if (!HostPrompts.settles(event, prompt)) return false
        pending = null
        return true
    }

    /**
     * What one [withdraw] call did: [cleared] tells whether the cancel took the prompt on
     * screen (so the caller may drop the card), [note] is the withdrawal note, if any — a
     * cancel can clear a prompt without leaving a note (a Stop made here stays silent).
     */
    data class Withdrawal(val cleared: Boolean, val note: RequestWithdrawal?)

    /**
     * `request.cancel` withdrew the card on screen (iOS `HermesChatRequests.cancel(_:)`):
     * only that card leaves a note, and only while it held the slot. A cancel for another
     * kind is a request this phone never showed, so it stays silent.
     *
     * The slot holds one prompt, so the cancelled envelope is the one on screen exactly
     * when its method matches that prompt's kind — the id identifies a request Android
     * never learned at envelope level.
     *
     * @param isStoppingHere true while this phone's own Stop is in flight: the note a
     *   stop causes would tell the person what they just did.
     */
    fun withdraw(event: HermesEvent.RequestCancel, isStoppingHere: Boolean = false): Withdrawal {
        val prompt = pending ?: return Withdrawal(cleared = false, note = null)
        val kind = when (event.method) {
            "approval" -> HostPromptKind.Approval
            "clarify" -> HostPromptKind.Clarify
            else -> return Withdrawal(cleared = false, note = null)
        }
        if (kind != prompt.kind) return Withdrawal(cleared = false, note = null)
        pending = null
        val note = RequestWithdrawal.from(event.method, event.reason)
            ?.takeUnless { it.reason == RequestWithdrawal.Reason.Stopped && isStoppingHere }
        withdrawal = note
        return Withdrawal(cleared = true, note = note)
    }

    /** The host took a prompt's answer: the withdrawn card's note has served its turn. */
    fun promptAccepted() {
        withdrawal = null
    }

    fun clear() {
        pending = null
        withdrawal = null
    }
}
