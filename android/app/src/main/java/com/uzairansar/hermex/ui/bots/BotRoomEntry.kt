package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.data.repository.BotRoomsRead

/**
 * Resolves the room a roster row named from the read the roster made (#225 S3), the way iOS
 * opens the room it already read (`BotsInboxView`'s `inbox.rooms.first(where: { $0.id ==
 * key.roomID })`). A null read (the host never answered) or a room the fresh list no longer
 * carries resolves to null, so the route goes back instead of inventing an empty screen.
 */
object BotRoomEntry {
    fun resolve(read: BotRoomsRead?, roomId: String): BotGroupRoom? =
        read?.rooms?.firstOrNull { it.id == roomId }
}
