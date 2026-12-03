package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * The host events the chat consumes, typed from
 * `HermesChatTurnCoordinator.apply(_:live:)` in Hermex iOS 2.2.0.
 *
 * Anything not modelled here stays an [Other] with its raw payload: the transport must never
 * drop a frame, and a new host event should not crash an older build.
 */
sealed interface HermesEvent {
    val payload: JsonObject

    data class MessageStart(val admissionId: String?, override val payload: JsonObject) : HermesEvent

    data class MessageDelta(val text: String, val seq: Int?, override val payload: JsonObject) : HermesEvent

    data class MessageInterim(
        val text: String?,
        val alreadyStreamed: Boolean?,
        override val payload: JsonObject,
    ) : HermesEvent

    data class ReasoningDelta(val text: String, override val payload: JsonObject) : HermesEvent

    data class ToolEvent(
        val name: String?,
        val completed: Boolean,
        override val payload: JsonObject,
    ) : HermesEvent

    data class SessionTitle(val sessionId: String?, val title: String?, override val payload: JsonObject) : HermesEvent

    /** The agent's plan (`todo.updated`): `{todos, revision}`, read by the chat's plan views. */
    data class TodoUpdated(override val payload: JsonObject) : HermesEvent

    /**
     * `session.info`: the host's live state for this session, `{model, running, pending}`
     * (iOS `applyInfo`). The chat reads `pending` from it: the queued admissions and a turn
     * lost across a restart have no event of their own (#235).
     */
    data class SessionInfo(override val payload: JsonObject) : HermesEvent

    data class MessageComplete(
        val admissionId: String?,
        val hasGeneration: Boolean,
        override val payload: JsonObject,
    ) : HermesEvent

    data class PromptRequest(val kind: Kind, override val payload: JsonObject) : HermesEvent {
        enum class Kind { Approval, Clarify }
    }

    data class PromptSettled(val kind: Kind, val promptId: String?, override val payload: JsonObject) : HermesEvent {
        enum class Kind { Approval, Clarify }
    }

    /**
     * `request.cancel`: the host withdrew the request with this envelope id and method,
     * and says why (iOS `HermesChatRequests.cancel(_:)`). Both id and method are
     * required — a frame naming one of them cannot address a card.
     */
    data class RequestCancel(
        val id: String,
        val method: String,
        val reason: String?,
        override val payload: JsonObject,
    ) : HermesEvent

    data class ErrorEvent(val message: String, override val payload: JsonObject) : HermesEvent

    data class Other(val type: String, override val payload: JsonObject) : HermesEvent
}

object HermesEventParser {
    fun parse(event: HermesServerFrame.Event): HermesEvent {
        val payload = event.payload
        return when (event.type) {
            "message.start" -> HermesEvent.MessageStart(
                admissionId = event.raw["admission_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                payload = payload,
            )

            "message.delta" -> HermesEvent.MessageDelta(
                text = payload.text("text").orEmpty(),
                seq = event.raw["seq"]?.jsonPrimitive?.intOrNull,
                payload = payload,
            )

            "message.interim" -> HermesEvent.MessageInterim(
                text = payload.text("text"),
                alreadyStreamed = payload["already_streamed"]?.jsonPrimitive?.booleanOrNull,
                payload = payload,
            )

            "reasoning.delta" -> HermesEvent.ReasoningDelta(text = payload.text("text").orEmpty(), payload = payload)

            "tool.start", "tool.complete" -> HermesEvent.ToolEvent(
                name = payload.text("name") ?: payload.text("tool"),
                completed = event.type == "tool.complete",
                payload = payload,
            )

            "session.title" -> HermesEvent.SessionTitle(
                sessionId = payload.text("session_id"),
                title = payload.text("title"),
                payload = payload,
            )

            "todo.updated" -> HermesEvent.TodoUpdated(payload)

            "session.info" -> HermesEvent.SessionInfo(payload)

            "message.complete" -> HermesEvent.MessageComplete(
                admissionId = event.raw["admission_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                hasGeneration = event.raw["execution_generation"].let { it != null && it !is kotlinx.serialization.json.JsonNull },
                payload = payload,
            )

            "approval.request" -> HermesEvent.PromptRequest(HermesEvent.PromptRequest.Kind.Approval, payload)
            "clarify.request" -> HermesEvent.PromptRequest(HermesEvent.PromptRequest.Kind.Clarify, payload)
            "approval.settled" -> HermesEvent.PromptSettled(
                HermesEvent.PromptSettled.Kind.Approval,
                payload.text("prompt_id"),
                payload,
            )

            "clarify.settled" -> HermesEvent.PromptSettled(
                HermesEvent.PromptSettled.Kind.Clarify,
                payload.text("prompt_id"),
                payload,
            )

            "request.cancel" -> {
                val id = payload.text("id")
                val method = payload.text("method")
                if (id == null || method == null) HermesEvent.Other(event.type, payload)
                else HermesEvent.RequestCancel(id = id, method = method, reason = payload.text("reason"), payload = payload)
            }

            "error" -> HermesEvent.ErrorEvent(payload.text("message").orEmpty(), payload)

            else -> HermesEvent.Other(event.type, payload)
        }
    }

    private fun JsonObject.text(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
}
