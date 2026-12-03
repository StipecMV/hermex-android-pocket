package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.ui.bots.BotGroupRoom
import com.uzairansar.hermex.ui.bots.BotRoomCapabilities

/**
 * What one room-list read learned: the host's capability gate and the rooms it offers
 * (iOS `BotInbox.refreshRooms`, `BotInbox.swift:900-930`).
 *
 * [capabilities] is always the host's last answer — including a host that answered `enabled:
 * false`, which offers [rooms] as empty. [rooms] is already de-duplicated by `room_id` and has no
 * disbanded rows.
 */
data class BotRoomsRead(
    val capabilities: BotRoomCapabilities,
    val rooms: List<BotGroupRoom>,
)

/**
 * The Bots roster's group rooms (#225 S1): `groups.capabilities` then paged `groups.list` over the
 * host socket, the two reads iOS makes when its inbox opens. Nothing here writes or opens a room.
 *
 * Null means the read never landed — no socket, a refusal, a timeout. A host that answered with
 * rooms disabled is a [BotRoomsRead] whose [BotRoomsRead.rooms] is empty, not null: the roster keeps
 * its ordinary bot list and shows no room.
 */
fun interface BotRooms {
    suspend fun read(): BotRoomsRead?
}
