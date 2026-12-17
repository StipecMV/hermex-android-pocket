package com.uzairansar.hermex.data.repository

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The session list's `session.active_list` read (#1874, iOS `SessionListViewModel.readHermesStatuses`):
 * which live runtimes are working or waiting for the user, and each waiting runtime's id. Null
 * means no call was made; a host that does not know the method is [Unsupported].
 */
fun interface HermesSessionActivity {
    suspend fun read(): HermesSessionActivityResult
}

/** The host's live status vocabulary (iOS `BotLiveStatus`). */
enum class HermesLiveStatus {
    Working,
    Waiting,
}

data class HermesActiveWaiting(val sessionKey: String, val runtimeId: String)

sealed interface HermesSessionActivityResult {
    data class Ready(
        val states: Map<String, HermesLiveStatus>,
        val waiting: List<HermesActiveWaiting>,
    ) : HermesSessionActivityResult

    /** The host refused with -32601: this socket never asks again. */
    data object Unsupported : HermesSessionActivityResult

    /** The read never landed; the last known states stay. */
    data object Failed : HermesSessionActivityResult
}

/**
 * Reads one `session.active_list` reply (iOS `SessionRowAttentionState.hermesStates` and
 * `hermesWaitingRuntimes`, `HermesSessionPage.swift:267-277` / `SessionListViewModel.swift:2356-2363`).
 *
 * A waiting runtime outranks a working one for the same session key; an unrecognized status is
 * dropped rather than inventing an attention state.
 */
object HermesActiveListReply {
    fun parse(reply: JsonObject): Pair<Map<String, HermesLiveStatus>, List<HermesActiveWaiting>> {
        val items = (reply["sessions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val states = LinkedHashMap<String, HermesLiveStatus>()
        for (entry in items) {
            val key = entry.text("session_key")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val status = when (entry.text("status")?.trim()) {
                "waiting" -> HermesLiveStatus.Waiting
                "working", "starting", "streaming" -> HermesLiveStatus.Working
                else -> continue
            }
            val prior = states[key]
            if (status == HermesLiveStatus.Waiting || prior == null) states[key] = status
        }
        val waiting = items.mapNotNull { entry ->
            val key = entry.text("session_key")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            if (states[key] != HermesLiveStatus.Waiting) return@mapNotNull null
            if (entry.text("status")?.trim() != "waiting") return@mapNotNull null
            val runtime = entry.text("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            HermesActiveWaiting(key, runtime)
        }
        return states to waiting
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
}
