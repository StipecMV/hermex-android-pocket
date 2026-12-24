package com.uzairansar.hermex.ui.bots

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The replay of a saved room snapshot into the timeline (#566 S2 residual, iOS
 * `BotRoomReader.restore(cached)` + `BotHistoryCache.Snapshot.replayPage`,
 * `BotRoomReader.swift:471-477`, `BotHistoryCache.swift:29-58`): the saved rows come back in
 * sequence order with the snapshot's cursor and earlier boundary, and a snapshot that is
 * missing, empty or malformed restores nothing instead of throwing.
 */
class BotRoomRestoreTest {

    private fun user(seq: Int, text: String) = BotRoomReplayMessage(
        role = BotRoomEvent.KIND_MESSAGE_USER,
        text = text,
        seq = seq,
        sender = "You",
        memberId = "m-user",
        timestamp = 100.0 + seq,
        threadId = "t-$seq",
        eventId = "e-$seq",
    )

    private fun member(seq: Int, text: String) = BotRoomReplayMessage(
        role = BotRoomEvent.KIND_MESSAGE_MEMBER,
        text = text,
        seq = seq,
        sender = "Ops",
        memberId = "m-1",
        timestamp = 200.0 + seq,
    )

    @Test
    fun `saved messages replay into a log with the snapshot cursor and earlier boundary`() {
        val log = BotRoomRestore.restored(
            BotRoomReplay(
                messages = listOf(user(2, "ping"), member(3, "pong")),
                cursor = 3,
                earlierBoundary = 1,
            ),
        )

        assertEquals(listOf(2, 3), log?.events?.map { it.seq })
        assertEquals(listOf("ping", "pong"), log?.events?.map { it.payload.text("text") })
        assertEquals(listOf("You", "Ops"), log?.events?.map { it.actor.text("display_name") })
        assertEquals("t-2", log?.events?.first()?.threadId)
        assertEquals("e-2", log?.events?.first()?.eventId)
        assertEquals(3, log?.cursor)
        assertEquals(1, log?.earlierBoundary)
    }

    @Test
    fun `replayed rows carry the iOS room event fields and nulls for what was not saved`() {
        val page = BotRoomRestore.replayPage(BotRoomReplay(messages = listOf(member(3, "pong")), cursor = 3))
        val event = (page["events"] as JsonArray).single() as JsonObject

        assertEquals(JsonPrimitive(3), event["seq"])
        assertEquals(JsonPrimitive(BotRoomEvent.KIND_MESSAGE_MEMBER), event["kind"])
        assertEquals(JsonNull, event["event_id"])
        assertEquals(JsonPrimitive(203.0), event["created_at"])
        assertEquals(JsonNull, (event["payload"] as JsonObject)["thread_id"])
        assertEquals(JsonPrimitive("pong"), (event["payload"] as JsonObject)["text"])
        assertEquals(JsonPrimitive("Ops"), (event["actor"] as JsonObject)["display_name"])
        assertEquals(JsonPrimitive("m-1"), (event["actor"] as JsonObject)["id"])
        assertEquals(JsonPrimitive(3), page["cursor"])
    }

    @Test
    fun `a missing snapshot restores nothing`() {
        assertNull(BotRoomRestore.restored(null))
    }

    @Test
    fun `an empty snapshot restores nothing and rows without a sequence are skipped`() {
        assertNull(BotRoomRestore.restored(BotRoomReplay(messages = emptyList(), cursor = 0)))
        assertNull(
            BotRoomRestore.restored(
                BotRoomReplay(messages = listOf(BotRoomReplayMessage(role = "message.user", text = "no seq")), cursor = 0),
            ),
        )
        val kept = BotRoomRestore.restored(
            BotRoomReplay(
                messages = listOf(
                    BotRoomReplayMessage(role = "message.user", text = "no seq"),
                    BotRoomReplayMessage(role = "message.user", text = "zero seq", seq = 0),
                    user(4, "kept"),
                ),
                cursor = 4,
            ),
        )
        assertEquals(listOf(4), kept?.events?.map { it.seq })
    }

    @Test
    fun `a snapshot saved before its cursor was written restores at its newest row`() {
        val log = BotRoomRestore.restored(
            BotRoomReplay(messages = listOf(user(4, "a"), member(5, "b")), cursor = 0),
        )

        assertEquals(5, log?.cursor)
        assertEquals(0, log?.earlierBoundary)
    }

    @Test
    fun `a snapshot without an earlier boundary offers no load earlier`() {
        val log = BotRoomRestore.restored(BotRoomReplay(messages = listOf(user(1, "a")), cursor = 1))

        assertEquals(0, log?.earlierBoundary)
        assertTrue(log!!.earlierBoundary <= 0)
    }

    @Test
    fun `invisible rows from a snapshot advance the cursor without becoming transcript rows`() {
        val log = BotRoomRestore.restored(
            BotRoomReplay(
                messages = listOf(
                    user(1, "hi"),
                    BotRoomReplayMessage(role = "turn.started", text = "", seq = 2),
                ),
                cursor = 2,
                earlierBoundary = 0,
            ),
        )

        assertEquals(listOf(1), log?.events?.map { it.seq })
        assertEquals(2, log?.cursor)
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    @Test
    fun `the replay exposes the page cursor as an int`() {
        val page = BotRoomRestore.replayPage(BotRoomReplay(messages = emptyList(), cursor = 9))

        assertEquals(9, page.int("cursor"))
    }
}
