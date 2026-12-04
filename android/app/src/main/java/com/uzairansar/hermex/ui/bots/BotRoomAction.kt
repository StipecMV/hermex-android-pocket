package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesRoomCalls
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One pending room action — an approval, a retry or a discard (`BotRoomAction.swift`).
 *
 * Preserve the exact approval identity. Unknown or incomplete actions remain visible as Desktop
 * attention, never as a partially addressable command: [isAnswerable] is false unless the host
 * named everything the answer needs.
 */
data class BotRoomAction(
    val id: Identity,
    val approval: BotApprovalRequest? = null,
) {
    /** The tuple that identifies this action (`BotRoomAction.Identity`). */
    data class Identity(
        val kind: String,
        val member: String? = null,
        val task: String? = null,
        val generation: Int? = null,
        val request: String? = null,
    )

    val isRetry: Boolean get() = id.kind == "retry" && id.task?.let(BotRoomRPC::validID) == true

    /** A canonical host's task whose outcome is unknown (#1605): it offers Discard, never Retry. */
    val isDiscard: Boolean
        get() = id.kind == "discard" && id.task?.let(BotRoomRPC::validID) == true && attempt != null

    val isAnswerable: Boolean get() = approval != null || isRetry || isDiscard

    /** The method that answers it, which the room's capabilities must list. */
    val method: String
        get() = when {
            isRetry -> "groups.retry"
            isDiscard -> "groups.discard"
            else -> "groups.approve"
        }

    /**
     * The member and generation a canonical host fences this task by, when the action names both
     * (`BotRoomAction.swift:22-26`).
     */
    private val attempt: HermesRoomCalls.RoomAttempt?
        get() {
            val member = id.member ?: return null
            val generation = id.generation ?: return null
            val attempt = HermesRoomCalls.RoomAttempt(member, generation)
            return attempt.takeIf { it.isAdmissible }
        }

    /**
     * A retry or a confirmed discard without a choice, or an approval answered with a choice the
     * host offered (`BotRoomAction.swift:47-57`).
     */
    fun call(roomId: String, choice: BotApprovalRequest.Choice? = null): HermesHostRequest? {
        val task = id.task ?: return null
        if (isRetry && choice == null) return HermesRoomCalls.retryRequest(roomId, task, attempt)
        if (isDiscard && choice == null) {
            val fence = attempt ?: return null
            return HermesRoomCalls.discardRequest(roomId, task, fence)
        }
        val approval = approval ?: return null
        val answered = choice ?: return null
        if (answered !in approval.choices) return null
        val member = id.member ?: return null
        val generation = id.generation ?: return null
        val request = id.request ?: return null
        return HermesRoomCalls.approveRequest(
            roomId = roomId,
            memberId = member,
            taskId = task,
            executionGeneration = generation,
            requestId = request,
            choice = answered.wire,
        )
    }

    companion object {
        /**
         * Reads one `pending_actions` row. Rooms offer only `once` and `deny`: an absent list is an
         * older host's default, and a present value that is not a list is malformed, so the
         * approval keeps [BotApprovalRequest]'s Deny-only rule.
         */
        fun fromJson(value: JsonObject): BotRoomAction {
            val id = Identity(
                kind = value.text("kind").orEmpty(),
                member = value.text("member_id"),
                task = value.text("task_id"),
                generation = value.int("execution_generation"),
                request = value.text("request_id"),
            )
            val approvalBody = value["approval"] as? JsonObject
            val approval = if (
                id.kind == "approval" &&
                id.member?.let(BotRoomRPC::validID) == true &&
                id.task?.let(BotRoomRPC::validID) == true &&
                (id.generation ?: 0) > 0 &&
                id.request?.let(BotRoomRPC::validID) == true &&
                approvalBody != null
            ) {
                BotApprovalRequest.fromJson(withRoomChoices(approvalBody, id.request))
            } else {
                null
            }
            return BotRoomAction(id, approval)
        }

        /**
         * The approval body as a room answers it: its `request_id` and only the two choices a room
         * offers (`BotRoomAction.swift:32-44`).
         */
        private fun withRoomChoices(body: JsonObject, requestId: String): JsonObject {
            val choices = when (val present = body["choices"]) {
                null -> listOf(
                    JsonPrimitive(HermesRoomCalls.CHOICE_ONCE),
                    JsonPrimitive(HermesRoomCalls.CHOICE_DENY),
                )

                is JsonArray -> present.filter { element ->
                    val choice = (element as? JsonPrimitive)?.content
                    choice == HermesRoomCalls.CHOICE_ONCE || choice == HermesRoomCalls.CHOICE_DENY
                }

                else -> return JsonObject(body + mapOf("request_id" to JsonPrimitive(requestId)))
            }
            return JsonObject(
                body + mapOf(
                    "request_id" to JsonPrimitive(requestId),
                    "choices" to JsonArray(choices),
                ),
            )
        }
    }
}
