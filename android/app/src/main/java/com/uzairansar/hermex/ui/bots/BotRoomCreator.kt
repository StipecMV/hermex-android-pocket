package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.data.repository.BotRoomHost
import com.uzairansar.hermex.data.repository.BotRoomHostReply
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesRoomCalls
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * One New Group Chat sheet owns one immutable create attempt (iOS `BotRoomCreator`,
 * `BotRoomCreator.swift`, #390): a deliberate retry uses the same room id and payload, even after
 * backgrounding or losing the socket, so a retry never makes a second room.
 *
 * iOS opens the sheet from the inbox's toolbar menu beside the room capabilities the roster read;
 * its `BotRoomCreator` then re-reads `groups.capabilities` on its own socket (`groups.create` plus
 * an authority gate it the sheet) and refreshes `seatable_profiles` at create: a bot the host
 * stopped seating since the sheet opened is never sent, and the attempt — if one was dispatched —
 * is looked up in the room list instead. Android drives the same wire over the [BotRoomHost] seam
 * the room reader uses. The name step shows the chosen bots' avatars rather than iOS's
 * `preview` room value; that value only feeds the same avatars in `BotRoomCreateView`.
 */
class BotRoomCreator(
    private val roster: List<BotSummary>,
    private val hostFactory: () -> BotRoomHost?,
    private val onReconciled: (List<BotGroupRoom>) -> Unit = {},
    seatable: Set<String>? = null,
) {
    data class State(
        /** The roster the sheet picks from, with the host's seatable set narrowed onto it. */
        val roster: List<BotSummary> = emptyList(),
        /** The Profiles the host can seat (`groups.capabilities.seatable_profiles`); null = whole roster. */
        val seatable: Set<String>? = null,
        val selected: List<BotSummary> = emptyList(),
        val name: String = "Group Chat",
        val query: String = "",
        val busy: Boolean = false,
        val message: String? = null,
        val created: BotGroupRoom? = null,
        /** The one [HermesRoomCalls.RoomCreation] this sheet may send (iOS `attempt`): a retry reuses it. */
        val attempt: HermesRoomCalls.RoomCreation? = null,
    ) {
        /** True once an attempt was dispatched: members and name are frozen for its retry. */
        val locked: Boolean get() = attempt != null
        val mayContinue: Boolean get() = selected.size in 2..6
        val mayCreate: Boolean get() = !busy && created == null && mayContinue && BotRoomRPC.validName(name)

        /** Whether the host can seat this bot (iOS `seats(_:)`). */
        fun seats(bot: BotSummary): Boolean = seatable?.contains(bot.id) ?: true

        /** The host can't seat some bot the list would otherwise show. */
        val leavesOutBots: Boolean get() = roster.any { !it.hidden && !seats(it) }

        /** Fewer than two bots can join, so no group can be made. */
        val tooFewToSeat: Boolean get() = seatable != null && roster.count { seats(it) } < 2

        /** The bots offered for the next seat, unfiltered search first. */
        val remaining: List<BotSummary>
            get() {
                val filter = query.trim()
                return roster.filter { bot ->
                    seats(bot) && selected.none { it.id == bot.id } &&
                        if (filter.isEmpty()) {
                            !bot.hidden
                        } else {
                            bot.name.contains(filter, ignoreCase = true) || bot.id.contains(filter, ignoreCase = true)
                        }
                }
            }
    }

    private val _state = MutableStateFlow(State(roster = roster, seatable = seatable))
    val state: StateFlow<State> = _state.asStateFlow()

    private var wire: BotRoomHost? = null
    private var generation = UUID.randomUUID()

    fun setName(name: String) = _state.update { if (it.locked) it else it.copy(name = name) }

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    fun select(bot: BotSummary) {
        _state.update { s ->
            if (s.locked || s.selected.size >= 6 || roster.none { it.id == bot.id } || !s.seats(bot) ||
                s.selected.any { it.id == bot.id }
            ) {
                s
            } else {
                s.copy(selected = s.selected + bot, query = "")
            }
        }
    }

    fun remove(bot: BotSummary) {
        _state.update { s -> if (s.locked) s else s.copy(selected = s.selected.filterNot { it.id == bot.id }) }
    }

    /**
     * iOS `suspend()`: the sheet went to the background or closed. A dispatched attempt keeps its
     * id (a retry re-checks it), while the socket of a write still busy is dropped and its outcome
     * read as unknown.
     */
    fun suspend() {
        val current = _state.value
        if (current.busy && current.locked) {
            _state.update { it.copy(message = OUTCOME_UNKNOWN) }
        }
        generation = UUID.randomUUID()
        wire?.close()
        wire = null
        _state.update { it.copy(busy = false) }
    }

    /**
     * The create attempt (iOS `create()`, `BotRoomCreator.swift:70-135`): reads `groups.capabilities`
     * (the sheet needs `groups.create` and an authority), re-checks the host's latest
     * `seatable_profiles`, sends this sheet's one [HermesRoomCalls.RoomCreation], and accepts only
     * the room with that id, not disbanded and under the same authority.
     */
    suspend fun create() {
        val start = _state.value
        if (!start.mayCreate) return
        val owner = UUID.randomUUID()
        generation = owner
        val client = hostFactory() ?: run {
            _state.update { it.copy(message = UNSUPPORTED) }
            return
        }
        wire = client
        _state.update { it.copy(busy = true, message = null) }
        var dispatched = false
        var authority: String? = null
        try {
            client.open()
            check(owner, client)
            val caps = BotRoomCapabilities.fromJson(callObject(client, HermesRoomCalls.capabilitiesRequest()))
            check(owner, client)
            if (!caps.enabled || !caps.methods.contains(HermesMethod.GroupsCreate) || caps.authority == null) {
                throw Unsupported
            }
            authority = caps.authority
            // Rechecked at create: a bot the host stopped seating since the sheet opened is never
            // sent. Its refusal is read back from the rooms instead: the room it made, or an
            // unlocked choice when it made none (iOS `:87-99`).
            val fresh = caps.seatableProfiles
            if (fresh != null && !_state.value.selected.all { it.id in fresh }) {
                val attempt = _state.value.attempt
                if (attempt != null) {
                    val rooms = readRoomList(client)
                    check(owner, client)
                    onReconciled(rooms)
                    val made = room(attempt, rooms, authority)
                    if (made != null) {
                        _state.update { it.copy(created = made, seatable = fresh) }
                        return
                    }
                }
                _state.update { s ->
                    s.copy(
                        seatable = fresh,
                        selected = s.selected.filter { it.id in fresh },
                        message = "A bot you chose can’t join group chats on this Hermes any more. Go back and choose again.",
                    )
                }
                return
            }
            val creation = _state.value.attempt ?: HermesRoomCalls.RoomCreation(
                roomId = UUID.randomUUID().toString(),
                name = _state.value.name,
                members = _state.value.selected.map(::member),
            )
            val reply = sendCreate(client, creation, owner) { dispatched = true }
            val result = when (reply) {
                is BotRoomHostReply.Answered -> reply.result as? JsonObject ?: throw Unsupported
                is BotRoomHostReply.Failed -> throw RoomFailure(
                    BotRoomFailure(code = reply.code ?: 0, reason = reply.reason),
                )
                BotRoomHostReply.Unsent -> throw Unsupported
            }
            check(owner, client)
            val made = (result["room"] as? JsonObject)?.let(BotGroupRoom::fromJson)
                ?: throw Unsupported
            if (made.id != creation.roomId || made.disbanded || made.authority != authority) {
                throw Unsupported
            }
            _state.update { it.copy(created = made) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (generation != owner) return
            when (error) {
                is RoomFailure -> {
                    val failure = error.failure
                    _state.update { it.copy(message = failure.message ?: refusalText(failure.code)) }
                    // Another client can rename the room between a lost create reply and retry. Its
                    // permanent id and frozen members still identify our successful creation; the
                    // name may differ (iOS `:116-128`).
                    if (failure.code == 4110) {
                        try {
                            val rooms = readRoomList(client)
                            check(owner, client)
                            onReconciled(rooms)
                            val attempt = _state.value.attempt
                            if (attempt != null) {
                                val made = room(attempt, rooms, authority)
                                if (made != null) _state.update { it.copy(created = made, message = null) }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Keep the original rejection; a failed read is not success.
                        }
                    }
                }
                else -> _state.update {
                    it.copy(
                        message = if (dispatched) {
                            OUTCOME_UNKNOWN
                        } else {
                            error.message?.takeIf { m -> m.isNotBlank() } ?: UNSUPPORTED
                        },
                    )
                }
            }
        } finally {
            client.close()
            if (generation == owner) {
                wire = null
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun sendCreate(
        client: BotRoomHost,
        creation: HermesRoomCalls.RoomCreation,
        owner: UUID,
        validateDispatch: () -> Unit,
    ): BotRoomHostReply {
        check(owner, client)
        validateDispatch()
        _state.update { it.copy(attempt = creation) }
        return client.call(HermesRoomCalls.createRequest(creation))
    }

    private fun check(owner: UUID, client: BotRoomHost) {
        if (generation != owner || wire !== client) throw Stale
    }

    private fun member(bot: BotSummary): HermesRoomCalls.RoomMember {
        // profiles.list at the compatibility pin exposes no separate handle (iOS `member(_:)`).
        return HermesRoomCalls.RoomMember(
            memberId = bot.id,
            profile = bot.id,
            handle = bot.id,
            displayName = bot.name,
        )
    }

    /** The room [attempt] made, found in [rooms] by its permanent id, frozen members and authority. */
    private fun room(
        attempt: HermesRoomCalls.RoomCreation,
        rooms: List<BotGroupRoom>,
        authority: String?,
    ): BotGroupRoom? {
        if (authority == null) return null
        val found = rooms.firstOrNull { it.id == attempt.roomId } ?: return null
        if (found.authority != authority) return null
        if (found.members.size != attempt.members.size) return null
        return found.takeIf { room ->
            room.members.zip(attempt.members).all { (actual, expected) ->
                actual.id == expected.memberId && actual.profile == expected.profile && actual.handle == expected.handle
            }
        }
    }

    /** A complete room-list read, needed before deciding an uncertain create made its room. */
    private suspend fun readRoomList(wire: BotRoomHost): List<BotGroupRoom> {
        val rooms = mutableListOf<BotGroupRoom>()
        var offset = 0
        while (true) {
            val page = callObject(wire, HermesRoomCalls.listRequest(offset))
            val rows = page["rooms"] as? JsonArray ?: throw Unsupported
            for (row in rows) {
                val room = (row as? JsonObject)?.let(BotGroupRoom::fromJson) ?: throw Unsupported
                if (!room.disbanded) rooms += room
            }
            val nextElement = page["next_offset"]
            if (nextElement == null || nextElement is JsonNull) return rooms
            val next = (nextElement as? JsonPrimitive)?.intOrNull ?: throw Unsupported
            if (next <= offset) throw Unsupported
            offset = next
        }
    }

    private suspend fun callObject(wire: BotRoomHost, request: HermesHostRequest): JsonObject =
        when (val reply = wire.call(request)) {
            is BotRoomHostReply.Answered -> reply.result as? JsonObject ?: throw Unsupported
            is BotRoomHostReply.Failed -> throw RoomFailure(
                BotRoomFailure(code = reply.code ?: 0, reason = reply.reason),
            )
            BotRoomHostReply.Unsent -> throw Unsupported
        }

    private fun refusalText(code: Int): String =
        if (code == 4110) "This group name is already taken. Try Again checks the same group creation; it will not create a second room."
        else "The host refused the group creation."

    private object Unsupported : RuntimeException(UNSUPPORTED)

    private object Stale : RuntimeException("This action is no longer current. Refresh the conversation.")

    companion object {
        const val OUTCOME_UNKNOWN =
            "Outcome unknown. Try Again checks the same group creation; it will not create a second room."
        const val UNSUPPORTED = "This Hermes connection does not support Bot chat here."
    }
}
