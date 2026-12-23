package com.uzairansar.hermex.ui.move

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.move.MoveDestinationProfile
import com.uzairansar.hermex.move.MoveJournalClaims
import com.uzairansar.hermex.move.MoveJournalEvent
import com.uzairansar.hermex.move.MovePause
import com.uzairansar.hermex.move.MoveStartFailure
import com.uzairansar.hermex.move.MoveToHermesLocation
import com.uzairansar.hermex.move.MoveToHermesProfileMapping
import com.uzairansar.hermex.move.MoveToHermesReport
import com.uzairansar.hermex.move.MoveToHermesReview
import com.uzairansar.hermex.move.MoveToHermesScan
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The Move screen's state machine (#147), as iOS `MoveToHermesModel` defines it: the host step,
 * the scan and Review, Move/Resume/Finish with What's Done/Start Over, the progress and report
 * states, the pauses, and the refusals and failures that stop a pass before it changes anything.
 * Runs against [TestMoveEnvironment]'s fakes through the real [com.uzairansar.hermex.move.MoveToHermesRunner].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MoveToHermesViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val source = testServer("https://webui.example", "WebUI", ServerKind.Webui)
    private val destination = testServer("https://hermes.example", "Hermes", ServerKind.Dashboard)
    private val other = testServer("https://other.example", "Other", ServerKind.Dashboard)

    @Before
    fun clearClaims() {
        MoveJournalClaims.clear()
    }

    // MARK: Opening (iOS `open`)

    @Test
    fun `open asks which host when no destination holds a journal`() = runTest {
        val environment = TestMoveEnvironment(source)
        val model = startMove(environment)

        model.open()
        runCurrent()

        val state = model.state.value
        assertEquals(MoveToHermesScreen.ChooseHost, state.screen)
        // The source is never offered as its own destination.
        assertEquals(listOf(destination, other), state.destinations)
        assertNull(state.destination)
    }

    @Test
    fun `open picks the first configured destination that holds a journal`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.storage.reviews[environment.key(other).id] = review(entry("a"))
        val model = startMove(environment)

        model.open()
        runCurrent()

        assertEquals(other, model.state.value.destination)
        assertEquals(MoveToHermesScreen.Paused(MovePause.WorkLeft), model.state.value.screen)
    }

    @Test
    fun `choosing the source itself does nothing`() = runTest {
        val environment = TestMoveEnvironment(source)
        val model = startMove(environment)
        model.open()
        runCurrent()

        model.choose(source)
        runCurrent()

        assertEquals(MoveToHermesScreen.ChooseHost, model.state.value.screen)
        assertNull(model.state.value.destination)
    }

    // MARK: Scan (iOS A1b)

    @Test
    fun `a host that cannot be read stops the check and try again rescans`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.profilesError = IllegalStateException("Check the address.")
        environment.reads.chats = listOf(sourceChat("a", "default", "Alpha"))
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()

        assertEquals(MoveToHermesScreen.Checking, model.state.value.screen)
        assertEquals(MoveCopy.Key("Check the address."), model.state.value.checking.hostError)
        assertFalse(model.state.value.checking.signedIn)

        environment.profilesError = null
        model.retryScan()
        runCurrent()

        assertEquals(MoveToHermesScreen.Review, model.state.value.screen)
        assertTrue(model.state.value.checking.signedIn)
        assertNull(model.state.value.checking.hostError)
    }

    @Test
    fun `an empty Profile roster reads as a host error`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.destinationProfiles = emptyList()
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()

        assertEquals(MoveToHermesScreen.Checking, model.state.value.screen)
        assertEquals(
            MoveCopy.format("Couldn’t read %@’s Profiles. Try again.", "Hermes"),
            model.state.value.checking.hostError,
        )
    }

    @Test
    fun `a source list that cannot be read fails the second step`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.reads.listingFails = true
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()

        assertEquals(MoveToHermesScreen.Checking, model.state.value.screen)
        assertTrue(model.state.value.checking.sourceFailed)
    }

    // MARK: Review and mapping (iOS A2/M)

    @Test
    fun `review counts where the chats are and preselects a same-named or default Profile`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.destinationProfiles = listOf(
            MoveDestinationProfile("default", isDefault = true),
            MoveDestinationProfile("personal"),
        )
        environment.reads.chats = listOf(
            sourceChat("a", "default", "Alpha"),
            sourceChat("b", "work", "Beta"),
        )
        environment.reads.present = mapOf("a" to "Alpha")
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()

        val state = model.state.value
        val review = state.review!!
        assertEquals(MoveToHermesScreen.Review, state.screen)
        assertEquals(
            listOf(
                MoveProfileChoiceUi("default", 1, sameName = true),
                MoveProfileChoiceUi("work", 1, sameName = false),
            ),
            review.profiles,
        )
        assertEquals("default", review.hermesDefault)
        assertEquals(MoveReviewCountsUi(present = 1, notCopied = 1), review.counts)
        // A same-named Profile keeps its name; anything else starts on the host's default.
        assertEquals(
            mapOf(
                "default" to MoveProfileDestination.Hermes("default"),
                "work" to MoveProfileDestination.Hermes("default"),
            ),
            state.mapping,
        )
        assertNull(model.unchosenProfile())
    }

    @Test
    fun `an unmatched Profile among several blocks Move until Review maps it`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.destinationProfiles = listOf(
            MoveDestinationProfile("work"),
            MoveDestinationProfile("research"),
        )
        environment.reads.chats = listOf(sourceChat("a", "default", "Alpha"))
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()

        assertEquals("default", model.unchosenProfile())
        assertEquals(MoveReviewCountsUi(), model.state.value.review!!.counts)

        model.move()
        runCurrent()

        assertEquals(MoveToHermesScreen.Review, model.state.value.screen)
        assertTrue(environment.runners.isEmpty())

        model.chooseProfile("default", "work")

        assertNull(model.unchosenProfile())
        assertEquals(mapOf("default" to MoveProfileDestination.Hermes("work")), model.state.value.mapping)
        assertEquals(MoveReviewCountsUi(notCopied = 1), model.state.value.review!!.counts)
    }

    @Test
    fun `a host with one Profile preselects it so Apply stays usable`() = runTest {
        // The device report (#562): the host holds only `personal`, the webui lists `default` and
        // `work`, and no Profile is marked default, so Review must still have somewhere to send them.
        val environment = TestMoveEnvironment(source)
        environment.destinationProfiles = listOf(MoveDestinationProfile("personal"))
        environment.reads.chats = listOf(
            sourceChat("a", "default", "Alpha"),
            sourceChat("b", "work", "Beta"),
        )
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()

        val review = model.state.value.review!!
        assertNull(review.hermesDefault)
        assertEquals(
            listOf(
                MoveProfileChoiceUi("default", 1, sameName = false),
                MoveProfileChoiceUi("work", 1, sameName = false),
            ),
            review.profiles,
        )
        assertEquals(
            mapOf(
                "default" to MoveProfileDestination.Hermes("personal"),
                "work" to MoveProfileDestination.Hermes("personal"),
            ),
            model.state.value.mapping,
        )
        assertNull(model.unchosenProfile())

        model.move()
        runCurrent()

        assertTrue(model.state.value.screen is MoveToHermesScreen.Finished)
        assertTrue(environment.runners.isNotEmpty())
    }

    @Test
    fun `a Profile kept on the webui is reported as kept and its chats are not written`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.destinationProfiles = listOf(MoveDestinationProfile("personal", isDefault = true))
        environment.reads.chats = listOf(
            sourceChat("a", "default", "Alpha", pinned = true),
            sourceChat("b", "work", "Beta", pinned = true),
            sourceChat("c", "work", "Gamma", pinned = true),
        )
        environment.reads.present = mapOf("a" to "Alpha", "c" to null)
        environment.reads.presentIn = mapOf("a" to "personal", "c" to "personal")
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()
        model.keepOnWebui("work")

        assertEquals(MoveProfileDestination.KeepOnWebui, model.state.value.mapping["work"])
        assertEquals(MoveProfileDestination.Hermes("personal"), model.state.value.mapping["default"])
        // `b` stays on the webui by choice; it is neither copied nor counted as not copied.
        assertEquals(MoveReviewCountsUi(present = 2), model.state.value.review!!.counts)
        assertNull(model.unchosenProfile())

        model.move()
        runCurrent()

        val report = (model.state.value.screen as MoveToHermesScreen.Finished).report
        assertEquals(listOf("b"), report.keptOnWebui)
        assertTrue(report.notCopied.isEmpty())
        // Only `a` (mapped to personal) is pinned; `c` sits in the kept Profile and is left alone.
        assertEquals(listOf("pinned:true"), environment.writes.calls)
    }

    @Test
    fun `a pinned chat Hermes already has is pinned by the move`() = runTest {
        // #562: the chat was on Hermes before this Move (no copy step), and its webui pin is the
        // user's explicit choice, so the move PATCHes pinned=true instead of leaving it unpinned.
        val environment = TestMoveEnvironment(source)
        environment.destinationProfiles = listOf(MoveDestinationProfile("personal"))
        environment.reads.chats = listOf(sourceChat("a", "default", "Alpha", pinned = true))
        environment.reads.present = mapOf("a" to "Alpha")
        environment.reads.presentIn = mapOf("a" to "personal")
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()

        assertEquals(MoveToHermesScreen.Review, model.state.value.screen)
        assertEquals(MoveReviewCountsUi(present = 1), model.state.value.review!!.counts)

        model.move()
        runCurrent()

        val report = (model.state.value.screen as MoveToHermesScreen.Finished).report
        assertEquals(1, report.changesApplied)
        assertEquals(listOf("pinned:true"), environment.writes.calls)
    }

    // MARK: Move, progress and report (iOS `move`, A3, A4)

    @Test
    fun `move shows progress then the report it journaled`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.reads.chats = listOf(sourceChat("a", "default", "Alpha"))
        // Hermes holds the chat with no title, so the pass plans one title write.
        environment.reads.present = mapOf("a" to null)
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()
        model.move()

        // iOS marks the pass running before its first request (A3).
        assertEquals(MoveToHermesScreen.Progress(null), model.state.value.screen)

        runCurrent()

        val screen = model.state.value.screen as MoveToHermesScreen.Finished
        assertEquals(1, screen.report.changesApplied)
        assertEquals(mapOf("a" to "Alpha"), screen.report.titles)
        assertEquals(listOf("title:Alpha"), environment.writes.calls)
        val events = environment.storage.lines.getValue(environment.key(destination).id)
        assertTrue(events.first() is MoveJournalEvent.Plans)
        assertTrue(events.last() is MoveJournalEvent.Finished)
    }

    // MARK: Resume, finish early and the saved report (iOS `resume`, `finishEarly`)

    @Test
    fun `resume continues a paused journal where it stopped`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.storage.reviews[environment.key(destination).id] = review(entry("a"))
        environment.reads.present = mapOf("a" to null)
        val model = startMove(environment)

        model.open()
        runCurrent()

        assertEquals(MoveToHermesScreen.Paused(MovePause.WorkLeft), model.state.value.screen)
        val snapshot = model.state.value.snapshot!!
        assertEquals(1, snapshot.total)
        assertEquals(0, snapshot.changesLeft)
        assertEquals(1, snapshot.unplanned)

        model.resume()
        runCurrent()

        val report = (model.state.value.screen as MoveToHermesScreen.Finished).report
        assertEquals(1, report.changesApplied)
        assertEquals(listOf("title:Alpha"), environment.writes.calls)
    }

    @Test
    fun `finish early reports what is left without sending anything`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.storage.reviews[environment.key(destination).id] = review(entry("a"))
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.finishEarly()
        runCurrent()

        val report = (model.state.value.screen as MoveToHermesScreen.Finished).report
        assertTrue(report.finishedEarly)
        assertTrue(environment.writes.calls.isEmpty())
        val events = environment.storage.lines.getValue(environment.key(destination).id)
        assertEquals(1, events.count { it is MoveJournalEvent.Finished })
    }

    @Test
    fun `a saved report opens as finished instead of a pause`() = runTest {
        val environment = TestMoveEnvironment(source)
        val saved = MoveToHermesReport(changesApplied = 2, titles = mapOf("a" to "Alpha"))
        environment.storage.reviews[environment.key(destination).id] = review(entry("a"))
        environment.storage.lines[environment.key(destination).id] = mutableListOf(MoveJournalEvent.Finished(saved))

        val model = startMove(environment)
        model.open()
        runCurrent()

        assertEquals(MoveToHermesScreen.Finished(saved), model.state.value.screen)
    }

    // MARK: Start over and pauses (iOS `copyMissingChatsAgain` replacement, 3A)

    @Test
    fun `start over discards a damaged journal and scans again`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.storage.damaged = true
        environment.reads.chats = listOf(sourceChat("a", "default", "Alpha"))
        val model = startMove(environment)

        model.open()
        runCurrent()

        assertEquals(MoveToHermesScreen.Paused(MovePause.Damaged), model.state.value.screen)
        assertEquals(destination, model.state.value.destination)

        model.startOver()
        runCurrent()

        assertEquals(MoveToHermesScreen.Review, model.state.value.screen)
        assertFalse(environment.storage.damaged)
        assertTrue(environment.storage.reviews.isEmpty())
    }

    @Test
    fun `an unreadable journal pauses without starting anything`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.storage.unreadable = true
        val model = startMove(environment)

        model.open()
        runCurrent()

        assertEquals(MoveToHermesScreen.Paused(MovePause.Unreadable), model.state.value.screen)
        assertTrue(environment.writes.calls.isEmpty())
    }

    // MARK: Refusals before a pass changes anything (iOS R4, `runPass`)

    @Test
    fun `a streaming chat refuses the pass and writes nothing`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.reads.chats = listOf(sourceChat("a", "default", "Alpha"))
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()

        environment.running = setOf("a")
        model.move()
        runCurrent()

        assertEquals(MoveToHermesScreen.Refused(MoveRefusal.Running(1)), model.state.value.screen)
        assertTrue(environment.writes.calls.isEmpty())
    }

    @Test
    fun `an unreadable source list refuses the pass rather than assuming nothing runs`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.reads.chats = listOf(sourceChat("a", "default", "Alpha"))
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()

        environment.running = null
        model.move()
        runCurrent()

        assertEquals(MoveToHermesScreen.Refused(MoveRefusal.SourceUnreadable), model.state.value.screen)
        assertTrue(environment.writes.calls.isEmpty())
    }

    // MARK: Failures (iOS `couldNotStart`)

    @Test
    fun `a move another runner holds cannot start`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.reads.chats = listOf(sourceChat("a", "default", "Alpha"))
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()

        val key = environment.key(destination)
        assertTrue(MoveJournalClaims.claim(key))
        model.move()
        runCurrent()

        assertEquals(
            MoveToHermesScreen.CouldNotStart(MoveStartFailure.ALREADY_STARTED),
            model.state.value.screen,
        )
        assertFalse(environment.storage.reviews.containsKey(key.id))
        MoveJournalClaims.release(key)
    }

    @Test
    fun `a journal that cannot be written stops the move before anything is sent`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.reads.chats = listOf(sourceChat("a", "default", "Alpha"))
        environment.storage.createFails = true
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()
        model.move()
        runCurrent()

        assertEquals(
            MoveToHermesScreen.CouldNotStart(MoveStartFailure.JOURNAL),
            model.state.value.screen,
        )
        assertTrue(environment.writes.calls.isEmpty())
    }

    // MARK: Closing and Done (iOS `close`, `done`)

    @Test
    fun `close stops a scan with nothing changed`() = runTest {
        val environment = TestMoveEnvironment(source)
        val model = startMove(environment)

        model.open()
        model.close()
        runCurrent()

        assertEquals(MoveToHermesScreen.Loading, model.state.value.screen)
        assertEquals(1, environment.releases)
    }

    @Test
    fun `close keeps a paused move's journal for resume`() = runTest {
        val environment = TestMoveEnvironment(source)
        val key = environment.key(destination)
        environment.storage.reviews[key.id] = review(entry("a"))
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.close()

        assertTrue(environment.storage.reviews.containsKey(key.id))
        assertEquals(1, environment.releases)
    }

    @Test
    fun `done deletes the finished journal and lets the screen go`() = runTest {
        val environment = TestMoveEnvironment(source)
        environment.reads.chats = listOf(sourceChat("a", "default", "Alpha"))
        environment.reads.present = mapOf("a" to null)
        val key = environment.key(destination)
        val model = startMove(environment)

        model.open()
        runCurrent()
        model.choose(destination)
        runCurrent()
        model.move()
        runCurrent()
        assertTrue(model.state.value.screen is MoveToHermesScreen.Finished)

        model.done()

        assertFalse(environment.storage.reviews.containsKey(key.id))
        assertFalse(environment.storage.lines.containsKey(key.id))
        assertEquals(1, environment.releases)
    }

    // MARK: Fixtures

    private fun TestScope.startMove(environment: TestMoveEnvironment) = MoveToHermesViewModel(
        source = source,
        destinations = listOf(source, destination, other),
        environment = environment,
        scopeOverride = backgroundScope,
    )

    private fun review(vararg entries: MoveToHermesScan.Entry) = MoveToHermesReview(
        firstMove = true,
        profiles = listOf(MoveToHermesProfileMapping("default", "default")),
        hermesProfiles = listOf("default"),
        entries = entries.toList(),
    )

    private fun entry(id: String) = MoveToHermesScan.Entry(
        chat = sourceChat(id, "default", "Alpha"),
        location = MoveToHermesLocation.Present("default"),
    )
}
