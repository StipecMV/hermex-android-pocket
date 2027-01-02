package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.core.model.CanonicalSessionSummary
import com.uzairansar.hermex.core.model.ProfilesResponse
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.repository.BotCanonicalSessions
import com.uzairansar.hermex.data.repository.BotGatewayRosterRow
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * [BotCanonicalSessions] over the host's `/api/ws` gateway: one `profiles.list` with
 * `include_sessions: true` for the roster, the call iOS makes on its inbox socket
 * (`BotInbox.reload`, `HermesCall.profilesList`), and one `session.list{profile}` for a tap the
 * roster could not answer (`BotChatOpen`, iOS `HermesConversation.identify`). A fresh socket per
 * read is enough because both are snapshots, not subscriptions; it is closed as soon as the
 * answer lands.
 *
 * A host that never becomes ready, refuses the call, or answers after [timeoutMillis] yields no
 * data rather than an error: the roster keeps drawing REST rows, and a bot tap shows the iOS
 * `missingChat` refusal instead of opening or creating anything.
 */
class HermesSocketBotCanonicalSessions(
    private val openTransport: () -> ChatHostTransport,
    private val timeoutMillis: Long = READ_TIMEOUT_MILLIS,
) : BotCanonicalSessions {

    override suspend fun canonicalSessions(): Map<String, CanonicalSessionSummary> =
        gatewayRoster().mapNotNull { (name, row) -> row.canonicalSession?.let { name to it } }.toMap()

    override suspend fun gatewayRoster(): Map<String, BotGatewayRosterRow> =
        withTimeoutOrNull(timeoutMillis) { read(HermesMethod.ProfilesList, INCLUDE_SESSIONS) }
            ?.let(::decodeRoster)
            .orEmpty()

    override suspend fun canonicalChat(profile: String): CanonicalSessionSummary? =
        withTimeoutOrNull(timeoutMillis) {
            read(HermesMethod.SessionList, profileParams(profile))
        }?.let(::decodeChat)

    private suspend fun read(method: String, params: JsonObject): JsonElement? {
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
            if (!isReady) return null

            val answer = CompletableDeferred<JsonElement?>()
            val sent = transport.send(method, params) { frame ->
                when (frame) {
                    is HermesServerFrame.Response -> answer.complete(frame.result)
                    is HermesServerFrame.Failure -> answer.complete(null)
                    is HermesServerFrame.Event -> Unit
                    is HermesServerFrame.ServerRequest -> Unit
                }
            }
            if (sent == null) return null
            answer.await()
        } finally {
            transport.close(CLOSE_REASON)
        }
    }

    private fun decodeRoster(result: JsonElement): Map<String, BotGatewayRosterRow> {
        val response = runCatching {
            HermesJson.decodeFromString<ProfilesResponse>(result.toString())
        }.getOrNull() ?: return emptyMap()
        val rows = LinkedHashMap<String, BotGatewayRosterRow>()
        for (row in response.profiles.orEmpty()) {
            val name = row.name?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            // A blank root identifies no chat: iOS `BotProfile.canonicalID` trims and drops it.
            val canonical = row.canonicalSession?.takeIf { !it.id.isNullOrBlank() }
            rows.putIfAbsent(
                name,
                BotGatewayRosterRow(
                    canonicalSession = canonical,
                    uiMeta = row.uiMeta,
                    uiMetaRevisions = row.uiMetaRevisions,
                    hasAvatar = row.hasAvatar,
                ),
            )
        }
        return rows
    }

    /**
     * The one row `session.list{profile}` answered with, as iOS reads it: `id` is the root,
     * `resolved_id` the tip the host resumes (`HermesConversation.swift:522-530`). Any other
     * number of rows is `BotFailure.missingChat` on iOS and no chat here; a row missing either id
     * is `BotFailure.unsupported` there and no chat here.
     */
    private fun decodeChat(result: JsonElement): CanonicalSessionSummary? {
        val sessions = (result as? JsonObject)?.get("sessions") as? JsonArray ?: return null
        val row = sessions.singleOrNull() as? JsonObject ?: return null
        val root = row.text("id") ?: return null
        val tip = row.text("resolved_id") ?: return null
        return CanonicalSessionSummary(id = root, resolvedId = tip)
    }

    private fun JsonObject.text(key: String): String? =
        (get(key) as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }

    private companion object {
        /** `HermesCall.profilesList(includeSessions: true)`: the rows that carry `canonical_session`. */
        val INCLUDE_SESSIONS: JsonObject = buildJsonObject { put("include_sessions", true) }

        /** `HermesCall.sessionList(profile:)`: the one row a Bot Chat is found by (`identify`). */
        fun profileParams(profile: String): JsonObject = buildJsonObject { put("profile", profile) }

        const val CLOSE_REASON = "roster read finished"

        /** A gateway that does not answer a read-only roster call this soon is not usable. */
        const val READ_TIMEOUT_MILLIS = 10_000L
    }
}
