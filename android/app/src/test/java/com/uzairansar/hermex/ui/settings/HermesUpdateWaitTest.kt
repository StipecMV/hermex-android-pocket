package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.model.HermesUpdateCheck
import com.uzairansar.hermex.core.model.HermesUpdateOffer
import com.uzairansar.hermex.core.model.HermesUpdateOutcome
import com.uzairansar.hermex.core.model.HermesUpdateReceipt
import com.uzairansar.hermex.core.model.HermesUpdateStatus
import com.uzairansar.hermex.core.model.HermesUpdateWait
import com.uzairansar.hermex.core.model.HermesUpdateWork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** Waiting, cancelling and cancelled updates (#1910, iOS `HermesUpdateMachineTests` / callout). */
class HermesUpdateWaitTest {
    private val earlier = HermesUpdateReceipt(
        outcome = HermesUpdateOutcome.Success,
        startedAt = "2026-10-01T09:00:00+00:00",
        postVersion = "0.21.5",
    )
    private val wait = HermesUpdateWait(
        actionID = "0123456789abcdef0123456789abcdef",
        isWaiting = true,
        secondsLeft = 238,
        canCancel = true,
    )
    private val work = HermesUpdateWork(
        kind = "chat",
        title = "Release notes draft",
        sessionID = "20261208_101500_abc123",
        profile = "default",
        currentTool = null,
        elapsedSeconds = 312,
        waitsForUser = true,
    )

    private fun newRun() = HermesUpdateMachine(baseline = earlier, pid = 4242, at = 0.seconds)

    private fun status(wait: HermesUpdateWait?) = HermesUpdateMachine.Event.Status(
        HermesUpdateStatus(
            running = true,
            exitCode = null,
            pid = 4242,
            lines = emptyList(),
            receipt = earlier,
            wait = wait,
        ),
    )

    private fun calloutFor(machine: HermesUpdateMachine, state: HermesUpdateUiState = HermesUpdateUiState(run = HermesUpdateRun.Following(machine))) =
        hermesUpdateCallout(state, version = null, checkedAtTime = { "09:41" })

    @Test
    fun awaitingStatusShowsWaitingThenCancelGoesThroughCancellingToCancelled() {
        val machine = newRun()
        machine.handle(status(wait.copy(work = listOf(work))), 3.seconds)
        assertEquals(HermesUpdateMachine.State.Waiting(wait.copy(work = listOf(work))), machine.state)
        assertEquals("0123456789abcdef0123456789abcdef", machine.actionID)
        assertEquals(HermesUpdateMachine.Read.Status, machine.nextRead)
        assertFalse(machine.isSettled)

        // A missed read keeps the wait instead of turning it into "recovering".
        machine.handle(HermesUpdateMachine.Event.Unreachable, 6.seconds)
        assertEquals(HermesUpdateMachine.State.Waiting(wait.copy(work = listOf(work))), machine.state)

        machine.cancelRequested()
        assertEquals(HermesUpdateMachine.State.Cancelling, machine.state)

        val cancelling = wait.copy(isWaiting = false, isCancelling = true, canCancel = false, work = listOf(work))
        machine.handle(status(cancelling), 9.seconds)
        assertEquals(HermesUpdateMachine.State.Cancelling, machine.state)

        val cancelled = wait.copy(isWaiting = false, isCancelled = true, canCancel = false)
        machine.handle(status(cancelled), 12.seconds)
        assertEquals(HermesUpdateMachine.State.Cancelled, machine.state)
        assertTrue(machine.isSettled)
        assertNull(machine.nextRead)
    }

    @Test
    fun eachWaitingAnswerRestartsTheCeiling() {
        val machine = newRun()
        machine.handle(status(wait), 3.seconds)
        machine.handle(status(wait), 603.seconds)
        assertEquals(HermesUpdateMachine.State.Waiting(wait), machine.state)
    }

    @Test
    fun theWaitingCardShowsTheMinutesLeftAndOpensTheWorkSheet() {
        val machine = newRun()
        machine.handle(status(wait.copy(work = listOf(work))), 3.seconds)
        val callout = calloutFor(
            machine,
            HermesUpdateUiState(
                run = HermesUpdateRun.Following(machine),
                waitsForWork = true,
            ),
        )
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Hourglass,
                tint = HermesUpdateCardTint.Warning,
                title = HermesUpdateText("Waiting for running work"),
                message = HermesUpdateText("Updates when it finishes, or in about %@.", listOf("4 min")),
                action = HermesUpdateCardAction.ShowWork,
            ),
            callout.card,
        )
        assertEquals(HermesUpdateText(""), hermesUpdateActionLabel(HermesUpdateCardAction.ShowWork, HermesUpdateUiState()))
        assertTrue(callout.waitsForWork)
    }

    @Test
    fun aWaitRefusalIsANoticeAndCancelledOffersUpdateAgain() {
        val machine = newRun()
        machine.handle(status(wait.copy(work = listOf(work))), 3.seconds)
        val refused = calloutFor(
            machine,
            HermesUpdateUiState(
                run = HermesUpdateRun.Following(machine),
                waitFailure = HermesUpdateText("Couldn’t cancel: the update has already started changing files."),
            ),
        )
        assertEquals(
            "Couldn’t cancel: the update has already started changing files.",
            refused.card?.notice?.englishText(),
        )

        val cancelled = newRun()
        cancelled.handle(
            status(wait.copy(isWaiting = false, isCancelled = true, canCancel = false)),
            3.seconds,
        )
        val check = HermesUpdateCheck(
            installMethod = "git",
            currentVersion = "0.21.5",
            behind = 3,
            updateAvailable = true,
            canApply = true,
            updateCommand = null,
            message = null,
            offer = HermesUpdateOffer.Update,
        )
        val card = calloutFor(
            cancelled,
            HermesUpdateUiState(
                check = HermesUpdateCheckState.Answered(check, 1_760_000_000_000),
                run = HermesUpdateRun.Following(cancelled),
            ),
        ).card
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Xmark,
                tint = HermesUpdateCardTint.Secondary,
                title = HermesUpdateText("Update cancelled"),
                message = HermesUpdateText("%lld commits behind.", listOf(3)),
                action = HermesUpdateCardAction.Update,
            ),
            card,
        )
    }

    @Test
    fun workRowsNameTheirKindActivityAndElapsedMinutesAndLinkOnlyWaitingChats() {
        val titled = hermesUpdateWorkText(work)
        assertEquals("Release notes draft", titled.title.englishText())
        assertEquals(
            listOf("Chat", "Waiting for your answer", "5 min"),
            titled.detail.map { it.englishText() },
        )
        assertEquals(
            "hermes-agent://session?id=20261208_101500_abc123",
            hermesUpdateWorkLink(work),
        )

        val untitled = hermesUpdateWorkText(
            work.copy(title = null, waitsForUser = false, currentTool = "pytest", elapsedSeconds = 30),
        )
        assertEquals("Chat", untitled.title.englishText())
        assertEquals(listOf("pytest"), untitled.detail.map { it.englishText() })
        assertNull(hermesUpdateWorkLink(work.copy(waitsForUser = false)))
        assertNull(hermesUpdateWorkLink(work.copy(sessionID = null)))
        assertEquals("1 hr 5 min", hermesUpdateDuration(3900))
    }
}
