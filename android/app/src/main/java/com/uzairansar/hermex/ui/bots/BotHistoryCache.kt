package com.uzairansar.hermex.ui.bots

import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * One saved room message (iOS `BotHistoryCache.Message`, `BotHistoryCache.swift:17-38`).
 * Only `message.user` / `message.member` rows with a non-empty text are kept, and nothing
 * secret is stored: the shape is the wire's own event fields and nothing else.
 */
@Serializable
data class BotHistoryMessage(
    val id: String,
    val role: String,
    val text: String,
    val seq: Int? = null,
    val sender: String? = null,
    val memberId: String? = null,
    val timestamp: Double? = null,
    val threadId: String? = null,
    val eventId: String? = null,
)

/** One room's saved transcript (iOS `BotHistoryCache.Snapshot`, `BotHistoryCache.swift:39-59`). */
@Serializable
data class BotHistorySnapshot(
    val id: String,
    val serverKey: String,
    val roomId: String,
    val roomName: String? = null,
    val savedAtMillis: Long,
    val messages: List<BotHistoryMessage>,
    val cursor: Int? = null,
    val earlierBoundary: Int? = null,
) {
    /** The room as the saved transcript remembers it, for a hit whose room the roster forgot. */
    val cachedRoom: BotGroupRoom
        get() = BotGroupRoom(id = roomId, name = roomName ?: roomId, members = emptyList())
}

/** One search hit inside the saved transcripts (iOS `BotHistoryCache.Hit`, `:60-65`). */
data class BotHistoryHit(
    val snapshot: BotHistorySnapshot,
    val message: BotHistoryMessage,
    val excerpt: String,
) {
    val id: String get() = "${snapshot.id}/${message.id}"
}

/** The seam a room reader writes its pages into (iOS `BotHistoryCache.appendRoom`). */
fun interface BotHistoryRecorder {
    suspend fun appendRoom(
        room: BotGroupRoom,
        events: List<BotRoomEvent>,
        cursor: Int,
        since: Int,
        receivedAtMillis: Long,
    )
}

/** The seam the Bots search reads saved messages through (iOS `BotHistoryCache.search`). */
fun interface BotHistorySearcher {
    suspend fun search(query: String, roomIds: Set<String>?): List<BotHistoryHit>
}

/**
 * The phone-local saved room history (#566 S2 residual, iOS `BotHistoryCache`,
 * `BotHistoryCache.swift:4-252`): the newest messages of every room this phone has opened,
 * keyed per server and per room, so the Bots search finds a message after its room scrolled
 * past or the host's own history is gone.
 *
 * Port notes: iOS keeps one `history.json` in the Caches directory under a SHA-256 of the
 * server URL plus a connection UUID. Android has no keychain connection identity, so the caller
 * supplies the per-server key (`ServerRegistry.normalizedId`); one file holds every server's
 * rooms, each snapshot tagged with its server and room id. The bounds are iOS's: 500 messages
 * per room, 16 KiB per message, 100 snapshots, 8 MiB of file, 30 days of life, 100 hits, and a
 * cursor-only refresh writes at most every 10 minutes. A file that cannot be decoded is treated
 * as empty (the next save replaces it) instead of failing the read.
 *
 * Only `message.user` / `message.member` rows with text are saved, exactly as iOS filters
 * them (`:132-134`); a disbanded room, a read older than the room's clear mark, or a page whose
 * cursor moved backwards is ignored (`:120-123`). All calls are synchronized on the instance.
 */
class BotHistoryCache(
    private val directory: File?,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var loaded = false
    private var lastRoomWriteAt = Long.MIN_VALUE
    private val snapshots = mutableListOf<BotHistorySnapshot>()

    /**
     * Searches every saved room of [serverKey] for [query], case-insensitively, newest snapshot
     * and newest message first (iOS `search(_:scope:roomIDs:now:)`, `:90-114`). [roomIds]
     * narrows the search to the rooms the roster still lists; null searches every saved room.
     * Each hit carries an excerpt with up to [EXCERPT_BEFORE] characters before the match and
     * [EXCERPT_AFTER] after it, ellipsized where the message was cut. Stops at [MAXIMUM_HITS].
     */
    @Synchronized
    fun search(
        serverKey: String,
        query: String,
        roomIds: Set<String>? = null,
        nowMillis: Long = now(),
    ): List<BotHistoryHit> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        load()
        val before = snapshots.size
        snapshots.removeAll { expired(it, nowMillis) }
        persistPruning(before)
        val hits = mutableListOf<BotHistoryHit>()
        for (snapshot in snapshots.asReversed()) {
            if (snapshot.serverKey != serverKey) continue
            if (roomIds != null && snapshot.roomId !in roomIds) continue
            if (expired(snapshot, nowMillis)) continue
            for (message in snapshot.messages.asReversed()) {
                val index = message.text.indexOf(trimmed, ignoreCase = true)
                if (index < 0) continue
                hits += BotHistoryHit(snapshot = snapshot, message = message, excerpt = excerpt(message.text, index, trimmed.length))
                if (hits.size == MAXIMUM_HITS) return hits
            }
        }
        return hits
    }

    /**
     * Saves the messages a `groups.log` read returned (iOS `appendRoom(key:room:page:since:
     * receivedAt:)`, `:116-156`): [events] are every event of the pages whose last cursor is
     * [cursor], read since [since]. Overlapping reads keep the messages already saved; rows are
     * deduplicated by sequence, sorted, and trimmed to the newest [MAXIMUM_MESSAGES] with the
     * earlier boundary moved past what was dropped.
     */
    @Synchronized
    fun appendRoom(
        serverKey: String,
        room: BotGroupRoom,
        events: List<BotRoomEvent>,
        cursor: Int,
        since: Int,
        receivedAtMillis: Long = now(),
    ) {
        if (serverKey.isEmpty() || room.id.isEmpty()) return
        if (room.disbanded || cursor < since) return
        load()
        val previous = snapshots.firstOrNull { it.serverKey == serverKey && it.roomId == room.id }
        val overlaps = previous != null &&
            since <= (previous.cursor ?: 0) &&
            cursor >= (previous.earlierBoundary ?: 0)
        val rows = if (overlaps) previous?.messages.orEmpty().toMutableList() else mutableListOf()
        val seen = rows.mapNotNull { it.seq }.toMutableSet()
        for (event in events) {
            if (event.seq <= since || event.seq > cursor) continue
            if (event.kind != BotRoomEvent.KIND_MESSAGE_USER && event.kind != BotRoomEvent.KIND_MESSAGE_MEMBER) {
                continue
            }
            val text = event.payload.text("text") ?: continue
            if (text.isEmpty()) continue
            if (text.toByteArray(Charsets.UTF_8).size > MAXIMUM_MESSAGE_BYTES) continue
            if (!seen.add(event.seq)) continue
            rows += BotHistoryMessage(
                id = event.seq.toString(),
                role = event.kind,
                text = text,
                seq = event.seq,
                sender = if (event.kind == BotRoomEvent.KIND_MESSAGE_USER) SELF_SENDER else event.sender(room),
                memberId = event.payload.text("member_id") ?: event.actor.text("id"),
                timestamp = event.timestamp,
                threadId = event.threadId,
                eventId = event.eventId,
            )
        }
        rows.sortBy { it.seq ?: 0 }
        var boundary = if (overlaps) minOf(previous?.earlierBoundary ?: since, since) else since
        if (rows.size > MAXIMUM_MESSAGES) {
            boundary = maxOf(boundary, rows[rows.size - MAXIMUM_MESSAGES - 1].seq ?: boundary)
            val kept = rows.takeLast(MAXIMUM_MESSAGES)
            rows.clear()
            rows.addAll(kept)
        }
        val next = BotHistorySnapshot(
            id = previous?.id ?: UUID.randomUUID().toString(),
            serverKey = serverKey,
            roomId = room.id,
            roomName = room.name,
            savedAtMillis = maxOf(previous?.savedAtMillis ?: receivedAtMillis, receivedAtMillis),
            messages = rows,
            cursor = if (overlaps) maxOf(previous.cursor ?: 0, cursor) else cursor,
            earlierBoundary = boundary,
        )
        val cursorOnly = previous != null &&
            previous.messages == next.messages &&
            previous.earlierBoundary == next.earlierBoundary &&
            previous.roomName == next.roomName
        if (cursorOnly && previous.cursor == next.cursor) return
        snapshots.removeAll { it.serverKey == serverKey && it.roomId == room.id }
        snapshots += next
        if (cursorOnly && receivedAtMillis - lastRoomWriteAt < CURSOR_ONLY_SAVE_INTERVAL_MILLIS) return
        persist(prune(receivedAtMillis))
        lastRoomWriteAt = receivedAtMillis
    }

    /** The saved transcript of one room, after dropping what expired (iOS `roomHistory`, `:158-166`). */
    @Synchronized
    fun roomHistory(serverKey: String, roomId: String, nowMillis: Long = now()): BotHistorySnapshot? {
        load()
        val before = snapshots.size
        snapshots.removeAll { expired(it, nowMillis) }
        persistPruning(before)
        return snapshots.firstOrNull { it.serverKey == serverKey && it.roomId == roomId }
    }

    /** Drops one room's saved transcript (iOS `removeRoom`, `:168-175`). */
    @Synchronized
    fun removeRoom(serverKey: String, roomId: String) {
        load()
        if (snapshots.removeAll { it.serverKey == serverKey && it.roomId == roomId }) persist()
    }

    /**
     * Forgets every room saved for [serverKey] (iOS `removeServer`, `:200-207`): a server the
     * user signed out of or removed keeps no transcript on this phone.
     */
    @Synchronized
    fun removeServer(serverKey: String) {
        load()
        if (snapshots.removeAll { it.serverKey == serverKey }) persist()
    }

    /** Binds [serverKey] to a recorder a room reader writes through. */
    fun recorder(serverKey: String): BotHistoryRecorder =
        BotHistoryRecorder { room, events, cursor, since, receivedAtMillis ->
            appendRoom(serverKey, room, events, cursor, since, receivedAtMillis)
        }

    /**
     * Binds [serverKey] to the searcher the Bots search reads saved messages through. The read
     * hops to [kotlinx.coroutines.Dispatchers.IO] so a search never touches the file on a main thread.
     */
    fun searcher(serverKey: String): BotHistorySearcher =
        BotHistorySearcher { query, roomIds ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                search(serverKey, query, roomIds)
            }
        }

    private fun expired(snapshot: BotHistorySnapshot, nowMillis: Long): Boolean =
        nowMillis - snapshot.savedAtMillis >= LIFETIME_MILLIS

    private fun load() {
        if (loaded) return
        loaded = true
        val file = historyFile() ?: return
        if (!file.isFile) return
        val size = file.length()
        if (size <= 0L || size > MAXIMUM_BYTES * 2) return
        val decoded = runCatching { HISTORY_JSON.decodeFromString<List<BotHistorySnapshot>>(file.readText()) }
            .getOrNull()
            ?: return
        snapshots += decoded.filter { it.roomId.isNotEmpty() && it.serverKey.isNotEmpty() && it.savedAtMillis > 0 }
        lastRoomWriteAt = snapshots.maxOfOrNull { it.savedAtMillis } ?: Long.MIN_VALUE
        val before = snapshots.size
        prune(now())
        persistPruning(before)
    }

    /**
     * Drops expired snapshots, keeps at most [MAXIMUM_SNAPSHOTS], and while the encoded history
     * is larger than [MAXIMUM_BYTES] forgets the oldest snapshot (iOS `prune`, `:225-234`).
     * Returns the encoded history to write, or null when nothing is left.
     */
    private fun prune(nowMillis: Long): ByteArray? {
        snapshots.removeAll { expired(it, nowMillis) }
        if (snapshots.size > MAXIMUM_SNAPSHOTS) {
            snapshots.subList(0, snapshots.size - MAXIMUM_SNAPSHOTS).clear()
        }
        while (snapshots.isNotEmpty()) {
            val encoded = runCatching { HISTORY_JSON.encodeToString(snapshots.toList()) }.getOrNull()
                ?: return null
            val bytes = encoded.toByteArray(Charsets.UTF_8)
            if (bytes.size <= MAXIMUM_BYTES) return bytes
            snapshots.removeAt(0)
        }
        return null
    }

    private fun persistPruning(previousCount: Int) {
        if (snapshots.size != previousCount) persist()
    }

    private fun persist(encoded: ByteArray? = null) {
        val file = historyFile() ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val bytes = encoded ?: HISTORY_JSON.encodeToString(snapshots.toList()).toByteArray(Charsets.UTF_8)
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) {
                file.writeBytes(bytes)
                temp.delete()
            }
        }
    }

    private fun historyFile(): File? = directory?.let { File(it, HISTORY_FILE_NAME) }

    private fun excerpt(text: String, index: Int, queryLength: Int): String {
        val start = maxOf(0, index - EXCERPT_BEFORE)
        val end = minOf(text.length, index + queryLength + EXCERPT_AFTER)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < text.length) "…" else ""
        return prefix + text.substring(start, end) + suffix
    }

    companion object {
        const val HISTORY_FILE_NAME = "history.json"

        // iOS `BotHistoryCache` bounds (`BotHistoryCache.swift:69-74`).
        const val MAXIMUM_MESSAGES = 500
        const val MAXIMUM_MESSAGE_BYTES = 16_384
        const val MAXIMUM_BYTES = 8 * 1024 * 1024
        const val MAXIMUM_HITS = 100
        const val MAXIMUM_SNAPSHOTS = 100
        const val LIFETIME_MILLIS = 30L * 24 * 60 * 60 * 1000
        const val CURSOR_ONLY_SAVE_INTERVAL_MILLIS = 10L * 60 * 1000
        const val EXCERPT_BEFORE = 55
        const val EXCERPT_AFTER = 100

        /** iOS `String(localized: "You")`: the sender label a user's own message is saved with. */
        const val SELF_SENDER = "You"

        private val HISTORY_JSON = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    }
}
