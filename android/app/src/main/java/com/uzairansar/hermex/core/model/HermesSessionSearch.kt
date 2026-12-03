package com.uzairansar.hermex.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * One `GET /api/sessions/search` reply of a Hermes host (iOS `HermesSessionSearch`,
 * `HermesSessionPage.swift:172-192`): a Profile's matches for one query, id matches first, then
 * message-content matches, one per compression lineage, archived and hidden sessions included,
 * except a room's ([HermesSessionSearchResult.isRoomSession]). A result that can't be read is
 * skipped; a reply without `results` is a failed read, so a host older than the route says so
 * instead of reporting an empty search.
 */
@Serializable(with = HermesSessionSearchSerializer::class)
data class HermesSessionSearch(
    val results: List<HermesSessionSearchResult>,
)

/**
 * One search match: the session as a list row and the message text it matched on.
 *
 * [sessionId] is the compression lineage's tip, the key a chat opens by, and [lineageRoot] the
 * identity it merges with the list's rows by. The reply carries no `pinned`, `unread`, `hidden`
 * or `cwd`, so a loaded row keeps its own.
 */
@Serializable
data class HermesSessionSearchResult(
    @Serializable(with = LossyNullableStringSerializer::class)
    @SerialName("session_id") val sessionId: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class)
    val id: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class)
    val title: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class)
    val preview: String? = null,
    @Serializable(with = LossyNullableBooleanSerializer::class)
    val archived: Boolean? = null,
    @Serializable(with = LossyNullableStringSerializer::class)
    val model: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class)
    val profile: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class)
    val source: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class)
    @SerialName("lineage_root") val lineageRoot: String? = null,
    @Serializable(with = LossyNullableDoubleSerializer::class)
    @SerialName("last_active") val lastActive: Double? = null,
    @Serializable(with = LossyNullableDoubleSerializer::class)
    @SerialName("session_started") val sessionStarted: Double? = null,
    @Serializable(with = LossyNullableDoubleSerializer::class)
    @SerialName("started_at") val startedAt: Double? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("message_count") val messageCount: Int? = null,
    @Serializable(with = LossyNullableStringSerializer::class)
    @SerialName("parent_session_id") val parentSessionId: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class)
    val snippet: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class)
    val role: String? = null,
) {
    /** The session this match opens, `session_id` first and `id` only as the older host's spelling. */
    val rowId: String?
        get() = sessionId.nonEmpty() ?: id.nonEmpty()

    /** What the list merges this match by, as a list row's identity: the lineage's root. */
    val identity: String?
        get() = lineageRoot.nonEmpty() ?: rowId

    /**
     * A content match's FTS `snippet()`, nil for an id match (whose snippet only repeats the
     * preview) and for a match without text. Marks `>>>`/`<<<` are read by
     * [com.uzairansar.hermex.ui.sessions.SessionSearchExcerpt.fromHermesSnippet].
     */
    val contentSnippet: String?
        get() = if (role.nonEmpty() == null) null else snippet.nonEmpty()

    /** A bot's canonical Bot Chat: the reply carries no `hidden`, so its exact title tells. */
    val isBotChat: Boolean
        get() = title == BOT_CHAT_TITLE

    /**
     * A group room's session (`Group: <room id>`, and Desktop's older `Group: <name> · …`): a
     * regular chat opened on one fails to send or desyncs the room, so it is never a match.
     * The reply carries no `hidden`, so `hidden != false` holds and the title alone tells.
     */
    val isRoomSession: Boolean
        get() = title?.startsWith(ROOM_TITLE_PREFIX) == true

    /**
     * The row as the sessions list shows it (iOS `HermesSessionRow.summary(in:)`, `:130-141`),
     * in [defaultProfile] unless the result names its own. A Bot Chat names its bot's Profile,
     * since every bot's has the same title. `last_active` falls back to `session_started` for a
     * content match the host sent without the session's row.
     */
    fun toSummary(defaultProfile: String): SessionSummary? {
        val sessionId = rowId ?: return null
        val profile = this.profile.nonEmpty() ?: defaultProfile
        val identity = this.identity ?: sessionId

        return SessionSummary(
            sessionId = sessionId,
            title = if (isBotChat) "$BOT_CHAT_TITLE · $profile" else title?.trim()?.takeIf { it.isNotEmpty() },
            model = model?.trim()?.takeIf { it.isNotEmpty() },
            messageCount = messageCount,
            createdAt = startedAt ?: sessionStarted,
            lastMessageAt = lastActive ?: sessionStarted,
            archived = archived,
            profile = profile,
            sessionSource = source.nonEmpty(),
            parentSessionId = parentSessionId.nonEmpty(),
            lineageRootId = lineageRoot.nonEmpty(),
            hermes = SessionSummary.Hermes(lineageRoot = identity),
        )
    }

    companion object {
        private const val BOT_CHAT_TITLE = "Bot Chat"
        private const val ROOM_TITLE_PREFIX = "Group: "
    }
}

private fun String?.nonEmpty(): String? = this?.takeIf { it.isNotEmpty() }

/**
 * Reads `results` one slot at a time, so a match that can't be read is skipped instead of
 * failing the whole reply, and drops a room's session (iOS `HermesSession.init(from:)`,
 * `HermesSessionPage.swift:172-192`). A reply with no `results` array is a failed read, exactly
 * as Apple's decoder throws there.
 */
object HermesSessionSearchSerializer : KSerializer<HermesSessionSearch> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("HermesSessionSearch")

    override fun deserialize(decoder: Decoder): HermesSessionSearch {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("A session search reply is JSON.")
        val body = jsonDecoder.decodeJsonElement() as? JsonObject
            ?: throw SerializationException("A session search reply is an object.")
        val slots = body["results"] as? JsonArray
            ?: throw SerializationException("A session search reply without results")

        val results = slots.mapNotNull { slot ->
            runCatching { jsonDecoder.json.decodeFromJsonElement<HermesSessionSearchResult>(slot) }.getOrNull()
        }.filter { it.rowId != null && !it.isRoomSession }

        return HermesSessionSearch(results)
    }

    override fun serialize(encoder: Encoder, value: HermesSessionSearch) {
        throw UnsupportedOperationException("A session search reply is only ever read.")
    }
}
