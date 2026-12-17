package com.uzairansar.hermex.data.repository

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * The session list's `subagent.roster` read (#1766, iOS `HermesCall.subagentRoster`): which
 * stored conversations in a Profile still run delegated children or background processes after
 * their turn. Null means no call was made; a host that does not know the method is [Unsupported].
 */
fun interface HermesSessionRoster {
    suspend fun read(profile: String): HermesRosterResult
}

sealed interface HermesRosterResult {
    /** The ids of sessions with live children or background processes. */
    data class Ready(val workingSessionIds: Set<String>) : HermesRosterResult

    /** The host refused with -32601: this socket never asks again. */
    data object Unsupported : HermesRosterResult

    /** The read never landed; the rows show the active-list states alone. */
    data object Failed : HermesRosterResult
}

/**
 * Reads one `subagent.roster` reply (iOS `readHermesRoster`,
 * `SessionListViewModel.swift:2317-2344`): rows whose `subagents` or `background` count is above
 * zero contribute their stored `session_id`. Unknown keys and unreadable counts count as zero.
 */
object HermesRosterReply {
    fun workingSessionIds(reply: JsonObject): Set<String> {
        val sessions = reply["sessions"] as? JsonArray ?: return emptySet()
        val working = LinkedHashSet<String>()
        for (slot in sessions) {
            val entry = slot as? JsonObject ?: continue
            val subagents = entry.int("subagents")
            val background = entry.int("background")
            if (subagents <= 0 && background <= 0) continue
            val id = entry.text("session_id")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            working += id
        }
        return working
    }

    private fun JsonObject.text(key: String): String? =
        (get(key) as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int {
        val primitive = get(key) as? JsonPrimitive ?: return 0
        return primitive.intOrNull ?: primitive.contentOrNull?.trim()?.toIntOrNull() ?: 0
    }
}
