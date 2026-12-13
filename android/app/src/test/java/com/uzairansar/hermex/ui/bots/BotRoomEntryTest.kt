package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.data.repository.BotRoomsRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * #225 S3's roster entry: the room row forwards an id and the route resolves it from the same
 * `groups.list` read the roster drew, exactly as iOS opens `inbox.rooms.first(where:)`
 * (`BotsInboxView.swift:154`). A room that is gone must resolve to nothing so the route pops.
 */
class BotRoomEntryTest {
    private fun room(id: String) = BotGroupRoom(id = id, name = id, members = emptyList())

    private fun read(vararg rooms: BotGroupRoom) = BotRoomsRead(
        capabilities = BotRoomCapabilities(enabled = true),
        rooms = rooms.toList(),
    )

    @Test
    fun resolvesTheRoomTheRosterReadCarries() {
        val sales = room("sales")
        val support = room("support")

        assertEquals(sales, BotRoomEntry.resolve(read(sales, support), "sales"))
        assertEquals(support, BotRoomEntry.resolve(read(sales, support), "support"))
    }

    @Test
    fun aMissingRoomResolvesToNull() {
        assertNull(BotRoomEntry.resolve(read(room("sales")), "support"))
    }

    @Test
    fun anEmptyOrUnreadListResolvesToNull() {
        assertNull(BotRoomEntry.resolve(read(), "sales"))
        assertNull(BotRoomEntry.resolve(null, "sales"))
    }
}
