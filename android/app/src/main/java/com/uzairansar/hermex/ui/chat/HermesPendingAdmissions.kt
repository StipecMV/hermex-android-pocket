package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.MessageAttachment
import com.uzairansar.hermex.ui.bots.BotMentions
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
    /**
     * Queued admissions the host marks `display_kind: "hidden"` (model-facing widget intents,
     * goal continuations; iOS `hiddenQueuedAdmissions`, #1905): never shown as queued bubbles,
     * but Stop still withdraws them so they cannot surface on the next `pending` read.
     */
    val hiddenQueuedAdmissionIds: List<String> = emptyList(),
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

        val queued = objects.filter { row ->
            row.text("status") == "queued" && row.flag("steering") != true
        }
        // Hermes 1.0.0 marks model-facing queued admissions (Desktop widget intents, goal
        // continuations) with `display_kind: "hidden"`; they stay off the transcript's queued
        // rows but Stop still cancels them (iOS `HermesChatTurnCoordinator.applyPending`, #1905).
        val hiddenIds = queued
            .filter { row -> row.text("display_kind") == "hidden" }
            .mapNotNull { row -> row.text("admission_id") }
        val visibleQueued = queued.filter { row -> row.text("display_kind") != "hidden" }
        val queuedPrompts = visibleQueued.mapNotNull { row ->
            val admissionId = row.text("admission_id") ?: return@mapNotNull null
            val text = row.text("text").orEmpty()
            QueuedPrompt(
                admissionId = admissionId,
                // A Bot Chat's prompt carries Desktop's resolved `@mentions` note on the wire;
                // the bubble shows the typed text and Edit keeps the row's own text (iOS
                // `applyPending`'s `BotMentions.displayText` for `HermesQueuedPrompt`, `:1142-1144`).
                text = BotMentions.displayText(text),
                rawText = text,
                controls = row.stringSet("controls"),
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
                // Same note on a lost turn's bubble (`HermesChatTurnCoordinator.swift:1149`).
                text = BotMentions.displayText(row.text("text").orEmpty()),
            )
        }

        return HostPendingAdmissions(
            queuedPrompts = queuedPrompts,
            lostTurn = lost,
            hiddenQueuedAdmissionIds = hiddenIds,
        )
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf { it.isNotBlank() }

    private fun JsonObject.stringSet(key: String): Set<String> =
        (this[key] as? JsonArray)
            ?.mapNotNull { element ->
                (element as? JsonPrimitive)?.takeIf { it.isString }?.content
            }
            ?.toSet()
            .orEmpty()

    private fun JsonObject.integer(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.flag(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull
}
