package com.uzairansar.hermex.move

import com.uzairansar.hermex.move.MoveToHermesReconcile.Change
import com.uzairansar.hermex.move.MoveToHermesReconcile.Operation
import com.uzairansar.hermex.move.MoveToHermesReconcile.Outcome
import com.uzairansar.hermex.move.MoveToHermesReconcile.Plan
import com.uzairansar.hermex.move.MoveToHermesReconcile.Planned
import com.uzairansar.hermex.move.MoveToHermesReconcile.Target
import com.uzairansar.hermex.move.MoveToHermesScan.Entry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The journal's stored form (#1216), ported from the iOS cases: the Review round-trips, a line is
 * only accepted when it belongs to the plan it is filed under, and a sequence with a gap or a line
 * aimed at another chat is damage rather than something to replay.
 */
class MoveToHermesJournalTest {

    @Test
    fun `the review round-trips with every chat and its location`() {
        val review = review(
            Entry(chats.getValue(CHAT), MoveToHermesLocation.Present("work")),
            Entry(chats.getValue(OTHER), MoveToHermesLocation.Missing),
            Entry(chats.getValue(THIRD), MoveToHermesLocation.Unknown),
        )

        val decoded = MoveJournalCodec.decodeReview(MoveJournalCodec.encodeReview(review))

        assertEquals(review, decoded)
        assertEquals("default", decoded.destination(chats.getValue(CHAT)))
        assertEquals("work", decoded.destination(chats.getValue(THIRD)))
        assertNull(decoded.destination(MoveToHermesSourceChat(id = "other", profile = "unmapped")))
    }

    @Test
    fun `a review with a Profile kept on the webui round-trips and its report names it`() {
        val review = review(
            Entry(chats.getValue(CHAT), MoveToHermesLocation.Present("default")),
            Entry(chats.getValue(THIRD), MoveToHermesLocation.Missing),
        ).copy(
            profiles = listOf(MoveToHermesProfileMapping("default", "default")),
            keptOnWebui = listOf("work"),
        )
        val report = MoveToHermesReport(keptOnWebui = listOf(THIRD))

        val decoded = MoveJournalCodec.decodeReview(MoveJournalCodec.encodeReview(review))
        assertEquals(review, decoded)
        assertNull(decoded.destination(chats.getValue(THIRD)))
        val line = MoveJournalCodec.encodeEvent(1, MoveJournalEvent.Finished(report))
        assertEquals(listOf<MoveJournalEvent>(MoveJournalEvent.Finished(report)), MoveJournalCodec.decodeEvents(listOf(line), review))
    }

    @Test
    fun `a plan for a newer format is readable as a version but not as a plan`() {
        val text = MoveJournalCodec.encodeReview(review(Entry(chats.getValue(CHAT), MoveToHermesLocation.Present("default"))))
            .replace("\"version\":${MoveJournalCodec.VERSION}", "\"version\":${MoveJournalCodec.VERSION + 1}")

        assertEquals(MoveJournalCodec.VERSION + 1, MoveJournalCodec.reviewVersion(text))
        assertNull(MoveJournalCodec.reviewVersion("not a plan"))
    }

    @Test
    fun `a plan that doesn't decode is damage`() {
        val failure = runCatching { MoveJournalCodec.decodeReview("{\"version\":1}") }.exceptionOrNull()

        assertTrue(failure is MoveJournalDamage)
    }

    @Test
    fun `every kind of line round-trips`() = runTest {
        val review = review(Entry(chats.getValue(CHAT), MoveToHermesLocation.Present("default")))
        val operations = listOf(
            Operation(CHAT, "default", Change.Title(from = null, to = "Chat")),
            Operation(CHAT, "default", Change.Pinned(from = false, to = true)),
            Operation(CHAT, "default", Change.Folder(from = null, to = "/work/")),
        )
        val report = MoveToHermesReport(
            changesApplied = 1,
            foldersMissing = listOf(operations[2]),
            changesRejected = listOf(RejectedChange(operations[0], "That title is reserved.")),
            notReconciled = listOf(CHAT),
            notCopied = listOf(CHAT),
            titles = mapOf(CHAT to "Chat"),
        )
        val events = listOf(
            MoveJournalEvent.Plans(
                mapOf(CHAT to Planned.Ready(Plan(Target(chats.getValue(CHAT), "default", true), CHAT, operations))),
            ),
            MoveJournalEvent.Changing(operations[0]),
            MoveJournalEvent.Changed(operations[0], Outcome.Applied),
            MoveJournalEvent.Changed(operations[1], Outcome.Rejected("in use")),
            MoveJournalEvent.Finished(report),
        )

        val lines = events.mapIndexed { index, event -> MoveJournalCodec.encodeEvent(index + 1, event) }
        val decoded = MoveJournalCodec.decodeEvents(lines, review)

        assertEquals(events, decoded)
    }

    @Test
    fun `a journal whose numbering starts late is damage`() {
        val review = review(Entry(chats.getValue(CHAT), MoveToHermesLocation.Present("default")))
        val line = MoveJournalCodec.encodeEvent(
            2,
            MoveJournalEvent.Changing(Operation(CHAT, "default", Change.Title(from = null, to = "Chat"))),
        )

        val failure = runCatching { MoveJournalCodec.decodeEvents(listOf(line), review) }.exceptionOrNull()

        assertTrue(failure is MoveJournalDamage)
    }

    @Test
    fun `a line naming a chat the review doesn't hold is damage`() {
        val review = review(Entry(chats.getValue(CHAT), MoveToHermesLocation.Present("default")))
        val line = MoveJournalCodec.encodeEvent(
            1,
            MoveJournalEvent.Changing(Operation(OTHER, "default", Change.Title(from = null, to = "Chat"))),
        )

        val failure = runCatching { MoveJournalCodec.decodeEvents(listOf(line), review) }.exceptionOrNull()

        assertTrue(failure is MoveJournalDamage)
    }

    @Test
    fun `a line naming a profile the review doesn't hold is damage`() {
        val review = review(Entry(chats.getValue(CHAT), MoveToHermesLocation.Present("default")))
        val line = MoveJournalCodec.encodeEvent(
            1,
            MoveJournalEvent.Changing(Operation(CHAT, "elsewhere", Change.Title(from = null, to = "Chat"))),
        )

        val failure = runCatching { MoveJournalCodec.decodeEvents(listOf(line), review) }.exceptionOrNull()

        assertTrue(failure is MoveJournalDamage)
    }

    @Test
    fun `a plan whose write names another chat is damage`() {
        val review = review(Entry(chats.getValue(CHAT), MoveToHermesLocation.Present("default")))
        val plan = Planned.Ready(
            Plan(
                target = Target(chats.getValue(CHAT), "default", copied = true),
                draftSession = CHAT,
                operations = listOf(Operation(OTHER, "default", Change.Title(from = null, to = "Chat"))),
            ),
        )
        val line = MoveJournalCodec.encodeEvent(1, MoveJournalEvent.Plans(mapOf(CHAT to plan)))

        val failure = runCatching { MoveJournalCodec.decodeEvents(listOf(line), review) }.exceptionOrNull()

        assertTrue(failure is MoveJournalDamage)
    }

    @Test
    fun `a line that isn't json is damage`() {
        val review = review(Entry(chats.getValue(CHAT), MoveToHermesLocation.Present("default")))

        val failure = runCatching { MoveJournalCodec.decodeEvents(listOf("{}"), review) }.exceptionOrNull()

        assertTrue(failure is MoveJournalDamage)
    }

    private fun review(vararg entries: Entry) = MoveToHermesReview(
        firstMove = true,
        profiles = listOf(MoveToHermesProfileMapping("default", "default"), MoveToHermesProfileMapping("work", "work")),
        hermesProfiles = listOf("default", "work"),
        entries = entries.toList(),
    )

    private companion object {
        const val CHAT = "a1b2c3d4"
        const val OTHER = "e5f60718"
        const val THIRD = "1a2b3c4d"

        val chats = mapOf(
            CHAT to MoveToHermesSourceChat(id = CHAT, profile = "default", title = "Chat"),
            OTHER to MoveToHermesSourceChat(id = OTHER, profile = "default", title = "Other"),
            THIRD to MoveToHermesSourceChat(id = THIRD, profile = "work", title = "Third", workspace = "/work"),
        )
    }
}
