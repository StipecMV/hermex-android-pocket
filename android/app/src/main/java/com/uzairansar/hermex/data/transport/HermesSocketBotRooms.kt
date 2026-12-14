package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.data.repository.BotRooms
import com.uzairansar.hermex.data.repository.BotRoomsRead
import com.uzairansar.hermex.data.repository.HermesProjectTree
import com.uzairansar.hermex.data.repository.HermesProjectLanes
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesRoomCalls
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import com.uzairansar.hermex.ui.bots.BotGroupRoom
import com.uzairansar.hermex.ui.bots.BotRoomCapabilities
import com.uzairansar.hermex.ui.bots.int
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * [BotRooms] over the host's `/api/ws` gateway: `groups.capabilities`, then `groups.list` paged by
 * [HermesRoomCalls.ROOM_PAGE_SIZE] while the host answers `next_offset`, exactly the reads
 * `BotInbox.refreshRooms` makes (`BotInbox.swift:900-930`).
 *
 * A capability answer that is not `enabled` ends the read there: iOS sets its rooms empty and does
 * not list them (`:908`), and the same three-method gate decides it
 * (`HermesRoomCalls.REQUIRED_METHODS`).
 *
 * A fresh socket per read is enough: the room list is a snapshot. A host that never becomes ready,
 * refuses a call or answers after [timeoutMillis] yields null, so the roster keeps drawing what it
 * had rather than claiming there are no rooms.
 */
class HermesSocketBotRooms(
    private val openTransport: () -> ChatHostTransport,
    private val timeoutMillis: Long = READ_TIMEOUT_MILLIS,
) : BotRooms {

    override suspend fun read(): BotRoomsRead? = withTimeoutOrNull(timeoutMillis) {
        val transport = openTransport()
        try {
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
            if (!isReady) return@withTimeoutOrNull null

            val socket = Socket(transport)
            val capabilities = BotRoomCapabilities.fromJson(
                socket.call(HermesMethod.GroupsCapabilities, JsonObject(emptyMap())) as? JsonObject
                    ?: return@withTimeoutOrNull null,
            )
            if (!capabilities.enabled) return@withTimeoutOrNull BotRoomsRead(capabilities, emptyList())

            val found = mutableListOf<BotGroupRoom>()
            var offset = 0
            while (true) {
                val page = socket.call(
                    HermesMethod.GroupsList,
                    HermesRoomCalls.listRequest(offset).params,
                ) as? JsonObject ?: return@withTimeoutOrNull null
                val rows = page["rooms"] as? JsonArray ?: return@withTimeoutOrNull null
                rows.forEach { row ->
                    (row as? JsonObject)?.let(BotGroupRoom::fromJson)
                        ?.takeUnless { it.disbanded }
                        ?.let(found::add)
                }
                val next = page.int("next_offset") ?: break
                // A page must move forward; a cursor that doesn't is the host stalling, not paging.
                if (next <= offset) return@withTimeoutOrNull null
                offset = next
            }
            val ids = mutableSetOf<String>()
            BotRoomsRead(capabilities, found.filter { ids.add(it.id) })
        } finally {
            transport.close(CLOSE_REASON)
        }
    }

    /** Sequential calls on the one socket this read owns; `null` for a refusal or nothing sent. */
    private class Socket(private val transport: ChatHostTransport) {
        suspend fun call(method: String, params: JsonObject): JsonElement? {
            val pending = CompletableDeferred<JsonElement?>()
            val sent = transport.send(method, params) { frame ->
                when (frame) {
                    is HermesServerFrame.Response -> pending.complete(frame.result)
                    is HermesServerFrame.Failure -> pending.complete(null)
                    is HermesServerFrame.Event -> Unit
                    is HermesServerFrame.ServerRequest -> Unit
                }
            }
            if (sent == null) {
                pending.complete(null)
                return null
            }
            return pending.await()
        }
    }

    private companion object {
        const val CLOSE_REASON = "room list read finished"

        /** A gateway that does not answer a read-only room list this soon is not usable. */
        const val READ_TIMEOUT_MILLIS = 10_000L
    }
}

/**
 * [HermesProjectLanes] over the host's `/api/ws` gateway: one `projects.tree` call for the
 * Profile, exactly the read `SessionListViewModel` makes on iOS (`HermesProjects.swift`,
 * `HermesCall.swift:695`). A fresh socket per read is enough: the lanes are a snapshot.
 *
 * A host that never becomes ready, refuses the call or answers after [timeoutMillis] yields
 * null, so the list keeps the projects it already shows rather than claiming there are none.
 */
class HermesSocketProjectLanes(
    private val openTransport: () -> ChatHostTransport,
    private val timeoutMillis: Long = READ_TIMEOUT_MILLIS,
) : HermesProjectLanes {

    override suspend fun read(profile: String): HermesProjectTree? = withTimeoutOrNull(timeoutMillis) {
        val transport = openTransport()
        try {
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
            if (!isReady) return@withTimeoutOrNull null

            val reply = call(
                transport,
                HermesMethod.ProjectsTree,
                buildJsonObject { put("profile", JsonPrimitive(profile)) },
            ) as? JsonObject ?: return@withTimeoutOrNull null
            HermesProjectTree.fromReply(reply)
        } finally {
            transport.close(CLOSE_REASON)
        }
    }

    /** One sequential call on the socket this read owns; `null` for a refusal or nothing sent. */
    private suspend fun call(
        transport: ChatHostTransport,
        method: String,
        params: JsonObject,
    ): JsonElement? {
        val pending = CompletableDeferred<JsonElement?>()
        val sent = transport.send(method, params) { frame ->
            when (frame) {
                is HermesServerFrame.Response -> pending.complete(frame.result)
                is HermesServerFrame.Failure -> pending.complete(null)
                is HermesServerFrame.Event -> Unit
                is HermesServerFrame.ServerRequest -> Unit
            }
        }
        if (sent == null) {
            pending.complete(null)
            return null
        }
        return pending.await()
    }

    private companion object {
        const val CLOSE_REASON = "project lanes read finished"

        /** A gateway that does not answer a read-only lane list this soon is not usable. */
        const val READ_TIMEOUT_MILLIS = 10_000L
    }
}
