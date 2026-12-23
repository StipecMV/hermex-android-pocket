package com.uzairansar.hermex.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** iOS `HermesREST.sessionPageSize`: the host's session-list page. */
const val HERMES_SESSION_PAGE_SIZE = 100

/**
 * One `GET /api/sessions` page of a Hermes host (iOS `HermesSessionPage`,
 * `HermesSessionPage.swift:7-31`). Ordinary paging ignores `total`; the source-scoped cron list
 * uses it only for its count badge. A row that can't be read is skipped yet still counts in
 * [count], so it never ends paging early. A page without its `sessions` list is a failed read,
 * not an empty Profile.
 */
@Serializable(with = HermesSessionPageSerializer::class)
data class HermesSessionPage(
    val rows: List<HermesSessionRow>,
    /** How many rows the host sent, readable or not. */
    val count: Int = rows.size,
    /** Source-scoped total, used only by the scheduled section badge, never to end paging. */
    val total: Int? = null,
)

/**
 * One session row of a Hermes Profile's list (iOS `HermesSessionRow`,
 * `HermesSessionPage.swift:34-137`). Every field but [id] is optional, and unknown ones are
 * ignored. A row's identity is its `_lineage_root_id`, which only a legacy compression chain
 * carries, else its [id]; it is opened and changed by [id], that chain's tip.
 */
data class HermesSessionRow(
    val id: String,
    val source: String? = null,
    /** The client that made a `local` row (`cli`, `tui`, `acp`, `desktop`). */
    val createdSource: String? = null,
    val title: String? = null,
    val preview: String? = null,
    val lastActive: Double? = null,
    val startedAt: Double? = null,
    val pinned: Boolean? = null,
    val archived: Boolean? = null,
    /** The host's read mark. A session no client has marked reads as read. */
    val unread: Boolean? = null,
    /** Hidden from the list, as a bot's Bot Chat is. */
    val hidden: Boolean? = null,
    val model: String? = null,
    val cwd: String? = null,
    val messageCount: Int? = null,
    val profile: String? = null,
    val parentSessionId: String? = null,
    val lineageRootId: String? = null,
    /**
     * The counters a sidebar write on the row is fenced on (#558): the host's `runtime_revision`
     * and `runtime_generation`. Absent on a host that predates the fence.
     */
    val runtimeRevision: Int? = null,
    val runtimeGeneration: Int? = null,
) {
    val identity: String
        get() = lineageRootId?.takeIf { it.isNotEmpty() } ?: id

    /** A bot's canonical Bot Chat: hidden, under its exact title. */
    val isBotChat: Boolean
        get() = hidden == true && title == BOT_CHAT_TITLE

    /** A group room's session: hidden, titled `Group: <room id>`. */
    val isRoomSession: Boolean
        get() = hidden != false && title?.startsWith(ROOM_TITLE_PREFIX) == true

    /** The Bot Chat root this row's chat caches under, or null for any other row. */
    val botChatRoot: String?
        get() {
            if (hidden != true) return null
            if (title == BOT_CHAT_TITLE) return identity
            return if (title == BOT_CHAT_TITLE + " (continued)") lineageRootId else null
        }

    /**
     * The row as the session list shows it (iOS `HermesSessionRow.summary(in:project:)`,
     * `HermesSessionPage.swift:130-141`), in [profile] unless the row names its own.
     */
    fun summary(profile: String, project: String? = null): SessionSummary {
        val rowProfile = this.profile?.takeIf { it.isNotEmpty() } ?: profile
        val origin = if (source == "local") createdSource?.takeIf { it.isNotEmpty() } ?: source else source
        return SessionSummary(
            sessionId = id,
            title = if (isBotChat) "$BOT_CHAT_TITLE · $rowProfile" else HermesReferences.title(title),
            workspace = cwd,
            model = model,
            messageCount = messageCount,
            createdAt = startedAt,
            lastMessageAt = lastActive,
            pinned = pinned,
            archived = archived,
            projectId = project,
            profile = rowProfile,
            sessionSource = origin,
            parentSessionId = parentSessionId,
            lineageRootId = lineageRootId,
            hermes = SessionSummary.Hermes(
                lineageRoot = identity,
                unread = unread == true,
                isBotChat = isBotChat,
                runtimeRevision = runtimeRevision,
                runtimeGeneration = runtimeGeneration,
            ),
        )
    }

    companion object {
        private const val BOT_CHAT_TITLE = "Bot Chat"
        private const val ROOM_TITLE_PREFIX = "Group: "

        /**
         * Reads one row tolerantly: a missing/empty/non-scalar `id` makes the row unreadable
         * (null), every other field is lossy, and unknown keys are ignored.
         */
        fun fromJson(row: JsonObject): HermesSessionRow? {
            val id = row.lossyString("id")?.takeIf { it.isNotEmpty() } ?: return null
            val root = row.lossyString("_lineage_root_id")?.takeIf { it.isNotEmpty() }
            return HermesSessionRow(
                id = id,
                source = row.lossyString("source"),
                createdSource = row.lossyString("created_source"),
                title = row.lossyString("title"),
                preview = row.lossyString("preview"),
                lastActive = row.lossyDouble("last_active"),
                startedAt = row.lossyDouble("started_at"),
                pinned = row.lossyBool("pinned"),
                archived = row.lossyBool("archived"),
                unread = row.lossyBool("unread"),
                hidden = row.lossyBool("hidden"),
                model = row.lossyString("model"),
                cwd = row.lossyString("cwd"),
                messageCount = row.lossyInt("message_count"),
                profile = row.lossyString("profile"),
                parentSessionId = row.lossyString("parent_session_id"),
                lineageRootId = root,
                runtimeRevision = row.lossyInt("runtime_revision"),
                runtimeGeneration = row.lossyInt("runtime_generation"),
            )
        }

        private fun JsonObject.lossyString(key: String): String? = when (val value = this[key]) {
            null, JsonNull -> null
            is JsonPrimitive -> value.contentOrNull
            else -> null
        }

        private fun JsonObject.lossyDouble(key: String): Double? = when (val value = this[key]) {
            null, JsonNull -> null
            is JsonPrimitive -> (value.doubleOrNull ?: value.contentOrNull?.toDoubleOrNull())?.takeIf { it.isFinite() }
            else -> null
        }

        private fun JsonObject.lossyInt(key: String): Int? = when (val value = this[key]) {
            null, JsonNull -> null
            is JsonPrimitive -> value.intOrNull ?: value.contentOrNull?.toIntOrNull()
            else -> null
        }

        private fun JsonObject.lossyBool(key: String): Boolean? = when (val value = this[key]) {
            null, JsonNull -> null
            is JsonPrimitive -> value.booleanOrNull ?: when (value.contentOrNull?.trim()?.lowercase()) {
                "true", "1", "yes", "on" -> true
                "false", "0", "no", "off" -> false
                else -> null
            }
            else -> null
        }
    }
}

/**
 * A Hermes Profile's list across the pages read so far (iOS `HermesSessionPages`,
 * `HermesSessionPage.swift:221-292`). Every page repeats each pinned row its own rows missed,
 * archived ones included, and rows shift between pages as sessions move, so a row is kept once,
 * by identity, and an archived one never appears in the ordinary list.
 */
data class HermesSessionPages(
    /** True for the Archived screen's pages. */
    val archived: Boolean = false,
    private val rows: List<HermesSessionRow> = emptyList(),
    /** Where the next page starts. */
    val nextOffset: Int = 0,
    /** False once a page shows the list's end. */
    val hasMore: Boolean = true,
    private val identities: Set<String> = emptySet(),
    val total: Int? = null,
) {
    val totalCount: Int
        get() = total ?: rows.size

    val allRows: List<HermesSessionRow>
        get() = rows

    /**
     * Adds the page read at [nextOffset]. One shorter than a full page ends the list. A page at
     * least that long reads on, unless it brought no new row.
     */
    fun append(page: HermesSessionPage): HermesSessionPages {
        val newRows = rows.toMutableList()
        val newIdentities = identities.toMutableSet()
        var added = 0
        for (row in page.rows) {
            if ((row.archived == true) == archived && newIdentities.add(row.identity)) {
                added += 1
                if (!row.isRoomSession) newRows.add(row)
            }
        }
        return copy(
            rows = newRows,
            nextOffset = nextOffset + HERMES_SESSION_PAGE_SIZE,
            hasMore = page.count >= HERMES_SESSION_PAGE_SIZE && added > 0,
            identities = newIdentities,
            total = page.total,
        )
    }

    /** The row this phone changed, opened and changed by `id`. */
    fun row(id: String): HermesSessionRow? = rows.firstOrNull { it.id == id }

    /**
     * These pages with the row [id] pinned or unpinned (#551): what a host write the host
     * confirmed changed, so the list shows it before the reload answers. Unchanged when the
     * pages hold no such row.
     */
    fun withPinned(id: String, pinned: Boolean): HermesSessionPages =
        if (rows.none { it.id == id }) {
            this
        } else {
            copy(rows = rows.map { row -> if (row.id == id) row.copy(pinned = pinned) else row })
        }
}

/**
 * The Sessions list's pages, by Profile (iOS `HermesProfilePages`,
 * `HermesSessionPage.swift:295-346`): one Profile's, or every Profile's for "All Profiles".
 * The host lists one Profile at a time, so a merged list holds back each row older than the
 * oldest row some Profile with more pages has read.
 */
data class HermesProfilePages(
    private val pages: Map<String, HermesSessionPages> = emptyMap(),
    private val defaultArchived: Boolean = false,
) {
    /** The pages read of [profile]'s list; none yet when it was never read. */
    operator fun get(profile: String): HermesSessionPages =
        pages[profile] ?: HermesSessionPages(archived = defaultArchived)

    fun withProfile(profile: String, value: HermesSessionPages): HermesProfilePages =
        HermesProfilePages(pages + (profile to value), defaultArchived)

    val isEmpty: Boolean
        get() = pages.isEmpty()

    /** More of some Profile's sessions wait on the host. */
    val hasMore: Boolean
        get() = pages.values.any { it.hasMore }

    val totalCount: Int
        get() = pages.values.sumOf { it.totalCount }

    /** The rows to show, each with the Profile whose list holds it, in each list's order. */
    val rows: List<Pair<String, HermesSessionRow>>
        get() {
            val frontier = if (pages.size > 1) frontier() else null
            return pages.keys.sorted().flatMap { profile ->
                pages.getValue(profile).allRows.mapNotNull { row ->
                    if (frontier != null && row.pinned != true && recency(row) < frontier) {
                        null
                    } else {
                        profile to row
                    }
                }
            }
        }

    /** The Profile whose list holds the row [id]. */
    fun profileHolding(id: String): String? =
        pages.entries.firstOrNull { (_, value) -> value.row(id) != null }?.key

    /** Every Profile's pages with the row [id] pinned or unpinned, when one holds it (#551). */
    fun withPinned(id: String, pinned: Boolean): HermesProfilePages {
        val profile = profileHolding(id) ?: return this
        val updated = this[profile].withPinned(id, pinned)
        return if (updated === this[profile]) this else withProfile(profile, updated)
    }

    /**
     * The newest of the oldest unpinned rows each Profile with more pages has read; null when
     * none has more. A Profile whose pages hold only pinned rows holds nothing back.
     */
    private fun frontier(): Double? =
        pages.values
            .filter { it.hasMore }
            .mapNotNull { page ->
                page.allRows.filter { it.pinned != true }.map(::recency).minOrNull()
            }
            .maxOrNull()

    private companion object {
        fun recency(row: HermesSessionRow): Double = row.lastActive ?: row.startedAt ?: 0.0
    }
}

/**
 * Reads a `GET /api/sessions` page one slot at a time: a slot that can't be read is skipped yet
 * still counts in [HermesSessionPage.count], and a reply without its `sessions` list is a failed
 * read (iOS `HermesSessionPage.init(from:)`).
 */
object HermesSessionPageSerializer : KSerializer<HermesSessionPage> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("HermesSessionPage")

    override fun deserialize(decoder: Decoder): HermesSessionPage {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("A session page reply is JSON.")
        val body = jsonDecoder.decodeJsonElement() as? JsonObject
            ?: throw SerializationException("A session page reply is an object.")
        val slots = body["sessions"] as? JsonArray
            ?: throw SerializationException("A session page reply without its sessions list.")
        val rows = slots.mapNotNull { slot ->
            (slot as? JsonObject)?.let(HermesSessionRow::fromJson)
        }
        val total = (body["total"] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
        return HermesSessionPage(rows = rows, count = slots.size, total = total)
    }

    override fun serialize(encoder: Encoder, value: HermesSessionPage) {
        throw UnsupportedOperationException("A session page reply is only ever read.")
    }
}
