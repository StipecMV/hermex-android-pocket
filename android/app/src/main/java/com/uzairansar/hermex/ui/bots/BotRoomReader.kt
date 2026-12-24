package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.data.repository.BotRoomHost
import com.uzairansar.hermex.data.repository.BotRoomHostReply
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesRoomCalls
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * One visible room owns one socket and one poll loop (iOS `BotRoomReader`,
 * `BotRoomReader.swift`). Leaving suspends the reads and keeps the loaded window; a command
 * whose reply was lost is never resent automatically — only the dedicated retry resends a
 * send, reusing its id (`:309-330`).
 *
 * The pure half of the iOS class: this file holds the state and the suspend reads/writes the
 * screen drives, over the [BotRoomHost] seam a test can script. iOS also carries an
 * approval-summary store and a reconnect schedule; the room screen has its reopen in the
 * composable (`revision`) and no approval-summary store, so those pieces are omitted rather
 * than invented — the wire contract, fences and poll cadence are the same. Its saved room
 * history is written through the optional [history] seam and replayed into the timeline when a
 * room opens through the optional [restore] seam (#566 S2 residual).
 */
class BotRoomReader(
    private val hostFactory: () -> BotRoomHost,
    private val scope: CoroutineScope,
    /**
     * Where the room's messages are saved while it is open (#566 S2 residual, iOS
     * `BotRoomReader.cache`'s `appendRoom`, `BotRoomReader.swift:444-456`). Null keeps the
     * reader pure for callers that have no phone-local history.
     */
    private val history: BotHistoryRecorder? = null,
    /**
     * The phone-local saved transcript replayed into the timeline when the room opens, before
     * the host answers (iOS `BotRoomReader.restore(cached)`, `BotRoomReader.swift:471-477`;
     * `BotHistoryCache.roomHistory`). Null keeps the reader pure; a source that fails or has no
     * snapshot leaves the room opening as if this phone had never seen it.
     */
    private val restore: BotRoomRestorer? = null,
) {
    enum class Link { Idle, Connecting, Live, Stopped }

    /** A send in flight or uncertain (`BotRoomReader.Send`, `:50-63`). */
    data class Send(
        val text: String,
        val threadId: String = UUID.randomUUID().toString(),
        val eventId: String = UUID.randomUUID().toString(),
    ) {
        /** Pinned gateway user_event_id: SHA-256 of the client retry key (`:59-62`). */
        val serverEventId: String get() = serverEventIdFor(eventId)

        companion object {
            fun serverEventIdFor(eventId: String): String =
                "user:" + MessageDigest.getInstance("SHA-256")
                    .digest(eventId.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
        }
    }

    /** The message being replied to, shown in the composer's chip (#1870). */
    data class Reply(
        val threadId: String?,
        val name: String,
        val quote: String,
    )

    data class State(
        val room: BotGroupRoom,
        val events: List<BotRoomEvent> = emptyList(),
        val status: BotRoomStatus = BotRoomStatus.None,
        val link: Link = Link.Idle,
        val errorMessage: String? = null,
        /** The last command refusal's sentence (iOS `commandMessage`), shown in the pill. */
        val commandMessage: String? = null,
        val hasEarlier: Boolean = false,
        val loadingEarlier: Boolean = false,
        val foreignAuthority: Boolean = false,
        val draft: String = "",
        val reply: Reply? = null,
        /** Increments when Reply inserts a mention so the composer can focus (#1870). */
        val replyRequest: Int = 0,
        val uncertainSend: Send? = null,
        val uncertainDisband: Boolean = false,
        /** The room is gone: a confirmed disband closes it and the route leaves (iOS `onDisbanded`). */
        val disbanded: Boolean = false,
        val busy: Boolean = false,
        val awaitingStop: Boolean = false,
        val inactiveActions: Set<BotRoomAction.Identity> = emptySet(),
        val capabilities: BotRoomCapabilities = BotRoomCapabilities.None,
        val needsSignIn: Boolean = false,
    ) {
        val canParticipate: Boolean
            get() = link == Link.Live && !uncertainDisband && !foreignAuthority &&
                capabilities.authority != null && room.authority == capabilities.authority

        /** A foreign room shows its transcript read-only: no composer at all (`:241`). */
        val showsComposer: Boolean get() = !foreignAuthority

        val showsWelcome: Boolean
            get() = link == Link.Live && !hasEarlier &&
                !BotRoomEvent.hasConversation(events.asSequence())

        val showsStop: Boolean get() = status.working || status.stopping > 0 || awaitingStop

        val mayStop: Boolean
            get() = allows(HermesMethod.GroupsStop) && !busy && !awaitingStop &&
                status.stopping == 0 && status.stoppable > 0

        /** Whether the room's options offer Rename (iOS `showsRename`, `BotRoomReader.swift:265`). */
        val showsRename: Boolean
            get() = !foreignAuthority && capabilities.methods.contains(HermesMethod.GroupsRename)

        /** Whether the room's options offer Disband Group (iOS `showsDisband`, `:266`). */
        val showsDisband: Boolean
            get() = !foreignAuthority && capabilities.methods.contains(HermesMethod.GroupsDisband)

        val mayRename: Boolean get() = allows(HermesMethod.GroupsRename) && !busy

        /** A stop still landing blocks Disband (iOS `finishingStop`, `:268`). */
        val finishingStop: Boolean get() = status.stopping > 0 || awaitingStop

        val mayDisband: Boolean
            get() = allows(HermesMethod.GroupsDisband) && !busy && !finishingStop

        fun allows(method: String): Boolean = canParticipate && capabilities.methods.contains(method)

        val mayEditDraft: Boolean get() = !busy && uncertainSend == null

        val maySend: Boolean
            get() = allows(HermesMethod.GroupsSend) && mayEditDraft && BotRoomRPC.validText(draft)

        val mayResend: Boolean
            get() = allows(HermesMethod.GroupsSend) && !busy && uncertainSend != null

        fun mayAct(action: BotRoomAction): Boolean = !busy && isPendingAndAnswerable(action)

        fun isPendingAndAnswerable(action: BotRoomAction): Boolean =
            action.isAnswerable && action.id !in inactiveActions &&
                status.actions.contains(action) && allows(action.method)

        val pollIntervalMillis: Long get() = status.intervalSeconds * 1_000L
    }

    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state.asStateFlow()

    private var host: BotRoomHost? = null
    private var viewOwner: UUID? = null
    private var pollJob: Job? = null
    private var commandToken: UUID? = null
    private var dispatched = false
    private var sending: Send? = null
    private var renaming = false
    private var stateRevision = 0
    private var log = BotRoomLog()
    private var lastAuthority: JsonElement? = null
    private var didOpen = false

    suspend fun open(room: BotGroupRoom, owner: UUID) {
        if (_state.value?.room?.id != room.id) log = BotRoomLog()
        viewOwner = owner
        suspendInternal()
        _state.update {
            State(
                room = room,
                events = it?.events.orEmpty(),
                draft = it?.draft.orEmpty(),
                reply = it?.reply,
                replyRequest = it?.replyRequest ?: 0,
            )
        }
        // The saved snapshot goes on screen before the socket dials, so a room the user already
        // read opens on its rows instead of an empty timeline awaiting the host
        // (iOS `open`'s `restore(cached)` ahead of `client.connect()`).
        restoredLog(room)?.let { saved ->
            log = saved
            publishLog()
        }
        val wire = hostFactory().also { host = it }
        _state.update { it?.copy(link = Link.Connecting, errorMessage = null) }
        try {
            wire.open()
            check(wire, owner)
            val capabilities = BotRoomCapabilities.fromJson(
                callObject(wire, HermesRoomCalls.capabilitiesRequest()),
            )
            check(wire, owner)
            _state.update { it?.copy(capabilities = capabilities) }
            if (!capabilities.enabled) throw BotRoomReaderFailure.Unsupported
            if (current()?.uncertainDisband == true && reconcileDisband(wire, room.id)) {
                finishDisband()
                return
            }
            val latest = readState(wire)
            val initial = log
            if (latest < initial.cursor) initial.begin(latest)
            val pages = readPages(wire, since = initial.cursor)
            check(wire, owner)
            pages.forEach(initial::apply)
            log = initial
            publishLog()
            if (observeAuthority(pages.lastOrNull())) readState(wire)
            check(wire, owner)
            didOpen = true
            _state.update { it?.copy(link = Link.Live) }
            startPolling(wire, owner)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            fail(error, wire)
        }
    }

    suspend fun poll() {
        val wire = host ?: return
        val current = current() ?: return
        if (current.link != Link.Live) return
        try {
            val latest = readState(wire)
            if (latest <= log.cursor) return
            val pages = readPages(wire, since = log.cursor)
            check(wire, viewOwner)
            pages.forEach(log::apply)
            publishLog()
            if (observeAuthority(pages.lastOrNull())) readState(wire)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            fail(error, wire)
        }
    }

    suspend fun loadEarlier() {
        val wire = host ?: return
        val current = current() ?: return
        if (current.link != Link.Live || !current.hasEarlier || current.loadingEarlier) return
        _state.update { it?.copy(loadingEarlier = true) }
        val boundary = log.earlierBoundary
        val start = BotRoomLog.windowStart(boundary)
        try {
            val pages = readPages(wire, since = start, through = boundary)
            check(wire, viewOwner)
            pages.forEach(log::apply)
            log.loadedEarlier(start)
            publishLog()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            fail(error, wire)
        }
        _state.update { it?.copy(loadingEarlier = false) }
    }

    fun leave(owner: UUID) {
        if (viewOwner != owner) return
        suspendInternal()
        viewOwner = null
    }

    fun setDraft(text: String) {
        _state.update { it?.copy(draft = text) }
    }

    fun draft(): String = current()?.draft.orEmpty()

    /** Whether this event can be replied to (iOS `offersReply(to:)`, #1870). */
    fun offersReply(event: BotRoomEvent): Boolean {
        val current = current() ?: return false
        if (!current.allows(HermesMethod.GroupsSend)) return false
        if (current.uncertainSend != null) return false
        if (!event.isMessage || event.replyQuote == null) return false
        return event.threadId != null || replyHandle(event) != null
    }

    /** Starts a reply to [event], inserting the bot's `@handle` when it has one. */
    fun reply(event: BotRoomEvent) {
        val current = current() ?: return
        if (!current.mayEditDraft) return
        if (!offersReply(event)) return
        val quote = event.replyQuote ?: return
        val name = if (event.kind == BotRoomEvent.KIND_MESSAGE_USER) {
            event.actor.text("display_name") ?: EVENT_YOU
        } else {
            event.sender(current.room) ?: EVENT_BOT
        }
        _state.update {
            it?.copy(
                reply = Reply(threadId = event.threadId, name = name, quote = quote),
                replyRequest = it.replyRequest + 1,
            )
        }
        val handle = replyHandle(event) ?: return
        val state = current() ?: return
        val first = state.draft.trim().split(Regex("\\s+"), limit = 2).firstOrNull()
        if (!first.equals("@$handle", ignoreCase = true)) {
            val nextDraft = if (state.draft.isEmpty()) "@$handle " else "@$handle ${state.draft}"
            _state.update { it?.copy(draft = nextDraft) }
        }
    }

    private fun replyHandle(event: BotRoomEvent): String? {
        if (event.kind != BotRoomEvent.KIND_MESSAGE_MEMBER) return null
        return event.memberIn(current()?.room ?: return null)?.handle?.takeIf { it.isNotEmpty() }
    }

    fun cancelReply() {
        val current = current() ?: return
        if (!current.mayEditDraft) return
        _state.update { it?.copy(reply = null) }
    }

    suspend fun send(retry: Boolean = false) {
        val current = current() ?: return
        val request = if (retry) {
            if (!current.mayResend) return
            current.uncertainSend ?: return
        } else {
            if (!current.maySend) return
            Send(
                text = current.draft,
                threadId = current.reply?.threadId ?: UUID.randomUUID().toString(),
            )
        }
        sending = request
        val call = HermesRoomCalls.sendRequest(
            current.room.id, request.eventId, request.text, request.threadId,
        )
        command(call, validate = {}, accept = { result ->
            val body = result as? JsonObject ?: throw BotRoomReaderFailure.Unsupported
            val event = body["event"] as? JsonObject
            val payload = event?.get("payload") as? JsonObject
            if (body.literalFlag("accepted") != true ||
                body.text("client_event_id") != request.eventId ||
                event?.text("room_id") != current.room.id ||
                event?.text("kind") != BotRoomEvent.KIND_MESSAGE_USER ||
                payload?.text("thread_id") != request.threadId ||
                payload?.text("text") == null ||
                BotRoomEvent.fromJson(event) == null
            ) throw BotRoomReaderFailure.Unsupported
            log.acknowledge(event)
            _state.update { state ->
                val cleared = state != null && state.draft == request.text
                state?.copy(
                    uncertainSend = null,
                    draft = if (cleared) "" else state.draft,
                    reply = if (cleared) null else state.reply,
                )
            }
            publishLog()
        })
    }

    suspend fun stop() {
        val current = current() ?: return
        if (!current.mayStop) return
        val call = HermesRoomCalls.stopRequest(current.room.id, UUID.randomUUID().toString())
        command(
            call,
            validate = { if (cur().status.stoppable <= 0) throw BotRoomReaderFailure.Stale },
            accept = { result ->
                val body = result as? JsonObject ?: throw BotRoomReaderFailure.Unsupported
                if (body.int("cancelled") == null) throw BotRoomReaderFailure.Unsupported
                _state.update { it?.copy(awaitingStop = true) }
            },
        )
    }

    /**
     * Renames the room (iOS `rename(_:)`, `BotRoomReader.swift:271-281`): only a valid name that
     * differs from the current one, and the reply's room — same id, not disbanded — replaces the
     * room this reader shows.
     */
    suspend fun rename(name: String) {
        val current = current() ?: return
        if (!current.mayRename || !BotRoomRPC.validName(name) || name == current.room.name) return
        renaming = true
        val call = HermesRoomCalls.renameRequest(current.room.id, UUID.randomUUID().toString(), name)
        command(call, validate = {}, accept = { result ->
            val body = result as? JsonObject ?: throw BotRoomReaderFailure.Unsupported
            val updated = (body["room"] as? JsonObject)?.let(BotGroupRoom::fromJson)
                ?: throw BotRoomReaderFailure.Unsupported
            if (updated.id != current.room.id || updated.disbanded) throw BotRoomReaderFailure.Unsupported
            stateRevision += 1
            _state.update { it?.copy(room = updated) }
        })
    }

    /**
     * Disbands the room (iOS `disband()`, `BotRoomReader.swift:282-292`): the room is marked
     * uncertain before the write and the tombstone's room id confirms it; a stopped reader
     * reopens, which reconciles the uncertain disband against the room list.
     */
    suspend fun disband() {
        val current = current() ?: return
        if (!current.mayDisband) return
        val owner = viewOwner ?: return
        val call = HermesRoomCalls.disbandRequest(current.room.id)
        command(call, validate = {
            if (cur().finishingStop) throw BotRoomReaderFailure.Stale
            _state.update { it?.copy(uncertainDisband = true) }
        }, accept = { result ->
            val body = result as? JsonObject ?: throw BotRoomReaderFailure.Unsupported
            val tombstone = body["tombstone"] as? JsonObject
            val disbandedAt = tombstone?.get("disbanded_at")
            if (tombstone?.text("room_id") != current.room.id || disbandedAt == null || disbandedAt is JsonNull) {
                throw BotRoomReaderFailure.Unsupported
            }
            finishDisband()
        })
        // A disconnect may invalidate the write's continuation. Recover with reads only while the
        // room is still on screen: a background or close leaves the link idle (iOS `:289-291`).
        val after = current()
        if (viewOwner == owner && after?.uncertainDisband == true && after.link == Link.Stopped) {
            open(current.room, owner)
        }
    }

    suspend fun act(action: BotRoomAction, choice: BotApprovalRequest.Choice? = null) {
        val current = current() ?: return
        if (!current.mayAct(action)) return
        val call = action.call(current.room.id, choice) ?: return
        command(call, validate = {
            val state = cur()
            if (action !in state.status.actions || action.id in state.inactiveActions) {
                throw BotRoomReaderFailure.Stale
            }
            _state.update { it?.copy(inactiveActions = it.inactiveActions + action.id) }
        }, accept = { result ->
            val body = result as? JsonObject ?: throw BotRoomReaderFailure.Unsupported
            val acknowledged = when {
                action.isRetry -> "retried"
                action.isDiscard -> "discarded"
                else -> "approved"
            }
            if (body.literalFlag(acknowledged) != true) throw BotRoomReaderFailure.Unsupported
        })
    }

    private fun current(): State? = _state.value

    private fun cur(): State = _state.value ?: error("room reader used before open")

    private fun check(wire: BotRoomHost, owner: UUID?) {
        if (host !== wire || viewOwner != owner) throw BotRoomReaderFailure.Stale
    }

    private fun suspendInternal() {
        pollJob?.cancel()
        pollJob = null
        val inFlight = sending
        if (current()?.busy == true && dispatched && inFlight != null) {
            _state.update { state ->
                state?.copy(
                    uncertainSend = inFlight,
                    commandMessage = OUTCOME_UNKNOWN,
                )
            }
        }
        commandToken = null
        dispatched = false
        sending = null
        renaming = false
        _state.update { it?.copy(busy = false, loadingEarlier = false, link = Link.Idle) }
        host?.close()
        host = null
    }

    private fun closeInternal() {
        suspendInternal()
        log = BotRoomLog()
        lastAuthority = null
        _state.update {
            it?.copy(
                events = emptyList(), hasEarlier = false,
                status = BotRoomStatus.None,
            )
        }
    }

    private fun finishDisband() {
        _state.update { it?.copy(uncertainDisband = false, disbanded = true) }
        closeInternal()
    }

    private suspend fun reconcileDisband(wire: BotRoomHost, roomId: String): Boolean {
        val rooms = readRoomList(wire)
        check(wire, viewOwner)
        if (rooms.none { it.id == roomId }) return true
        _state.update { it?.copy(uncertainDisband = false, commandMessage = ROOM_STILL_PRESENT) }
        return false
    }

    private suspend fun readRoomList(wire: BotRoomHost): List<BotGroupRoom> {
        val rooms = mutableListOf<BotGroupRoom>()
        var offset = 0
        while (true) {
            val page = callObject(wire, HermesRoomCalls.listRequest(offset))
            check(wire, viewOwner)
            val rows = page["rooms"] as? JsonArray ?: throw BotRoomReaderFailure.Unsupported
            for (row in rows) {
                val room = (row as? JsonObject)?.let(BotGroupRoom::fromJson)
                    ?: throw BotRoomReaderFailure.Unsupported
                if (!room.disbanded) rooms += room
            }
            val nextElement = page["next_offset"]
            if (nextElement == null || nextElement is JsonNull) return rooms
            val next = (nextElement as? JsonPrimitive)?.intOrNull
                ?: throw BotRoomReaderFailure.Unsupported
            if (next <= offset) throw BotRoomReaderFailure.Unsupported
            offset = next
        }
    }

    private suspend fun readState(wire: BotRoomHost): Int {
        stateRevision += 1
        val revision = stateRevision
        val value = callObject(wire, HermesRoomCalls.stateRequest(currentRoomId()))
        check(wire, viewOwner)
        val updated = (value["room"] as? JsonObject)?.let(BotGroupRoom::fromJson)
            ?: throw BotRoomReaderFailure.Unsupported
        if (updated.id != currentRoomId()) throw BotRoomReaderFailure.Unsupported
        if (revision != stateRevision) return cur().room.latestSeq
        if (updated.disbanded) throw RoomFailure(BotRoomFailure(4114))
        if (!renaming && updated != cur().room) {
            _state.update { it?.copy(room = updated) }
        }
        val nextStatus = (value["driver_status"] as? JsonObject)
            ?.let(BotRoomStatus::fromJson) ?: BotRoomStatus.None
        _state.update { state ->
            state?.copy(
                status = nextStatus,
                awaitingStop = if (!state.busy && nextStatus.stopping == 0) false else state.awaitingStop,
                inactiveActions = state.inactiveActions.filter { identity ->
                    identity.kind !in setOf("retry", "discard") ||
                        nextStatus.actions.any { it.id == identity }
                }.toSet(),
                foreignAuthority = updated.isForeign(state.capabilities.authority),
            )
        }
        return updated.latestSeq
    }

    private fun currentRoomId(): String = _state.value?.room?.id.orEmpty()

    private suspend fun readPages(
        wire: BotRoomHost, since: Int, through: Int? = null,
    ): List<JsonObject> {
        var cursor = since
        val pages = mutableListOf<JsonObject>()
        val pageLimit = cur().capabilities.pageLimit
        while (true) {
            val limit = minOf(pageLimit, through?.let { maxOf(1, it - cursor) } ?: pageLimit)
            val page = callObject(wire, HermesRoomCalls.logRequest(currentRoomId(), cursor, limit))
            check(wire, viewOwner)
            if (page["events"] !is JsonArray) throw BotRoomReaderFailure.Unsupported
            val next = (page["cursor"] as? JsonPrimitive)?.intOrNull
                ?: throw BotRoomReaderFailure.Unsupported
            val more = page.literalFlag("has_more") ?: throw BotRoomReaderFailure.Unsupported
            if (next < cursor) throw BotRoomReaderFailure.Unsupported
            pages += page
            if (!more || (through != null && next >= through)) break
            if (next <= cursor) throw BotRoomReaderFailure.Unsupported
            cursor = next
        }
        recordHistory(pages, since)
        return pages
    }

    /**
     * Saves the pages a `groups.log` read just returned into the phone-local history (iOS
     * `readPages`'s projection + `cache.appendRoom`, `BotRoomReader.swift:444-456`): every event
     * of the pages with the last page's cursor as the read's end, and this read's start as its
     * `since`. Best-effort, like iOS's `try?`: a history write never breaks the room read.
     */
    private suspend fun recordHistory(pages: List<JsonObject>, since: Int) {
        val recorder = history ?: return
        val room = current()?.room ?: return
        val last = pages.lastOrNull() ?: return
        val cursor = (last["cursor"] as? JsonPrimitive)?.intOrNull ?: since
        val events = pages.flatMap { page ->
            (page["events"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(BotRoomEvent::fromJson) }
        }
        val receivedAt = System.currentTimeMillis()
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                recorder.appendRoom(room, events, cursor, since, receivedAt)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
        }
    }

    private fun observeAuthority(page: JsonObject?): Boolean {
        if (page == null) return false
        val authority = page["authority"] ?: return false
        if (authority is JsonNull) return false
        val moved = lastAuthority != null && lastAuthority != authority
        lastAuthority = authority
        val ownerGateway = (authority as? JsonObject)?.text("gateway_id")
        val local = current()?.capabilities?.authority
        if (ownerGateway != null && local != null && ownerGateway != local) {
            _state.update { it?.copy(foreignAuthority = true) }
        }
        return moved
    }

    /**
     * The timeline a saved snapshot of [room] replays into (iOS `restore(_ cached:)`,
     * `BotRoomReader.swift:471-477`): only while this reader holds no recent transcript of its
     * own — iOS's `hasRecentLog` is this reader's `log`, which a `leave`/`open` of the same room
     * keeps ("BotRecentTranscripts" in memory). A missing, unreadable or throwing source reads as
     * no snapshot (iOS `try? await cache.roomHistory(key)`), so the room still opens normally.
     */
    private suspend fun restoredLog(room: BotGroupRoom): BotRoomLog? {
        if (log.cursor > 0 || log.events.isNotEmpty() || log.earlierBoundary > 0) return null
        val source = restore ?: return null
        val replay = try {
            source.savedRoom(room.id)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            null
        }
        return BotRoomRestore.restored(replay)
    }

    private fun publishLog() {
        val state = current() ?: return
        val pendingIds = (listOfNotNull(state.uncertainSend, sending))
            .map { it.serverEventId }.toSet()
        val visible = log.events.filter { event ->
            event.kind != BotRoomEvent.KIND_MESSAGE_USER || event.eventId !in pendingIds
        }
        _state.update {
            it?.copy(
                events = visible,
                hasEarlier = log.earlierBoundary > 0,
            )
        }
    }

    private suspend fun command(
        call: com.uzairansar.hermex.transport.HermesHostRequest,
        validate: () -> Unit,
        accept: (JsonElement?) -> Unit,
    ) {
        val wire = host ?: return
        val before = current() ?: return
        if (!before.allows(call.method) || before.busy) {
            sending = null
            return
        }
        val token = UUID.randomUUID()
        val epoch = before.room.epoch
        commandToken = token
        dispatched = false
        _state.update { it?.copy(busy = true, commandMessage = null) }
        var expired = false
        try {
            val state = cur()
            if (commandToken != token || host !== wire || !state.allows(call.method) ||
                state.room.epoch != epoch
            ) throw BotRoomReaderFailure.Stale
            validate()
            dispatched = true
            stateRevision += 1
            val result = when (val reply = wire.call(call)) {
                is BotRoomHostReply.Answered -> reply.result
                is BotRoomHostReply.Failed -> {
                    val failure = BotRoomFailure(code = reply.code ?: 0, reason = reply.reason)
                    _state.update {
                        it?.copy(commandMessage = failure.message ?: reply.message?.takeIf { m -> m.isNotBlank() } ?: errorText(failure.code))
                    }
                    if (reply.reason == "authority_conflict") {
                        _state.update { it?.copy(foreignAuthority = true) }
                    }
                    if (failure.expired) expired = true
                    throw RoomFailure(failure)
                }
                BotRoomHostReply.Unsent -> throw BotRoomReaderFailure.Unsent
            }
            if (commandToken != token || host !== wire) return
            check(wire, viewOwner)
            accept(result)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (commandToken != token || host !== wire) return
            when (error) {
                is RoomFailure -> {
                    val failure = error.failure
                    if (failure.expired) expired = true
                    _state.update { it?.copy(commandMessage = failure.message ?: errorText(failure.code)) }
                    if (failure.reason == "authority_conflict") {
                        _state.update { it?.copy(foreignAuthority = true) }
                    }
                }
                BotRoomReaderFailure.Unsent -> {
                    if (dispatched) {
                        sending?.let { pending ->
                            _state.update { state ->
                                state?.copy(
                                    uncertainSend = pending,
                                    commandMessage = OUTCOME_UNKNOWN,
                                )
                            }
                        }
                    }
                }
                BotRoomReaderFailure.Unsupported, BotRoomReaderFailure.Stale -> Unit
                else -> _state.update { it?.copy(commandMessage = error.message) }
            }
        }
        if (expired) {
            finishExpired()
            return
        }
        if (commandToken != token || host !== wire) return
        commandToken = null
        dispatched = false
        sending = null
        renaming = false
        _state.update { it?.copy(busy = false) }
        poll()
    }

    private fun finishExpired() {
        closeInternal()
        _state.update { it?.copy(link = Link.Stopped, room = it.room.copy(disbanded = true)) }
    }

    private fun errorText(code: Int): String = if (code == 401) "rejected(401)" else "rejected($code)"

    private fun startPolling(wire: BotRoomHost, owner: UUID) {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (host === wire && viewOwner == owner) {
                delay(current()?.pollIntervalMillis ?: 10_000L)
                if (host !== wire || viewOwner != owner) break
                poll()
            }
        }
    }

    private fun fail(error: Throwable, wire: BotRoomHost) {
        if (host !== wire) return
        suspendInternal()
        _state.update {
            it?.copy(
                link = Link.Stopped,
                errorMessage = describe(error),
                needsSignIn = (error as? RoomFailure)?.failure?.code == 401,
            )
        }
        if ((error as? RoomFailure)?.failure?.expired == true) finishExpired()
    }

    private suspend fun callObject(
        wire: BotRoomHost,
        request: com.uzairansar.hermex.transport.HermesHostRequest,
    ): JsonObject = when (val reply = wire.call(request)) {
        is BotRoomHostReply.Answered ->
            reply.result as? JsonObject ?: throw BotRoomReaderFailure.Unsupported
        is BotRoomHostReply.Failed ->
            throw RoomFailure(BotRoomFailure(code = reply.code ?: 0, reason = reply.reason))
        BotRoomHostReply.Unsent -> throw BotRoomReaderFailure.Unsent
    }

    private fun describe(error: Throwable): String = when (error) {
        is RoomFailure -> error.failure.message ?: errorText(error.failure.code)
        is BotRoomReaderFailure -> error.message ?: error.javaClass.simpleName
        else -> error.message ?: error.javaClass.simpleName
    }

    companion object {
        const val OUTCOME_UNKNOWN =
            "Outcome unknown. Reconnect to check the room. Commands are never resent automatically."
        const val ROOM_STILL_PRESENT = "The room is still present. Disband was not confirmed."
        const val EVENT_YOU = "You"
        const val EVENT_BOT = "Bot"
    }
}

/** Wraps a [BotRoomFailure] (a plain value) so it can travel iOS's throwing paths. */
class RoomFailure(val failure: BotRoomFailure) : RuntimeException(failure.message)

/** Why a room read or command could not proceed (`BotFailure`'s room cases). */
sealed class BotRoomReaderFailure(message: String) : RuntimeException(message) {
    data object Unsupported : BotRoomReaderFailure("unsupported room reply")
    data object Stale : BotRoomReaderFailure("stale room reply")
    data object Unsent : BotRoomReaderFailure("room call was not sent")
}

private fun JsonObject.literalFlag(key: String): Boolean? =
    (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
