package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.core.model.CanonicalSessionSummary
import com.uzairansar.hermex.core.model.ProfilesResponse
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.repository.BotCanonicalSessions
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * [BotCanonicalSessions] over the host's `/api/ws` gateway: one `profiles.list` with
 * `include_sessions: true`, the call iOS makes on its inbox socket (`BotInbox.reload`,
 * `HermesCall.profilesList`). A fresh socket per read is enough because the roster is a snapshot,
 * not a subscription; it is closed as soon as the answer lands.
 *
 * A host that never becomes ready, refuses the call, or answers after [timeoutMillis] yields an
 * empty map rather than an error: the roster keeps drawing REST rows and a bot tap falls back to
 * [com.uzairansar.hermex.ui.bots.BotChatTarget.Create], which is what a bot without a canonical
 * chat already does.
 */
class HermesSocketBotCanonicalSessions(
    private val openTransport: () -> ChatHostTransport,
    private val timeoutMillis: Long = READ_TIMEOUT_MILLIS,
) : BotCanonicalSessions {

    override suspend fun canonicalSessions(): Map<String, CanonicalSessionSummary> =
        withTimeoutOrNull(timeoutMillis) { read() }.orEmpty()

    private suspend fun read(): Map<String, CanonicalSessionSummary> {
        val transport = openTransport()
        return try {
            val ready = CompletableDeferred<Boolean>()
            transport.open(
                object : ChatHostTransport.Listener {
                    override fun onState(state: HermesTransportState) {
                        if (state is HermesTransportState.Ready) ready.complete(true)
                    }

                    override fun onFrame(frame: HermesServerFrame) = Unit

                    override fun onFailure(message: String) {
                        ready.complete(false)
                    }
                },
            )
            val isReady = transport.state is HermesTransportState.Ready || ready.await()
            if (!isReady) return emptyMap()

            val answer = CompletableDeferred<JsonElement?>()
            val sent = transport.send(HermesMethod.ProfilesList, INCLUDE_SESSIONS) { frame ->
                when (frame) {
                    is HermesServerFrame.Response -> answer.complete(frame.result)
                    is HermesServerFrame.Failure -> answer.complete(null)
                    is HermesServerFrame.Event -> Unit
                }
            }
            if (sent == null) return emptyMap()
            answer.await()?.let(::decode).orEmpty()
        } finally {
            transport.close(CLOSE_REASON)
        }
    }

    private fun decode(result: JsonElement): Map<String, CanonicalSessionSummary> {
        val response = runCatching {
            HermesJson.decodeFromString<ProfilesResponse>(result.toString())
        }.getOrNull() ?: return emptyMap()
        val sessions = LinkedHashMap<String, CanonicalSessionSummary>()
        for (row in response.profiles.orEmpty()) {
            val name = row.name?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val canonical = row.canonicalSession ?: continue
            // A blank root identifies no chat: iOS `BotProfile.canonicalID` trims and drops it.
            if (canonical.id.isNullOrBlank()) continue
            sessions.putIfAbsent(name, canonical)
        }
        return sessions
    }

    private companion object {
        /** `HermesCall.profilesList(includeSessions: true)`: the rows that carry `canonical_session`. */
        val INCLUDE_SESSIONS: JsonObject = buildJsonObject { put("include_sessions", true) }

        const val CLOSE_REASON = "roster read finished"

        /** A gateway that does not answer a read-only roster call this soon is not usable. */
        const val READ_TIMEOUT_MILLIS = 10_000L
    }
}
