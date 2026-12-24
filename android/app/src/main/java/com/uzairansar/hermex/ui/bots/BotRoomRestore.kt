package com.uzairansar.hermex.ui.bots

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One saved message able to be replayed into a room's timeline (iOS
 * `BotHistoryCache.Message.roomEvent`, `BotHistoryCache.swift:29-37`): the room event fields and
 * nothing else. [seq] is what the log keys on; a message without one cannot be replayed.
 */
data class BotRoomReplayMessage(
    val role: String,
    val text: String,
    val seq: Int? = null,
    val sender: String? = null,
    val memberId: String? = null,
    val timestamp: Double? = null,
    val threadId: String? = null,
    val eventId: String? = null,
)

/**
 * The replay half of a saved room transcript (iOS `BotHistoryCache.Snapshot.replayPage` /
 * `earlierBoundary`, `BotHistoryCache.swift:47-58`): [messages] oldest first, [cursor] the last
 * sequence the snapshot read, [earlierBoundary] the sequence the window before the saved rows
 * ends at (null when nothing before them was loaded).
 */
data class BotRoomReplay(
    val messages: List<BotRoomReplayMessage>,
    val cursor: Int = 0,
    val earlierBoundary: Int? = null,
)

/**
 * The seam a room reader restores its saved transcript through (iOS `BotHistoryCache.roomHistory`,
 * `BotHistoryCache.swift:158-166`): the phone-local snapshot of one room, or null when this phone
 * has never saved it, the snapshot expired, or the file could not be read. A reader treats every
 * failure as "no snapshot" so opening a room never depends on the cache.
 */
fun interface BotRoomRestorer {
    suspend fun savedRoom(roomId: String): BotRoomReplay?
}

/**
 * The replay of a saved room snapshot into the timeline before the host answers (#566 S2
 * residual, iOS `BotRoomReader.restore(cached)`, `BotRoomReader.swift:471-477`; the in-memory
 * `BotRecentTranscripts` half is the reader's own `log`, which survives a `leave`/`open` of the
 * same room).
 *
 * The restored log is a plain [BotRoomLog]: the saved rows are applied as one page whose cursor
 * is the snapshot's, and the snapshot's earlier boundary is recorded so "Load earlier" stays
 * offered. The host's own window then extends or replaces it — the reader reads `groups.log`
 * from the restored cursor, so newer events land behind the replayed rows and a host whose
 * latest sequence is behind the snapshot starts a fresh window as before.
 *
 * Tolerant by construction: null, an empty snapshot, rows without a positive sequence and
 * out-of-range cursors all yield null or the rows that are usable, never a throw.
 */
object BotRoomRestore {
    /** The log a saved [replay] restores, or null when there is nothing to replay. */
    fun restored(replay: BotRoomReplay?): BotRoomLog? {
        if (replay == null) return null
        val page = replayPage(replay)
        val events = page["events"] as? JsonArray ?: return null
        val cursor = (replay.cursor).coerceAtLeast(0)
        if (events.isEmpty() && cursor <= 0) return null
        val log = BotRoomLog()
        log.apply(page)
        log.loadedEarlier((replay.earlierBoundary ?: 0).coerceAtLeast(0))
        return log
    }

    /**
     * The `groups.log`-shaped page a snapshot replays as (iOS `Snapshot.replayPage`): every
     * message that carries a positive sequence as a room event, with the snapshot's cursor.
     */
    fun replayPage(replay: BotRoomReplay): JsonObject = JsonObject(
        mapOf(
            "events" to JsonArray(replay.messages.mapNotNull(::roomEvent)),
            "cursor" to JsonPrimitive(replay.cursor.coerceAtLeast(0)),
        ),
    )

    private fun roomEvent(message: BotRoomReplayMessage): JsonObject? {
        val seq = message.seq ?: return null
        if (seq <= 0) return null
        return JsonObject(
            mapOf(
                "seq" to JsonPrimitive(seq),
                "kind" to JsonPrimitive(message.role),
                "event_id" to message.eventId.orNull(),
                "actor" to JsonObject(
                    mapOf(
                        "id" to message.memberId.orNull(),
                        "display_name" to message.sender.orNull(),
                    ),
                ),
                "payload" to JsonObject(
                    mapOf(
                        "text" to JsonPrimitive(message.text),
                        "thread_id" to message.threadId.orNull(),
                    ),
                ),
                "created_at" to (message.timestamp?.let(::JsonPrimitive) ?: JsonNull),
            ),
        )
    }

    private fun String?.orNull(): JsonElement = this?.let(::JsonPrimitive) ?: JsonNull
}

/**
 * Binds [serverKey]'s saved room history to the restorer a room reader replays from (iOS
 * `BotHistoryCache.roomHistory`, `BotHistoryCache.swift:158-166`). The read hops to
 * [Dispatchers.IO] so opening a room never touches the history file on a main thread; a snapshot
 * that is missing, expired or undecodable answers null, which the reader treats as "this phone
 * has never seen the room".
 */
fun BotHistoryCache.restorer(serverKey: String): BotRoomRestorer =
    BotRoomRestorer { roomId ->
        withContext(Dispatchers.IO) { roomHistory(serverKey, roomId)?.toReplay() }
    }

/** The replay half of a saved snapshot (iOS `Snapshot.replayPage` + `earlierBoundary`). */
fun BotHistorySnapshot.toReplay(): BotRoomReplay = BotRoomReplay(
    messages = messages.map { message ->
        BotRoomReplayMessage(
            role = message.role,
            text = message.text,
            seq = message.seq,
            sender = message.sender,
            memberId = message.memberId,
            timestamp = message.timestamp,
            threadId = message.threadId,
            eventId = message.eventId,
        )
    },
    cursor = cursor ?: 0,
    earlierBoundary = earlierBoundary,
)
