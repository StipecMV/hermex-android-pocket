package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.MessageAttachment
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * What a canonical host holds for one session, projected from its `pending` array (iOS
 * `HermesChatTurnCoordinator.applyPending`, `HermesChatTurnCoordinator.swift:1478-1490`).
 *
 * It is the only source of both rows: [queuedPrompts] are the admissions the host will run
 * after the current turn, and [lostTurn] is the turn it lost across a restart. There is no
 * `turn.lost` event, so a build without this projection can never show either row.
 */
data class HostPendingAdmissions(
    val queuedPrompts: List<QueuedPrompt>,
    val lostTurn: HostLostAdmission?,
)

/**
 * One `pending` row with status `unknown`: the prompt the host lost and the generation its
 * `prompt.resolve_unknown` acknowledges it under (iOS `HermesLostTurn`).
 */
data class HostLostAdmission(
    val admissionId: String,
    val generation: Int,
    val text: String,
)

/**
 * Reads a canonical host's `pending` rows, tolerantly (AGENTS.md rule 2: the host may add,
 * rename or drop a field, and an older phone must not crash on a newer row).
 *
 * Returns `null` when [pending] is absent or not an array — a host that does not speak the
 * canonical queue, or an older `session.info` — so the caller keeps the rows it already
 * showed. An empty array is a real answer and clears them.
 */
object HermesPendingAdmissions {
    fun read(pending: JsonElement?, queuedImages: Map<String, List<MessageAttachment>> = emptyMap()): HostPendingAdmissions? {
        val rows = pending as? JsonArray ?: return null
        val objects = rows.mapNotNull { it as? JsonObject }

        val queued = objects.mapNotNull { row ->
            if (row.text("status") != "queued") return@mapNotNull null
            // A steering prompt is folded into the running turn, not queued behind it.
            if (row.flag("steering") == true) return@mapNotNull null
            val admissionId = row.text("admission_id") ?: return@mapNotNull null
            QueuedPrompt(
                admissionId = admissionId,
                text = row.text("text").orEmpty(),
                images = queuedImages[admissionId].orEmpty(),
            )
        }

        val lost = objects.firstNotNullOfOrNull { row ->
            if (row.text("status") != "unknown") return@firstNotNullOfOrNull null
            val admissionId = row.text("admission_id") ?: return@firstNotNullOfOrNull null
            val generation = row.integer("execution_generation") ?: return@firstNotNullOfOrNull null
            HostLostAdmission(
                admissionId = admissionId,
                generation = generation,
                text = row.text("text").orEmpty(),
            )
        }

        return HostPendingAdmissions(queuedPrompts = queued, lostTurn = lost)
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf { it.isNotBlank() }

    private fun JsonObject.integer(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.flag(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull
}
