package com.uzairansar.hermex.move

import com.uzairansar.hermex.move.MoveToHermesReconcile.Change
import com.uzairansar.hermex.move.MoveToHermesReconcile.Operation
import com.uzairansar.hermex.move.MoveToHermesReconcile.Outcome
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The runner's contract, ported from the iOS cases (#1216): a pass applies what the journal doesn't
 * show as done, a resume after a partial run performs only the missing writes, a refusal is
 * reported without stopping the rest, a missing folder is counted per chat, and a write whose reply
 * was lost is settled by reading rather than sent again.
 */
class MoveToHermesRunnerTest {

    @Before
    fun clearClaims() {
        MoveJournalClaims.clear()
    }

    @Test
    fun `a pass applies the planned writes and reports them`() = runTest {
        val fixtures = Fixtures()

        val state = fixtures.runner().start(fixtures.review())

        val report = (state as MoveToHermesState.Finished).report
        assertEquals(listOf("title:Chat A", "title:Chat B"), fixtures.writes.calls)
        assertEquals(2, report.changesApplied)
        assertEquals(emptyList<Operation>(), report.changesNotApplied)
        assertTrue(fixtures.storage.lines.getValue(KEY.id).first() is MoveJournalEvent.Plans)
    }

    @Test
    fun `appends that suspend before they store take contiguous sequences and send each write once`() =
        runTest {
            val fixtures = Fixtures()
            // Every append is numbered and then suspends before it stores the line, as Room's
            // insert does. Three sessions log their Changing at once, so a journal that numbers
            // outside a lock hands out 1, 1, 1 and the second insert aborts (#177).
            fixtures.storage.suspendsAppends = true
            val third = fixtures.third

            val state = fixtures.runner().start(fixtures.review(fixtures.first, fixtures.second, third))

            val report = (state as MoveToHermesState.Finished).report
            assertEquals(3, report.changesApplied)
            // Each chat's title write went out exactly once.
            assertEquals(listOf("title:Chat A", "title:Chat B", "title:Chat C"), fixtures.writes.calls.sorted())
            val sequences = fixtures.storage.sequences.getValue(KEY.id)
            assertEquals((1..sequences.size).toList(), sequences)
            assertEquals(fixtures.storage.lines.getValue(KEY.id).size, sequences.size)
            assertEquals(0, fixtures.storage.duplicateSeqAborts)
        }

    @Test
    fun `a resume after a partial run performs only the missing writes`() = runTest {
        val fixtures = Fixtures()
        // The journal dies while the second chat's write is being logged: the first chat is done,
        // the second is logged as not sent.
        fixtures.storage.failsOn = { it is MoveJournalEvent.Changing && it.operation.id == B }

        val paused = fixtures.runner().start(fixtures.review())

        assertEquals(MoveToHermesState.Paused(MovePause.SaveFailed), paused)
        assertEquals(listOf("title:Chat A"), fixtures.writes.calls)

        fixtures.storage.failsOn = { false }
        fixtures.writes.calls.clear()
        val resumed = MoveToHermesRunner(KEY, fixtures.storage, fixtures.reads, fixtures.writes).resume()

        assertEquals(listOf("title:Chat B"), fixtures.writes.calls)
        assertEquals(2, (resumed as MoveToHermesState.Finished).report.changesApplied)
    }

    @Test
    fun `a refused title is reported and does not abort the rest`() = runTest {
        val fixtures = Fixtures()
        fixtures.writes.refusals["title:Chat A"] = MoveWriteFailure.Refused(400, "That title is reserved.")

        val state = fixtures.runner().start(fixtures.review())

        val report = (state as MoveToHermesState.Finished).report
        assertEquals(listOf("title:Chat A", "title:Chat B"), fixtures.writes.calls)
        assertEquals(1, report.changesApplied)
        assertEquals(
            listOf(RejectedChange(Operation(A, "default", Change.Title(from = null, to = "Chat A")), "That title is reserved.")),
            report.changesRejected,
        )
    }

    @Test
    fun `a missing folder is counted per chat`() = runTest {
        val fixtures = Fixtures()
        fixtures.writes.refusals["folder:/work"] = MoveWriteFailure.Refused(4017, "No such folder.")
        val a = fixtures.first.copy(workspace = "/work")
        val b = fixtures.second.copy(workspace = "/work")

        val state = fixtures.runner().start(fixtures.review(a, b))

        val report = (state as MoveToHermesState.Finished).report
        // One folder, two chats: the report counts chats, which is what iOS's copy fix says.
        assertEquals(2, report.foldersMissing.size)
        assertEquals(2, report.chatsMissingFolder)
        assertEquals(2, report.changesApplied)
        assertEquals(mapOf(A to "Chat A", B to "Chat B"), report.titles)
    }

    @Test
    fun `a write whose reply was lost is settled by reading and never resent`() = runTest {
        val fixtures = Fixtures()
        fixtures.writes.refusals["title:Chat A"] = MoveWriteFailure.Unavailable("The reply never arrived.")

        val first = fixtures.runner().start(fixtures.review())

        val report = (first as MoveToHermesState.Finished).report
        assertEquals(
            listOf(Operation(A, "default", Change.Title(from = null, to = "Chat A"))),
            report.changesUnconfirmed,
        )

        fixtures.writes.calls.clear()
        val resumed = MoveToHermesRunner(KEY, fixtures.storage, fixtures.reads, fixtures.writes).resume()

        assertEquals(emptyList<String>(), fixtures.writes.calls)
        assertEquals(report, (resumed as MoveToHermesState.Finished).report)
    }

    @Test
    fun `a streaming chat holds the pass until it finishes`() = runTest {
        val fixtures = Fixtures()
        var streaming: Set<String>? = setOf(A)
        val runner = MoveToHermesRunner(KEY, fixtures.storage, fixtures.reads, fixtures.writes, { streaming })

        val paused = runner.start(fixtures.review())

        assertEquals(MoveToHermesState.Paused(MovePause.Streaming(1)), paused)
        assertEquals(emptyList<String>(), fixtures.writes.calls)
        assertEquals(MoveSnapshot(report = pausedReport(runner), total = 2, changesLeft = 0, unplanned = 2), runner.snapshot())

        streaming = emptySet()
        val state = runner.resume()

        assertEquals(listOf("title:Chat A", "title:Chat B"), fixtures.writes.calls)
        assertEquals(2, (state as MoveToHermesState.Finished).report.changesApplied)
    }

    @Test
    fun `an unreadable source holds the pass rather than assuming nothing runs`() = runTest {
        val fixtures = Fixtures()

        val state = MoveToHermesRunner(KEY, fixtures.storage, fixtures.reads, fixtures.writes, { null })
            .start(fixtures.review())

        assertEquals(MoveToHermesState.Paused(MovePause.SourceUnreadable), state)
        assertEquals(emptyList<String>(), fixtures.writes.calls)
    }

    @Test
    fun `cancelling the pass stops at the next request`() = runTest {
        val fixtures = Fixtures()
        lateinit var job: Job
        fixtures.writes.onCall = { count ->
            if (count == 1) {
                // The write landed, and the reply — and the pass — never came back.
                fixtures.reads.snapshots["default" to A] = MoveSessionSnapshot(title = "Chat A")
                job.cancel()
            }
        }
        val runner = fixtures.runner()

        job = launch { runner.start(fixtures.review()) }
        job.join()

        assertEquals(MoveToHermesState.Paused(MovePause.Cancelled), runner.state.value)
        assertEquals(listOf("title:Chat A"), fixtures.writes.calls)

        fixtures.writes.calls.clear()
        fixtures.writes.onCall = null
        val resumed = MoveToHermesRunner(KEY, fixtures.storage, fixtures.reads, fixtures.writes).resume()

        // The write whose reply was lost is read back, not sent again; only the second chat's is.
        assertEquals(listOf("title:Chat B"), fixtures.writes.calls)
        assertEquals(2, (resumed as MoveToHermesState.Finished).report.changesApplied)
    }

    @Test
    fun `finish early ends a paused move with what it left`() = runTest {
        val fixtures = Fixtures()
        val runner = MoveToHermesRunner(KEY, fixtures.storage, fixtures.reads, fixtures.writes, { setOf(A) })
        runner.start(fixtures.review())

        val state = runner.finishEarly()

        val report = (state as MoveToHermesState.Finished).report
        assertTrue(report.finishedEarly)
        assertEquals(listOf(A, B), report.notReconciled)
        assertEquals(0, report.changesApplied)
        assertEquals(emptyList<String>(), fixtures.writes.calls)
    }

    @Test
    fun `a second start is refused while the journal is there`() = runTest {
        val fixtures = Fixtures()
        val runner = fixtures.runner()
        runner.start(fixtures.review())

        val again = runner.start(fixtures.review())

        assertEquals(MoveToHermesState.NotStarted(MoveStartFailure.ALREADY_STARTED), again)
    }

    @Test
    fun `a journal that can't be trusted pauses instead of replaying`() = runTest {
        val fixtures = Fixtures()

        fixtures.storage.damaged = true
        assertEquals(
            MoveToHermesState.Paused(MovePause.Damaged),
            MoveToHermesRunner(KEY, fixtures.storage, fixtures.reads, fixtures.writes).resume(),
        )

        fixtures.storage.damaged = false
        fixtures.storage.unreadable = true
        assertEquals(
            MoveToHermesState.Paused(MovePause.Unreadable),
            MoveToHermesRunner(KEY, fixtures.storage, fixtures.reads, fixtures.writes).resume(),
        )
    }

    @Test
    fun `a damaged journal is recovered over and reported as such`() = runTest {
        val fixtures = Fixtures()
        fixtures.storage.damaged = true

        val state = fixtures.runner().start(fixtures.review())

        assertTrue((state as MoveToHermesState.Finished).report.recovered)
        assertEquals(2, state.report.changesApplied)
    }

    @Test
    fun `a plan the journal can't be written for starts nothing`() = runTest {
        val fixtures = Fixtures()
        fixtures.storage.createFails = true

        val state = fixtures.runner().start(fixtures.review())

        assertEquals(MoveToHermesState.NotStarted(MoveStartFailure.JOURNAL), state)
        assertEquals(emptyList<String>(), fixtures.writes.calls)
    }

    private suspend fun pausedReport(runner: MoveToHermesRunner): MoveToHermesReport =
        runner.snapshot()!!.report

    /** Two chats in the destination Profile, one fake of each collaborator. */
    private class Fixtures {
        val storage = FakeJournalStorage()
        val reads = FakeReads()
        val writes = FakeWrites()
        val first = MoveToHermesSourceChat(id = A, profile = "default", title = "Chat A")
        val second = MoveToHermesSourceChat(id = B, profile = "default", title = "Chat B")
        val third = MoveToHermesSourceChat(id = C, profile = "default", title = "Chat C")

        init {
            reads.snapshots["default" to A] = MoveSessionSnapshot()
            reads.snapshots["default" to B] = MoveSessionSnapshot()
            reads.snapshots["default" to C] = MoveSessionSnapshot()
        }

        fun runner() = MoveToHermesRunner(KEY, storage, reads, writes)

        fun review(vararg chats: MoveToHermesSourceChat = arrayOf(first, second)) = MoveToHermesReview(
            firstMove = true,
            profiles = listOf(MoveToHermesProfileMapping("default", "default")),
            hermesProfiles = listOf("default"),
            entries = chats.map { MoveToHermesScan.Entry(it, MoveToHermesLocation.Present("default")) },
        )
    }

    private class FakeJournalStorage : MoveToHermesJournalStorage {
        val reviews = LinkedHashMap<String, MoveToHermesReview>()
        val lines = LinkedHashMap<String, MutableList<MoveJournalEvent>>()

        /** Every line number actually stored, per journal, in the order it was stored. */
        val sequences = LinkedHashMap<String, MutableList<Int>>()

        /**
         * Suspends an append between numbering it and storing it, which is what Room's `insert`
         * does: the journal's line number is handed out before the insert suspends.
         */
        var suspendsAppends = false

        /** Appends that found their number taken: what `OnConflictStrategy.ABORT` rejects. */
        var duplicateSeqAborts = 0

        /** Fails the journal's write of an event, as a full disk or a dead database would. */
        var failsOn: (MoveJournalEvent) -> Boolean = { false }
        var createFails = false
        var damaged = false
        var unreadable = false

        override suspend fun create(key: MoveJournalKey, review: MoveToHermesReview): MoveToHermesJournal {
            if (createFails) throw MoveJournalFailure("The move's plan could not be written.")
            reviews[key.id] = review
            lines[key.id] = mutableListOf()
            sequences[key.id] = mutableListOf()
            return FakeJournal(key)
        }

        override suspend fun open(key: MoveJournalKey): MoveJournalOpened = when {
            unreadable -> MoveJournalOpened.Unreadable
            damaged -> MoveJournalOpened.Damaged
            key.id !in reviews -> MoveJournalOpened.Missing
            else -> MoveJournalOpened.Ready(FakeJournal(key))
        }

        override suspend fun discard(key: MoveJournalKey) {
            reviews.remove(key.id)
            lines.remove(key.id)
            sequences.remove(key.id)
        }

        private inner class FakeJournal(private val key: MoveJournalKey) : MoveToHermesJournal {
            override val review: MoveToHermesReview get() = reviews.getValue(key.id)

            // The journal numbers its lines under the same lock the Room journal uses; only the
            // row write below is this fake's.
            private val appender = MoveJournalAppender(lines.getValue(key.id).toList()) { seq, event ->
                if (suspendsAppends) yield()
                if (failsOn(event)) throw MoveJournalFailure("The journal is full.")
                if (seq != lines.getValue(key.id).size + 1) {
                    duplicateSeqAborts += 1
                    throw MoveJournalFailure("A line numbered $seq is already stored.")
                }
                lines.getValue(key.id) += event
                sequences.getValue(key.id) += seq
            }

            override val events: List<MoveJournalEvent> get() = appender.events

            override suspend fun append(event: MoveJournalEvent) = appender.append(event)

            override suspend fun discard() {
                reviews.remove(key.id)
                lines.remove(key.id)
                sequences.remove(key.id)
            }
        }
    }

    private class FakeReads : MoveToHermesReadTransport {
        val snapshots = LinkedHashMap<Pair<String, String>, MoveSessionSnapshot>()
        val unreadable = mutableSetOf<Pair<String, String>>()

        override suspend fun webuiListing(): MoveWebuiListing = MoveWebuiListing(emptyList())

        override suspend fun scanPage(profile: String, offset: Int, limit: Int): MoveHermesScanPage =
            MoveHermesScanPage(emptyList(), total = 0)

        override suspend fun sessionRow(profile: String, id: String): MoveRowLookup =
            if (snapshots.containsKey(profile to id)) MoveRowLookup.Found(id) else MoveRowLookup.Absent

        override suspend fun snapshot(profile: String, id: String): MoveSnapshotRead {
            if ((profile to id) in unreadable) return MoveSnapshotRead.Unreadable
            return snapshots[profile to id]?.let(MoveSnapshotRead::Row) ?: MoveSnapshotRead.Absent
        }
    }

    private class FakeWrites : MoveToHermesWrites {
        val calls = mutableListOf<String>()
        val refusals = mutableMapOf<String, MoveWriteFailure>()
        var onCall: (suspend (Int) -> Unit)? = null

        override suspend fun setTitle(profile: String, id: String, title: String) = record("title:$title")

        override suspend fun setPinned(profile: String, id: String, pinned: Boolean) = record("pinned:$pinned")

        override suspend fun moveToFolder(profile: String, id: String, folder: String) = record("folder:$folder")

        private suspend fun record(call: String) {
            calls += call
            onCall?.invoke(calls.size)
            refusals[call]?.let { throw it }
        }
    }

    private companion object {
        const val A = "a1b2c3d4"
        const val B = "b2c3d4e5"
        const val C = "c3d4e5f6"
        val KEY = MoveJournalKey(source = "https://webui.example", destination = "https://hermes.example")
    }
}
