package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.model.HermesUpdateOutcome
import com.uzairansar.hermex.core.model.HermesUpdateReceipt
import com.uzairansar.hermex.core.model.HermesUpdateStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * iOS `HermesMobileTests/HermesUpdateMachineTests.swift`, ported case for case: an update of a
 * Hermes host from Settings (#211) as scripted sequences of what the host answers, in the
 * shapes the local host answered at the pin. Nothing here is new behaviour: every expectation
 * is the Swift machine's.
 */
class HermesUpdateMachineTest {
    /** The receipt an earlier update left on the host. */
    private val earlier = HermesUpdateReceipt(
        outcome = HermesUpdateOutcome.Success,
        startedAt = "2026-10-01T09:00:00+00:00",
        postVersion = "0.21.5",
    )
    private val pid = 4242

    private fun receipt(outcome: HermesUpdateOutcome, version: String? = "0.22.0") = HermesUpdateReceipt(
        outcome = outcome,
        startedAt = "2026-10-06T18:00:00+00:00",
        postVersion = version,
    )

    private fun running(lines: List<String> = emptyList()) = HermesUpdateMachine.Event.Status(
        HermesUpdateStatus(running = true, exitCode = null, pid = pid, lines = lines, receipt = earlier),
    )

    /**
     * After the dashboard restarted: it no longer tracks the process, and reports an exit code
     * from the log marker or a receipt, which can be an earlier run's.
     */
    private fun respawned(
        receipt: HermesUpdateReceipt?,
        exitCode: Int? = 0,
        lines: List<String> = emptyList(),
    ) = HermesUpdateMachine.Event.Status(
        HermesUpdateStatus(running = false, exitCode = exitCode, pid = null, lines = lines, receipt = receipt),
    )

    /** Feeds [steps] to [machine], and returns the state after each. */
    private fun play(
        machine: HermesUpdateMachine,
        vararg steps: Pair<Int, HermesUpdateMachine.Event>,
    ): List<HermesUpdateMachine.State> = steps.map { (seconds, event) ->
        machine.handle(event, seconds.seconds)
        machine.state
    }

    private fun newRun() = HermesUpdateMachine(baseline = earlier, pid = pid, at = 0.seconds)

    @Test
    fun aReceiptThatSaysSuccessIsDoneOnlyOnceHealthAnswersOnItsRelease() {
        val machine = newRun()

        val states = play(
            machine,
            3 to respawned(receipt(HermesUpdateOutcome.Success)),
            6 to HermesUpdateMachine.Event.Unreachable,
            9 to HermesUpdateMachine.Event.Health(version = "0.21.5"),
            12 to HermesUpdateMachine.Event.Health(version = "0.22.0"),
        )

        assertEquals(
            "The old release answering is not done",
            listOf(
                HermesUpdateMachine.State.Applying,
                HermesUpdateMachine.State.Recovering,
                HermesUpdateMachine.State.Applying,
                HermesUpdateMachine.State.Done(version = "0.22.0"),
            ),
            states,
        )
    }

    @Test
    fun aMissingStatusAfterTheRestartReadsTheReceipt() {
        val machine = newRun()

        val states = play(
            machine,
            3 to running(),
            6 to HermesUpdateMachine.Event.Unreachable,
            9 to HermesUpdateMachine.Event.StatusMissing,
            12 to HermesUpdateMachine.Event.Receipt(receipt = null),
            15 to HermesUpdateMachine.Event.Receipt(receipt = earlier),
            18 to HermesUpdateMachine.Event.Receipt(receipt = receipt(HermesUpdateOutcome.Success)),
        )

        assertEquals(
            listOf(
                HermesUpdateMachine.State.Applying,
                HermesUpdateMachine.State.Recovering,
                HermesUpdateMachine.State.Applying,
                HermesUpdateMachine.State.Applying,
                HermesUpdateMachine.State.Applying,
                HermesUpdateMachine.State.Applying,
            ),
            states,
        )
        assertEquals(HermesUpdateMachine.Read.Health, machine.nextRead)
        machine.handle(HermesUpdateMachine.Event.Health(version = "0.22.0"), 21.seconds)
        assertEquals(HermesUpdateMachine.State.Done(version = "0.22.0"), machine.state)
    }

    @Test
    fun aNullExitCodeOrAnEarlierRunsReceiptKeepsWaitingForThisRunsReceipt() {
        val machine = newRun()

        val states = play(
            machine,
            3 to respawned(receipt = null, exitCode = null),
            // Exit 0 inferred from the earlier run's receipt after the restart: not this run's.
            6 to respawned(receipt = earlier, exitCode = 0),
            9 to respawned(receipt = receipt(HermesUpdateOutcome.Success)),
        )

        assertEquals(List(3) { HermesUpdateMachine.State.Applying }, states)
        assertEquals("Only this run's receipt ends the wait", HermesUpdateMachine.Read.Health, machine.nextRead)
    }

    @Test
    fun aPartialOrFailedReceiptEndsOnTheHostsOwnWords() {
        val partialLines = listOf(
            "→ Pulled 12 commits",
            "⚠ Update partially complete — Node.js dependencies for web did not refresh.",
            "  Code and Python deps are updated, but the dashboard/TUI may",
            "=== hermes-update completed 0f ===",
        )
        val partial = newRun()
        partial.handle(
            respawned(receipt = receipt(HermesUpdateOutcome.Partial), exitCode = 1, lines = partialLines),
            3.seconds,
        )
        assertEquals(
            HermesUpdateMachine.State.Partial(
                summary = "Update partially complete — Node.js dependencies for web did not refresh.",
            ),
            partial.state,
        )

        val failedLines = listOf(
            "→ Fetching updates…",
            "✗ Merge conflict between local commits and upstream — update stopped, nothing was changed.",
        )
        val failed = newRun()
        failed.handle(
            HermesUpdateMachine.Event.Status(
                HermesUpdateStatus(
                    running = false,
                    exitCode = 1,
                    pid = pid,
                    lines = failedLines,
                    receipt = receipt(HermesUpdateOutcome.Failed),
                ),
            ),
            3.seconds,
        )
        assertEquals(
            HermesUpdateMachine.State.Failed(
                summary = "Merge conflict between local commits and upstream — update stopped, nothing was changed.",
            ),
            failed.state,
        )

        val refused = newRun()
        refused.handle(
            respawned(
                receipt = receipt(HermesUpdateOutcome.Refused),
                exitCode = null,
                lines = listOf("Hermes is managed by Termux APT."),
            ),
            3.seconds,
        )
        assertEquals(
            "A run the update refused is a failure",
            HermesUpdateMachine.State.Failed(summary = "Hermes is managed by Termux APT."),
            refused.state,
        )

        val unexplained = newRun()
        unexplained.handle(
            HermesUpdateMachine.Event.Receipt(receipt = receipt(HermesUpdateOutcome.Failed)),
            3.seconds,
        )
        assertEquals(HermesUpdateMachine.State.Failed(summary = null), unexplained.state)
    }

    @Test
    fun anExitCodeCountsOnlyWhileTheDashboardStillTracksTheProcess() {
        val failed = newRun()
        failed.handle(
            HermesUpdateMachine.Event.Status(
                HermesUpdateStatus(
                    running = false,
                    exitCode = 75,
                    pid = pid,
                    lines = listOf("Another hermes update is running (pid 9)."),
                    receipt = earlier,
                ),
            ),
            3.seconds,
        )
        assertEquals(
            HermesUpdateMachine.State.Failed(summary = "Another hermes update is running (pid 9)."),
            failed.state,
        )

        val nothingToDo = newRun()
        nothingToDo.handle(
            HermesUpdateMachine.Event.Status(
                HermesUpdateStatus(running = false, exitCode = 0, pid = pid, lines = emptyList(), receipt = earlier),
            ),
            3.seconds,
        )
        assertEquals("Exit 0 without a receipt waits on any release", HermesUpdateMachine.Read.Health, nothingToDo.nextRead)
        nothingToDo.handle(HermesUpdateMachine.Event.Health(version = "0.21.5"), 6.seconds)
        assertEquals(HermesUpdateMachine.State.Done(version = "0.21.5"), nothingToDo.state)
    }

    @Test
    fun aDashboardSilentForTwoMinutesNeedsARestartOnTheHost() {
        val machine = newRun()

        val states = play(
            machine,
            3 to running(),
            6 to HermesUpdateMachine.Event.Unreachable,
            60 to HermesUpdateMachine.Event.Unreachable,
            110 to HermesUpdateMachine.Event.Unreachable,
            122 to HermesUpdateMachine.Event.Unreachable,
            123 to HermesUpdateMachine.Event.Unreachable,
        )

        assertEquals(
            "Two minutes from the last answer",
            listOf(
                HermesUpdateMachine.State.Applying,
                HermesUpdateMachine.State.Recovering,
                HermesUpdateMachine.State.Recovering,
                HermesUpdateMachine.State.Recovering,
                HermesUpdateMachine.State.Recovering,
                HermesUpdateMachine.State.NeedsDashboardRestart(running = null),
            ),
            states,
        )
        assertNull(machine.nextRead)
    }

    @Test
    fun aDashboardBackOnAnotherReleaseForTwoMinutesNeedsARestartOnTheHost() {
        val machine = newRun()

        val states = play(
            machine,
            3 to respawned(receipt(HermesUpdateOutcome.Success)),
            6 to HermesUpdateMachine.Event.Health(version = "0.21.5"),
            60 to HermesUpdateMachine.Event.Health(version = "0.21.5"),
            110 to HermesUpdateMachine.Event.Health(version = "0.21.5"),
            122 to HermesUpdateMachine.Event.Health(version = "0.21.5"),
            123 to HermesUpdateMachine.Event.Health(version = "0.21.5"),
        )

        assertEquals(
            List(5) { HermesUpdateMachine.State.Applying } +
                HermesUpdateMachine.State.NeedsDashboardRestart(running = "0.21.5"),
            states,
        )
    }

    @Test
    fun timeTheAppWasNotWatchingCountsAsOneRead() {
        // Locked for 12 minutes while the update finished: the first read decides.
        val locked = newRun()
        val states = play(
            locked,
            3 to running(),
            723 to respawned(receipt(HermesUpdateOutcome.Success)),
            726 to HermesUpdateMachine.Event.Health(version = "0.22.0"),
        )
        assertEquals(
            "Not still running at the ceiling",
            listOf(
                HermesUpdateMachine.State.Applying,
                HermesUpdateMachine.State.Applying,
                HermesUpdateMachine.State.Done(version = "0.22.0"),
            ),
            states,
        )

        // A read in flight when the app was suspended fails on resume: one read, not 2 minutes' silence.
        val suspended = newRun()
        val silent = play(
            suspended,
            3 to running(),
            303 to HermesUpdateMachine.Event.Unreachable,
            306 to running(),
        )
        assertEquals(
            listOf(
                HermesUpdateMachine.State.Applying,
                HermesUpdateMachine.State.Recovering,
                HermesUpdateMachine.State.Applying,
            ),
            silent,
        )

        // The same holds for a dashboard on the old release, waited on across a gap.
        val away = newRun()
        val back = play(
            away,
            3 to respawned(receipt(HermesUpdateOutcome.Success)),
            6 to HermesUpdateMachine.Event.Health(version = "0.21.5"),
            400 to HermesUpdateMachine.Event.Health(version = "0.21.5"),
        )
        assertEquals(List(3) { HermesUpdateMachine.State.Applying }, back)
    }

    @Test
    fun checkAgainOnASilentDashboardReadsOnceAndAnAnswerWatchesAgain() {
        val machine = newRun()
        play(
            machine,
            3 to running(),
            6 to HermesUpdateMachine.Event.Unreachable,
            60 to HermesUpdateMachine.Event.Unreachable,
            110 to HermesUpdateMachine.Event.Unreachable,
            125 to HermesUpdateMachine.Event.Unreachable,
        )
        assertEquals(HermesUpdateMachine.State.NeedsDashboardRestart(running = null), machine.state)

        machine.checkAgain()
        assertEquals(HermesUpdateMachine.Read.Status, machine.nextRead)
        machine.handle(HermesUpdateMachine.Event.Unreachable, 203.seconds)
        assertEquals(
            "Still silent: the card stands",
            HermesUpdateMachine.State.NeedsDashboardRestart(running = null),
            machine.state,
        )
        assertNull(machine.nextRead)

        machine.checkAgain()
        val states = play(
            machine,
            400 to respawned(receipt(HermesUpdateOutcome.Success)),
            403 to HermesUpdateMachine.Event.Health(version = "0.22.0"),
        )
        assertEquals(
            "Restarted on the host, then checked again",
            listOf(
                HermesUpdateMachine.State.Applying,
                HermesUpdateMachine.State.Done(version = "0.22.0"),
            ),
            states,
        )
    }

    @Test
    fun theCeilingStopsOnWhatTheHostLastSaid() {
        val answering = newRun()
        val states = play(answering, *(30..600 step 30).map { it to running() }.toTypedArray())
        assertEquals(HermesUpdateMachine.State.StillRunning, states.last())
        assertEquals(List(19) { HermesUpdateMachine.State.Applying }, states.dropLast(1))

        answering.checkAgain()
        answering.handle(running(), 603.seconds)
        assertEquals("Check again watches a running update again", HermesUpdateMachine.State.Applying, answering.state)

        val silent = newRun()
        silent.handle(HermesUpdateMachine.Event.Unreachable, 3.seconds)
        silent.expire()
        assertEquals(HermesUpdateMachine.State.NeedsDashboardRestart(running = null), silent.state)
    }

    @Test
    fun aRunThatFinishesAtTheCeilingStillWaitsForItsRelease() {
        val machine = newRun()
        play(machine, *(30..570 step 30).map { it to running() }.toTypedArray())

        machine.handle(respawned(receipt(HermesUpdateOutcome.Success)), 600.seconds)
        assertEquals(HermesUpdateMachine.State.Applying, machine.state)
        assertEquals(HermesUpdateMachine.Read.Health, machine.nextRead)
        machine.handle(HermesUpdateMachine.Event.Health(version = "0.22.0"), 603.seconds)
        assertEquals(HermesUpdateMachine.State.Done(version = "0.22.0"), machine.state)
    }

    @Test
    fun healthWithNoReleaseIsDoneOnTheReceiptsPostVersion() {
        val machine = newRun()

        machine.handle(respawned(receipt(HermesUpdateOutcome.Success)), 3.seconds)
        machine.handle(HermesUpdateMachine.Event.Health(version = null), 6.seconds)

        assertEquals(HermesUpdateMachine.State.Done(version = "0.22.0"), machine.state)
    }

    @Test
    fun theSummarySkipsTheLogBannerAndKeepsTheHostsOwnWords() {
        assertEquals(
            "warned",
            HermesUpdateMachine.summaryOf(
                listOf(
                    "=== hermes update ===",
                    "→ pulled",
                    "✗ warned",
                    "=== hermes-update completed 0f ===",
                ),
            ),
        )
        assertEquals(
            "its last line",
            HermesUpdateMachine.summaryOf(listOf("→ pulled", "  its last line  ")),
        )
        assertNull(HermesUpdateMachine.summaryOf(listOf("=== only a banner ===", "   ")))
        assertNull(HermesUpdateMachine.summaryOf(emptyList()))
    }
}
