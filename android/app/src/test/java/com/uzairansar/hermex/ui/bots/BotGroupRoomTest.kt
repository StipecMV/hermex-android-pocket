package com.uzairansar.hermex.ui.bots

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The room models, pinned against `BotGroupRoom.swift` in Hermex iOS 2.2.0.
 *
 * The transport tests pin the frames this app writes; these pin what it accepts back, including
 * every shape a host may legitimately answer with (a missing `members`, a disbanded room, a
 * capability answer that names no authority) and the log's replay rules, which are the whole of
 * #225 S1's room reading.
 */
class BotGroupRoomTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject

    /* ------------------------------------------------------------ capabilities */

    @Test
    fun capabilitiesAreEnabledOnlyForTheDriverWithAllThreeReads() {
        val enabled = BotRoomCapabilities.fromJson(
            json(
                """{"driver":true,"methods":["groups.list","groups.state","groups.log","groups.send"],
                   "authority_gateway_id":"gw-1","max_log_limit":120}""",
            ),
        )

        assertTrue(enabled.enabled)
        assertEquals("gw-1", enabled.authority)
        assertEquals(120, enabled.pageLimit)
        assertTrue(enabled.methods.contains("groups.send"))
    }

    @Test
    fun aMissingOrRefusedReadKeepsTheGateShut() {
        assertFalse(BotRoomCapabilities.fromJson(json("""{"methods":["groups.list","groups.state","groups.log"]}""")).enabled)
        assertFalse(BotRoomCapabilities.fromJson(json("""{"driver":false,"methods":["groups.list","groups.state","groups.log"]}""")).enabled)
        assertFalse(
            "groups.log is what makes the transcript readable",
            BotRoomCapabilities.fromJson(json("""{"driver":true,"methods":["groups.list","groups.state"]}""")).enabled,
        )
        assertFalse("an empty answer", BotRoomCapabilities.fromJson(json("{}")).enabled)
    }

    @Test
    fun aDriverFlagSentAsAStringIsNotALiteralTrue() {
        // BotJSON.flag is `.bool` only (`BotProtocol.swift:34`); nothing is inferred from text.
        assertFalse(
            BotRoomCapabilities.fromJson(
                json("""{"driver":"true","methods":["groups.list","groups.state","groups.log"]}"""),
            ).enabled,
        )
    }

    @Test
    fun pageLimitIsClampedToTheTwoHundredRowWindow() {
        fun pageLimit(limit: String?) = BotRoomCapabilities.fromJson(
            json("""{"driver":true,"methods":[],"max_log_limit":$limit}"""),
        ).pageLimit

        assertEquals(200, pageLimit("500"))
        assertEquals(200, pageLimit("null"))
        assertEquals(1, pageLimit("0"))
        assertEquals(1, pageLimit("-40"))
        assertEquals(50, pageLimit("50"))
    }

    @Test
    fun seatableProfilesTellAnAbsentListFromANamedOne() {
        assertNull(
            "a dashboard names none and seats whoever its roster lists",
            BotRoomCapabilities.fromJson(json("""{"driver":true,"methods":[]}""")).seatableProfiles,
        )
        assertEquals(
            emptySet<String>(),
            BotRoomCapabilities.fromJson(json("""{"driver":true,"methods":[],"seatable_profiles":[]}""")).seatableProfiles,
        )
        assertEquals(
            setOf("scout", "coder"),
            BotRoomCapabilities.fromJson(
                json("""{"driver":true,"methods":[],"seatable_profiles":["scout","coder"]}"""),
            ).seatableProfiles,
        )
    }

    @Test
    fun anUnreadHostOffersNoRooms() {
        assertEquals(BotRoomCapabilities.None, BotRoomCapabilities())
        assertFalse(BotRoomCapabilities.None.enabled)
        assertEquals(200, BotRoomCapabilities.None.pageLimit)
    }

    /* -------------------------------------------------------------------- room */

    @Test
    fun aRoomIsItsRoomIdAndFallsBackToItForAName() {
        val room = BotGroupRoom.fromJson(
            json("""{"room_id":"sales","members":[{"member_id":"scout","profile":"scout","handle":"scout"}]}"""),
        )

        assertEquals("sales", room?.id)
        assertEquals("sales", room?.name)
        assertEquals(listOf("scout"), room?.members?.map { it.id })
        assertEquals("scout", room?.members?.first()?.name)
    }

    @Test
    fun aRoomWithoutAValidRoomIdIsNotARoom() {
        assertNull(BotGroupRoom.fromJson(json("""{"name":"Sales"}""")))
        assertNull(BotGroupRoom.fromJson(json("""{"room_id":"sales room","name":"Sales"}""")))
        assertNull(BotGroupRoom.fromJson(json("""{"room_id":"","name":"Sales"}""")))
    }

    @Test
    fun aMemberNeedsAMemberId() {
        val room = BotGroupRoom.fromJson(
            json("""{"room_id":"sales","members":[{"profile":"scout"},{"member_id":"coder","display_name":"Coder"}]}"""),
        )

        assertEquals(listOf("coder"), room?.members?.map { it.id })
        assertEquals("Coder", room?.members?.first()?.name)
    }

    @Test
    fun membersAreNamedDisplayNameThenHandleThenProfile() {
        val member = BotGroupRoom.Member.fromJson(
            json("""{"member_id":"scout","profile":"scout","handle":"sc","display_name":"Scout"}"""),
        )
        val withoutDisplay = BotGroupRoom.Member.fromJson("""{"member_id":"scout","profile":"scout","handle":"sc"}""".let(::json))

        assertEquals("Scout", member?.name)
        assertEquals("sc", withoutDisplay?.name)
    }

    @Test
    fun aRoomReadsItsSequenceAuthorityEpochAndTombstone() {
        val room = BotGroupRoom.fromJson(
            json(
                """{"room_id":"sales","name":"Sales","latest_seq":12,"authority_gateway_id":"gw-2",
                   "authority_epoch":7,"updated_at":1733500000.5}""",
            ),
        )
        val disbanded = BotGroupRoom.fromJson(json("""{"room_id":"sales","disbanded_at":1733500000}"""))
        val live = BotGroupRoom.fromJson(json("""{"room_id":"sales","disbanded_at":null}"""))

        assertEquals(12, room?.latestSeq)
        assertEquals("gw-2", room?.authority)
        assertEquals(7, room?.epoch)
        assertEquals(1733500000.5, room?.updatedAt ?: 0.0, 0.0)
        assertTrue(disbanded?.disbanded == true)
        assertFalse(live?.disbanded == true)
    }

    @Test
    fun aNegativeSequenceReadsAsZero() {
        val room = BotGroupRoom.fromJson(json("""{"room_id":"sales","latest_seq":-3}"""))

        assertEquals(0, room?.latestSeq)
    }

    @Test
    fun aRoomIsForeignOnlyWhenBothSidesNameAnAuthorityAndTheyDiffer() {
        val room = BotGroupRoom.fromJson(json("""{"room_id":"sales","authority_gateway_id":"gw-1"}"""))!!

        assertFalse(room.isForeign("gw-1"))
        assertTrue(room.isForeign("gw-2"))
        assertFalse("a host that names no authority cannot be contradicted", room.isForeign(null))
        assertFalse(BotGroupRoom("sales", "Sales", emptyList()).isForeign("gw-1"))
    }

    /* ------------------------------------------------------------------ status */

    @Test
    fun statusCountsWhatStopWouldCancelAndPollsFastWhileBusy() {
        val busy = BotRoomStatus.fromJson(
            json("""{"working":true,"blocked":false,"counts":{"stopping":1,"queued":2,"running":3}}"""),
        )
        val idle = BotRoomStatus.fromJson(json("""{"working":false,"counts":{"queued":0,"running":0}}"""))

        assertTrue(busy.working)
        assertEquals(1, busy.stopping)
        assertEquals(5, busy.stoppable)
        assertEquals(2L, busy.intervalSeconds)
        assertEquals(10L, idle.intervalSeconds)
        assertFalse(idle.working)
    }

    @Test
    fun aStoppingRoomPollsAsFastAsAWorkingOne() {
        assertEquals(2L, BotRoomStatus.fromJson(json("""{"counts":{"stopping":1}}""")).intervalSeconds)
        assertEquals(2L, BotRoomStatus.fromJson(json("""{"blocked":true}""")).intervalSeconds)
    }

    /* ------------------------------------------------------------------ events */

    @Test
    fun anEventNeedsAPositiveSequence() {
        assertNull(BotRoomEvent.fromJson(json("""{"kind":"message.user"}""")))
        assertNull(BotRoomEvent.fromJson(json("""{"seq":0,"kind":"message.user"}""")))
        assertNull(BotRoomEvent.fromJson(json("""{"seq":-1,"kind":"message.user"}""")))
        assertEquals(4, BotRoomEvent.fromJson(json("""{"seq":4}"""))?.seq)
    }

    @Test
    fun onlyTheSixTranscriptKindsAreVisibleButEveryRowAdvancesTheCursor() {
        val kinds = listOf(
            "message.user",
            "message.member",
            "turn.failed",
            "turn.cancelled",
            "room.stop_requested",
            "room.renamed",
            "message.delta",
            "member.joined",
        )

        val visible = kinds.map { kind ->
            (BotRoomEvent.fromJson(json("""{"seq":1,"kind":"$kind"}""")) ?: error("unreadable row")).visible
        }

        assertEquals(listOf(true, true, true, true, true, true, false, false), visible)
    }

    @Test
    fun aThreadIdMustBeAValidId() {
        assertEquals(
            "t-1",
            BotRoomEvent.fromJson(json("""{"seq":1,"payload":{"thread_id":"t-1"}}"""))?.threadId,
        )
        assertNull(BotRoomEvent.fromJson(json("""{"seq":1,"payload":{"thread_id":"a thread"}}"""))?.threadId)
        assertNull(BotRoomEvent.fromJson(json("""{"seq":1}"""))?.threadId)
    }

    @Test
    fun aSenderIsTheActorsDisplayNameThenTheSeatedMemberThenTheProfile() {
        val room = BotGroupRoom.fromJson(
            json("""{"room_id":"sales","members":[{"member_id":"scout","display_name":"Scout"}]}"""),
        )!!
        fun sender(event: String) = BotRoomEvent.fromJson(json(event))?.sender(room)

        assertEquals(
            "Chief",
            sender("""{"seq":1,"kind":"message.member","actor":{"display_name":"Chief"}}"""),
        )
        assertEquals(
            "Scout",
            sender("""{"seq":1,"kind":"message.member","payload":{"member_id":"scout"},"actor":{"id":"scout"}}"""),
        )
        assertEquals("coder", sender("""{"seq":1,"kind":"message.member","actor":{"profile":"coder"}}"""))
        assertNull("the caller localizes iOS's Bot fallback", sender("""{"seq":1,"kind":"message.member"}"""))
    }

    @Test
    fun onlyaUserOrMemberMessageCountsAsConversation() {
        fun events(vararg kinds: String): Sequence<BotRoomEvent> = kinds.asSequence().map {
            BotRoomEvent.fromJson(json("""{"seq":1,"kind":"$it"}"""))!!
        }

        assertFalse(BotRoomEvent.hasConversation(events("room.renamed")))
        assertFalse(BotRoomEvent.hasConversation(emptySequence()))
        assertTrue(BotRoomEvent.hasConversation(events("room.renamed", "message.user")))
        assertTrue(BotRoomEvent.hasConversation(events("message.member")))
    }

    @Test
    fun aSystemRowIsTheCatalogueTemplateAndItsOneArgument() {
        fun text(event: String) = BotRoomEvent.fromJson(json(event))?.systemText()

        assertEquals(BotRoomSystemText("Failed: %@", "boom"), text("""{"seq":1,"kind":"turn.failed","payload":{"error":"boom"}}"""))
        assertEquals(BotRoomSystemText("Turn failed"), text("""{"seq":1,"kind":"turn.failed"}"""))
        assertEquals(BotRoomSystemText("Turn cancelled"), text("""{"seq":1,"kind":"turn.cancelled"}"""))
        assertEquals(BotRoomSystemText("Stop requested"), text("""{"seq":1,"kind":"room.stop_requested"}"""))
        assertEquals(
            BotRoomSystemText("Room renamed to %@", "Sales"),
            text("""{"seq":1,"kind":"room.renamed","payload":{"name":"Sales"}}"""),
        )
        assertNull("a message is not a system row", text("""{"seq":1,"kind":"message.user"}"""))
    }

    /* ----------------------------------------------------------------- threads */

    @Test
    fun threadsAreGroupedByThreadAndSortedByTheirNewestRow() {
        val rows = listOf(
            (3 to "thread-a"),
            (1 to "thread-b"),
            (9 to "thread-a"),
            (5 to "thread-b"),
        ).map { (seq, thread) ->
            BotRoomEvent.fromJson(json("""{"seq":$seq,"kind":"message.member","payload":{"thread_id":"$thread"}}"""))!!
        }

        val threads = BotRoomThread.group(rows, hasEarlier = false)

        assertEquals(listOf("thread-a", "thread-b"), threads.map { it.id })
        assertEquals(listOf(3, 9), threads.first().events.map { it.seq })
        assertEquals(9, threads.first().latest.seq)
    }

    @Test
    fun aThreadWithoutAWholeHistoryHasNoRoot() {
        fun thread(events: List<BotRoomEvent>, partial: Boolean) = BotRoomThread("t", events, partial)
        val user = BotRoomEvent.fromJson(json("""{"seq":1,"kind":"message.user"}"""))!!
        val member = BotRoomEvent.fromJson(json("""{"seq":2,"kind":"message.member"}"""))!!

        assertEquals(user, thread(listOf(user, member), partial = false).root)
        assertNull(thread(listOf(user, member), partial = true).root)
        assertEquals(1, thread(listOf(user, member), partial = false).replyCount)
        assertEquals(2, thread(listOf(user, member), partial = true).replyCount)
        assertEquals(
            "no opening message means every message is a reply",
            2,
            thread(listOf(member, member), partial = false).replyCount,
        )
    }

    /* --------------------------------------------------------------------- log */

    private fun page(cursor: Int, vararg rows: String): JsonObject =
        json("""{"cursor":$cursor,"events":[${rows.joinToString(",")}]}""")

    private fun row(seq: Int, kind: String = BotRoomEvent.KIND_MESSAGE_MEMBER): String =
        """{"seq":$seq,"kind":"$kind"}"""

    @Test
    fun aPageAdvancesTheCursorAndDrawsOnlyVisibleRows() {
        val log = BotRoomLog()

        log.apply(page(3, row(1), row(2, "member.joined"), row(3)))

        assertEquals(3, log.cursor)
        assertEquals(listOf(1, 3), log.events.map { it.seq })
    }

    @Test
    fun anUnchangedPageLeavesTheTranscriptUntouched() {
        val log = BotRoomLog()
        log.apply(page(2, row(1), row(2)))
        val before = log.events

        log.apply(page(2, row(1), row(2)))

        assertEquals(before, log.events)
        assertEquals(2, log.cursor)
    }

    @Test
    fun theCursorNeverWalksBackwards() {
        val log = BotRoomLog()
        log.apply(page(9, row(9)))

        log.apply(page(4))

        assertEquals(9, log.cursor)
    }

    @Test
    fun aPageWithOnlyUnknownRowsStillMovesTheCursor() {
        val log = BotRoomLog()

        log.apply(page(7, row(6, "member.joined"), row(7, "typing.started")))

        assertEquals(7, log.cursor)
        assertTrue("nothing visible, so nothing drawn", log.events.isEmpty())
    }

    @Test
    fun beginStartsAtTheWindowBeforeTheLatestRow() {
        val log = BotRoomLog()
        log.apply(page(5, row(5)))

        log.begin(latest = 900)

        assertEquals(700, log.cursor)
        assertEquals(700, log.earlierBoundary)
        assertTrue(log.events.isEmpty())
    }

    @Test
    fun anAcknowledgmentInsertsItsBubbleWithoutSkippingUnreadRows() {
        val log = BotRoomLog()
        log.apply(page(4, row(4)))
        val mine = json(row(9))

        log.acknowledge(mine)

        assertEquals(listOf(4, 9), log.events.map { it.seq })
        assertEquals("the log read resumes at 4", 4, log.cursor)
    }

    @Test
    fun aLateRowIsSortedIntoPlaceRatherThanAppended() {
        val log = BotRoomLog()
        log.apply(page(5, row(5)))

        log.apply(page(6, row(3), row(6)))

        assertEquals(listOf(3, 5, 6), log.events.map { it.seq })
        assertEquals(6, log.cursor)
    }

    @Test
    fun aRecentWindowKeepsTheNewestFiveHundredRowsAndItsReplayMarks() {
        val log = BotRoomLog()
        log.apply(page(600, *Array(600) { row(it + 1) }))
        log.loadedEarlier(from = 0)

        val window = log.recentWindow()

        assertEquals(500, window.events.size)
        assertEquals(101, window.events.first().seq)
        assertEquals(600, window.events.last().seq)
        assertEquals("the window still knows history ends at 100", 100, window.earlierBoundary)
        assertEquals(600, window.cursor)
        assertEquals("a saved window must not shrink the loaded one", 600, log.events.size)
    }

    @Test
    fun aShortLogIsItsOwnWindow() {
        val log = BotRoomLog()
        log.apply(page(2, row(1), row(2)))

        val window = log.recentWindow()

        assertEquals(listOf(1, 2), window.events.map { it.seq })
        assertEquals(0, window.earlierBoundary)
    }

    @Test
    fun windowStartIsTwoHundredRowsBackAndNeverNegative() {
        assertEquals(0, BotRoomLog.windowStart(before = 120))
        assertEquals(0, BotRoomLog.windowStart(before = 200))
        assertEquals(1, BotRoomLog.windowStart(before = 201))
        assertEquals(800, BotRoomLog.windowStart(before = 1000))
    }

    /* ----------------------------------------------------------------- failure */

    @Test
    fun aRefusalSaysWhatTheRoomCannotDo() {
        assertTrue(BotRoomFailure(code = 4114).expired)
        assertTrue(BotRoomFailure(code = 0, reason = "room_history_expired").expired)
        assertTrue(BotRoomFailure(code = 4123).needsGatewayRestart)
        assertTrue(BotRoomFailure(code = 0, reason = "stale_generation").staleGeneration)

        assertEquals(
            "This room’s history is no longer available.",
            BotRoomFailure(code = 4114).message,
        )
        assertEquals(
            "Restart the Hermes gateway on your Mac, then reconnect.",
            BotRoomFailure(code = 4123).message,
        )
        assertEquals(
            "This chat changed on the server. Reopen it and try again.",
            BotRoomFailure(code = 0, reason = "stale_generation").message,
        )
        assertNull("anything else is the host's own sentence", BotRoomFailure(code = 5000).message)
    }

    @Test
    fun theRoomIdRulesAreTheTransportsRules() {
        assertEquals(
            com.uzairansar.hermex.transport.RoomRpc.validId("sales"),
            BotRoomRPC.validID("sales"),
        )
        assertFalse(BotRoomRPC.validID("sales room"))
        assertTrue(BotRoomRPC.validText("hi"))
        assertFalse(BotRoomRPC.validName(" "))
    }
}
