package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.transport.HermesRoomCalls
import com.uzairansar.hermex.transport.RoomRpc
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * A group room as `groups.capabilities` / `groups.list` / `groups.state` report it
 * (iOS `BotGroupRoom.swift`, `BotGroupRoom.swift:11-63`).
 *
 * Room identity never borrows a display name or a hidden member session ID: [BotGroupRoom.id] is
 * the host's `room_id`, validated by the same [RoomRpc] rule the transport admits.
 */
data class BotRoomCapabilities(
    /** `driver == true` and `groups.list`, `groups.state`, `groups.log` all offered. */
    val enabled: Boolean = false,
    /** The gateway that owns rooms on this host; null when the host doesn't name one. */
    val authority: String? = null,
    /** The most rows one `groups.log` page may carry: `min(200, max(1, max_log_limit))`. */
    val pageLimit: Int = HermesRoomCalls.LOG_WINDOW_LIMIT,
    val methods: Set<String> = emptySet(),
    /**
     * The Profiles a canonical host's `groups.create` will seat for this connection (#1605); null
     * from a dashboard, which names none and seats whoever its roster lists.
     */
    val seatableProfiles: Set<String>? = null,
) {
    companion object {
        /** What an absent, refused or not-yet-read answer means: no rooms at all. */
        val None = BotRoomCapabilities()

        /** iOS `BotRoomCapabilities.init` (`BotGroupRoom.swift:19-26`). Tolerant of every shape. */
        fun fromJson(value: JsonObject): BotRoomCapabilities {
            val methods = (value["methods"] as? JsonArray)
                .orEmpty()
                .mapNotNull { it.textValueOrNull() }
                .toSet()
            val seatable = value["seatable_profiles"] as? JsonArray
            return BotRoomCapabilities(
                enabled = value.flag("driver") == true && methods.containsAll(HermesRoomCalls.REQUIRED_METHODS),
                authority = value.text("authority_gateway_id"),
                pageLimit = ((value["max_log_limit"] as? JsonPrimitive)?.intOrNull ?: 200).coerceIn(
                    minimumValue = 1,
                    maximumValue = HermesRoomCalls.LOG_WINDOW_LIMIT,
                ),
                methods = methods,
                seatableProfiles = seatable?.mapNotNull { it.textValueOrNull() }?.toSet(),
            )
        }
    }
}

/** One room (`BotGroupRoom.swift:29-63`). */
data class BotGroupRoom(
    val id: String,
    val name: String,
    val members: List<Member>,
    /** `updated_at`, epoch seconds. */
    val updatedAt: Double? = null,
    val latestSeq: Int = 0,
    val authority: String? = null,
    val epoch: Int? = null,
    val disbanded: Boolean = false,
) {
    /** One seated bot (`BotGroupRoom.Member`). Identity is the host's `member_id`. */
    data class Member(
        val id: String,
        val profile: String? = null,
        val displayName: String? = null,
        val handle: String? = null,
    ) {
        val name: String get() = displayName ?: handle ?: profile ?: id

        companion object {
            /** Null without a `member_id`: nothing could address the member. */
            fun fromJson(value: JsonObject): Member? {
                val id = value.text("member_id") ?: return null
                return Member(
                    id = id,
                    profile = value.text("profile"),
                    displayName = value.text("display_name"),
                    handle = value.text("handle"),
                )
            }
        }
    }

    /**
     * True when [authority] names a gateway other than the one this room belongs to: the room is
     * read-only from this connection (`BotGroupRoom.swift:59-62`).
     */
    fun isForeign(authority: String?): Boolean {
        if (authority == null) return false
        val owner = this.authority ?: return false
        return owner != authority
    }

    companion object {
        /** Null without a valid `room_id`; the name falls back to the id (`:50-58`). */
        fun fromJson(value: JsonObject): BotGroupRoom? {
            val id = value.text("room_id") ?: return null
            if (!RoomRpc.validId(id)) return null
            return BotGroupRoom(
                id = id,
                name = value.text("name") ?: id,
                members = (value["members"] as? JsonArray)
                    .orEmpty()
                    .mapNotNull { (it as? JsonObject)?.let(Member::fromJson) },
                updatedAt = (value["updated_at"] as? JsonPrimitive)?.doubleOrNull,
                latestSeq = ((value["latest_seq"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0),
                authority = value.text("authority_gateway_id"),
                epoch = (value["authority_epoch"] as? JsonPrimitive)?.intOrNull,
                disbanded = value["disbanded_at"] != null && value["disbanded_at"] !is JsonNull,
            )
        }
    }
}

/** A room's live work state (`BotRoomStatus`, `BotGroupRoom.swift:65-79`). */
data class BotRoomStatus(
    val working: Boolean = false,
    val blocked: Boolean = false,
    val stopping: Int = 0,
    /** `counts.queued + counts.running`: the tasks Stop would cancel. */
    val stoppable: Int = 0,
    val actions: List<BotRoomAction> = emptyList(),
) {
    /** The poll cadence: 2 s while something runs, 10 s when idle (`:78`). */
    val intervalSeconds: Long get() = if (working || blocked || stopping > 0) 2L else 10L

    companion object {
        val None = BotRoomStatus()

        fun fromJson(value: JsonObject): BotRoomStatus {
            val counts = value["counts"] as? JsonObject
            return BotRoomStatus(
                working = value.flag("working") == true,
                blocked = value.flag("blocked") == true,
                stopping = (counts?.int("stopping") ?: 0).coerceAtLeast(0),
                stoppable = (counts?.int("queued") ?: 0).coerceAtLeast(0) +
                    (counts?.int("running") ?: 0).coerceAtLeast(0),
                actions = (value["pending_actions"] as? JsonArray)
                    .orEmpty()
                    .mapNotNull { (it as? JsonObject)?.let(BotRoomAction::fromJson) },
            )
        }
    }
}

/** One row of a room's log (`BotRoomEvent`, `BotGroupRoom.swift:81-124`). */
data class BotRoomEvent(
    val seq: Int,
    val eventId: String? = null,
    val kind: String = "",
    val actor: JsonObject = JsonObject(emptyMap()),
    val payload: JsonObject = JsonObject(emptyMap()),
    /** `created_at`, epoch seconds. */
    val timestamp: Double? = null,
) {
    val threadId: String?
        get() = payload.text("thread_id")?.takeIf(RoomRpc::validId)

    val isMessage: Boolean get() = kind == KIND_MESSAGE_USER || kind == KIND_MESSAGE_MEMBER

    /** The rows the transcript draws; other kinds still advance the cursor (`:105-107`). */
    val visible: Boolean get() = kind in VISIBLE_KINDS

    /** The member this event belongs to, when the room seats one by that id. */
    fun memberIn(room: BotGroupRoom): BotGroupRoom.Member? {
        val id = payload.text("member_id") ?: actor.text("id") ?: return null
        return room.members.firstOrNull { it.id == id }
    }

    /**
     * Who said this, as the transcript labels it. Null when nothing names them; the caller
     * localizes iOS's fallback (`String(localized: "Bot")`).
     */
    fun sender(room: BotGroupRoom): String? =
        actor.text("display_name") ?: memberIn(room)?.name ?: actor.text("profile")

    /**
     * A system row's sentence, as the English template the localization catalogue keys and its
     * one argument. Null for kinds that are not system rows.
     */
    fun systemText(): BotRoomSystemText? = when (kind) {
        KIND_TURN_FAILED -> payload.text("error")
            ?.let { BotRoomSystemText("Failed: %@", it) }
            ?: BotRoomSystemText("Turn failed")
        KIND_TURN_CANCELLED -> BotRoomSystemText("Turn cancelled")
        KIND_STOP_REQUESTED -> BotRoomSystemText("Stop requested")
        KIND_ROOM_RENAMED -> BotRoomSystemText("Room renamed to %@", payload.text("name").orEmpty())
        else -> null
    }

    companion object {
        const val KIND_MESSAGE_USER = "message.user"
        const val KIND_MESSAGE_MEMBER = "message.member"
        const val KIND_TURN_FAILED = "turn.failed"
        const val KIND_TURN_CANCELLED = "turn.cancelled"
        const val KIND_STOP_REQUESTED = "room.stop_requested"
        const val KIND_ROOM_RENAMED = "room.renamed"

        private val VISIBLE_KINDS = setOf(
            KIND_MESSAGE_USER,
            KIND_MESSAGE_MEMBER,
            KIND_TURN_FAILED,
            KIND_TURN_CANCELLED,
            KIND_STOP_REQUESTED,
            KIND_ROOM_RENAMED,
        )

        /** Null without a positive `seq`: the cursor is a sequence, not a row number. */
        fun fromJson(value: JsonObject): BotRoomEvent? {
            val seq = value.int("seq") ?: return null
            if (seq <= 0) return null
            return BotRoomEvent(
                seq = seq,
                eventId = value.text("event_id"),
                kind = value.text("kind").orEmpty(),
                actor = value["actor"] as? JsonObject ?: JsonObject(emptyMap()),
                payload = value["payload"] as? JsonObject ?: JsonObject(emptyMap()),
                timestamp = (value["created_at"] as? JsonPrimitive)?.doubleOrNull,
            )
        }

        /**
         * True once the user or a member has said something. System rows such as a rename don't
         * count, so a room renamed before its first message is new (`:100-104`).
         */
        fun hasConversation(events: Sequence<BotRoomEvent>): Boolean =
            events.any { it.kind == KIND_MESSAGE_USER || it.kind == KIND_MESSAGE_MEMBER }
    }
}

/** A localized-ready system sentence: an English catalogue key plus its one `%@` argument. */
data class BotRoomSystemText(val template: String, val argument: String? = null)

/**
 * A loaded projection, not a claim about the server's complete thread history
 * (`BotRoomThread`, `BotGroupRoom.swift:126-147`).
 */
data class BotRoomThread(
    val id: String,
    val events: List<BotRoomEvent>,
    val historyIsPartial: Boolean,
) {
    val messages: List<BotRoomEvent> get() = events.filter { it.isMessage }

    /** The opening user message, only when the history is whole and starts with one. */
    val root: BotRoomEvent?
        get() = if (historyIsPartial) {
            null
        } else {
            messages.firstOrNull()?.takeIf { it.kind == BotRoomEvent.KIND_MESSAGE_USER }
        }

    val replyCount: Int get() = messages.size - if (root == null) 0 else 1

    val latest: BotRoomEvent get() = events.last()

    companion object {
        /** Threads newest first, keyed by `payload.thread_id` (`:139-146`). */
        fun group(events: List<BotRoomEvent>, hasEarlier: Boolean): List<BotRoomThread> {
            val groups = LinkedHashMap<String, MutableList<BotRoomEvent>>()
            for (event in events) {
                val id = event.threadId ?: continue
                groups.getOrPut(id) { mutableListOf() }.add(event)
            }
            return groups.map { (id, rows) -> BotRoomThread(id, rows, hasEarlier) }
                .sortedByDescending { it.latest.seq }
        }
    }
}

/**
 * The pure replay seam (`BotRoomLog`, `BotGroupRoom.swift:149-185`). Invisible events still
 * advance the cursor and occupy their sequence number. An unchanged page leaves the visible
 * transcript untouched.
 *
 * Kotlin port notes: iOS mutates a struct in place; this class exposes the same `cursor`,
 * `earlierBoundary` and `events` read-only and mutates in place, and [recentWindow] answers a copy
 * so a saved window never shrinks the loaded one.
 */
class BotRoomLog {
    var cursor: Int = 0
        private set
    var earlierBoundary: Int = 0
        private set
    var events: List<BotRoomEvent> = emptyList()
        private set
    private val seen = mutableSetOf<Int>()

    /** A copy holding only the newest 500 rows, its cursor and its replay marks. */
    fun recentWindow(): BotRoomLog {
        val result = copyOf()
        if (events.size > 500) {
            result.events = events.takeLast(500)
            result.earlierBoundary = maxOf(earlierBoundary, result.events.first().seq - 1)
        }
        result.seen.clear()
        result.seen.addAll(result.events.map { it.seq })
        return result
    }

    /** Starts a fresh log at the window that ends with [latest]. */
    fun begin(latest: Int) {
        cursor = windowStart(latest)
        earlierBoundary = cursor
        events = emptyList()
        seen.clear()
    }

    /** Records that the window before [start] is now loaded. */
    fun loadedEarlier(from: Int) {
        earlierBoundary = from
    }

    /**
     * An acknowledgment can arrive ahead of unread log events. Insert its bubble without
     * skipping those events on the next log read (`:171-178`).
     */
    fun acknowledge(event: JsonObject) {
        val previous = cursor
        apply(JsonObject(mapOf("events" to JsonArray(listOf(event)))))
        cursor = previous
    }

    /** Commits one `groups.log` page (`:179-184`). */
    fun apply(page: JsonObject) {
        val fresh = (page["events"] as? JsonArray)
            .orEmpty()
            .mapNotNull { (it as? JsonObject)?.let(BotRoomEvent::fromJson) }
            .filter { seen.add(it.seq) }
        cursor = maxOf(cursor, page.int("cursor") ?: 0, fresh.maxOfOrNull { it.seq } ?: 0)
        val visible = fresh.filter { it.visible }
        if (visible.isNotEmpty()) events = (events + visible).sortedBy { it.seq }
    }

    private fun copyOf(): BotRoomLog {
        val copy = BotRoomLog()
        copy.cursor = cursor
        copy.earlierBoundary = earlierBoundary
        copy.events = events
        copy.seen.addAll(seen)
        return copy
    }

    companion object {
        /** `max(0, sequence - 200)`: where the 200-row log window before [sequence] starts. */
        fun windowStart(before: Int): Int = maxOf(0, before - HermesRoomCalls.LOG_WINDOW_LIMIT)
    }
}

/**
 * Room identifier, text and name rules shared by the room screens and the transport's admission
 * (iOS `BotRoomRPC`, `BotGroupRoom.swift:189-199`). The rules live in [RoomRpc] so the transport
 * can refuse a frame without depending on this layer; this is the name the room models use.
 */
object BotRoomRPC {
    fun validID(id: String): Boolean = RoomRpc.validId(id)

    fun validText(text: String): Boolean = RoomRpc.validText(text)

    fun validName(name: String): Boolean = RoomRpc.validName(name)
}

/**
 * What a refused room call means (iOS `BotRoomFailure`, `BotGroupRoom.swift:201-211`). [message]
 * is the English catalogue key the UI localizes; null means the host's own sentence is the answer.
 */
data class BotRoomFailure(
    val code: Int,
    val reason: String? = null,
) {
    /** The room's stored history is gone (`4114` / `room_history_expired`). */
    val expired: Boolean get() = code == 4114 || reason == "room_history_expired"

    /** The gateway predates rooms (`4123`). */
    val needsGatewayRestart: Boolean get() = code == 4123

    /** A canonical host refused a retry or discard because the task moved on (#1605). */
    val staleGeneration: Boolean get() = reason == "stale_generation"

    /** The catalogue key for this refusal, or null when the caller shows the host's own words. */
    val message: String?
        get() = when {
            expired -> "This room’s history is no longer available."
            needsGatewayRestart -> "Restart the Hermes gateway on your Mac, then reconnect."
            staleGeneration -> "This chat changed on the server. Reopen it and try again."
            else -> null
        }
}

/** Reads a string field, trimmed, null when absent, non-string or blank. */
internal fun JsonObject.text(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

/** Reads an int field, null when absent or not a number. */
internal fun JsonObject.int(key: String): Int? = (get(key) as? JsonPrimitive)?.intOrNull

/** `BotJSON.flag`: only a literal JSON `true` is true. */
internal fun JsonObject.flag(key: String): Boolean? =
    (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

private fun JsonElement.textValueOrNull(): String? =
    (this as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
