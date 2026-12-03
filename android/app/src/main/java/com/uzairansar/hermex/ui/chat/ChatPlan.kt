package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * The agent's plan from a `todo.updated` event (iOS `HermesPlan`,
 * `HermesChatActivity.swift`): `{todos: [{id, content, status}], revision}`.
 *
 * The strip pinned above the composer and the settled row in the transcript both read it.
 * Progress and item states are derived, never stored, so a revised plan replaces one row.
 */
data class ChatPlan(
    val items: List<Item>,
    val revision: Int,
) {
    data class Item(
        val id: String,
        val content: String,
        /** `pending`, `in_progress`, `completed` or `cancelled`; anything else reads as pending. */
        val status: String,
    ) {
        val isDone: Boolean get() = status == "completed" || status == "cancelled"
    }

    val completedCount: Int get() = items.count { it.isDone }

    /** The step in progress, else the first still open; null when every item is done. */
    val current: Item?
        get() = items.firstOrNull { it.status == "in_progress" } ?: items.firstOrNull { !it.isDone }

    val isFinished: Boolean get() = items.all { it.isDone }

    /** The list as copied text, one `[x]`-style marker per item (iOS `copyText`). */
    val copyText: String
        get() = items.joinToString("\n") { item ->
            val marker = when (item.status) {
                "completed" -> "[x]"
                "cancelled" -> "[-]"
                "in_progress" -> "[~]"
                else -> "[ ]"
            }
            "$marker ${item.content}"
        }

    companion object {
        const val ITEM_LIMIT = 50

        /** Null when the payload carries no items or malformed rows (iOS `HermesPlan.init?`). */
        fun fromJson(json: JsonElement?): ChatPlan? {
            val payload = json as? JsonObject ?: return null
            val rows = payload["todos"] as? JsonArray ?: return null
            return fromRows(rows, revision = payload.revision())
        }

        internal fun fromRows(rows: JsonArray, revision: Int): ChatPlan? {
            val items = rows.take(ITEM_LIMIT).mapIndexedNotNull { index, row ->
                val item = row as? JsonObject ?: return@mapIndexedNotNull null
                val content = item.string("content")?.trim().orEmpty()
                if (content.isEmpty()) return@mapIndexedNotNull null
                Item(
                    id = item.string("id")?.takeIf { it.isNotEmpty() } ?: "plan-$index",
                    content = content,
                    status = item.string("status") ?: "pending",
                )
            }
            if (items.isEmpty()) return null
            return ChatPlan(items = items, revision = revision)
        }
    }
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.revision(): Int =
    ((this["revision"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0)

/**
 * The newest plan a session's host reported, revision-monotonic (iOS `HermesPlanState`).
 * An empty list at revision 1 or later is the host clearing the plan; an empty list at
 * revision 0 is an unused store, which changes nothing.
 */
internal data class ChatPlanState(
    val plan: ChatPlan? = null,
    val revision: Int? = null,
) {
    /** The state after [payload], or null when it changed nothing. */
    fun apply(payload: JsonElement?): ChatPlanState? {
        val payloadObject = payload as? JsonObject ?: return null
        val rows = payloadObject["todos"] as? JsonArray ?: return null
        val nextRevision = payloadObject.revision()
        if (nextRevision < (revision ?: 0)) return null
        val nextPlan = if (rows.isEmpty()) {
            if (nextRevision < 1) return null
            null
        } else {
            ChatPlan.fromRows(rows, nextRevision) ?: return null
        }
        if (nextPlan == plan && nextRevision == revision) return null
        return ChatPlanState(plan = nextPlan, revision = nextRevision)
    }
}

/**
 * The settled plan row as the transcript draws it: after the saved prompt row named by
 * [afterMessageId], or, while the plan's turn is the chat's newest and it showed that
 * prompt, after the last user row (iOS `HermesChatActivity.SettledPlan`).
 */
data class SettledChatPlan(
    val plan: ChatPlan,
    val afterMessageId: String?,
    val followsLastPrompt: Boolean,
)

/** The row's server id, or null while it exists only as this chat's optimistic copy. */
internal val ChatMessage.stableTranscriptId: String?
    get() = (messageId ?: id)?.takeIf { it.isNotBlank() && !it.startsWith("optimistic-") }
