package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.model.HermesUpdateCheck
import com.uzairansar.hermex.core.model.HermesUpdateOffer
import com.uzairansar.hermex.core.model.HermesUpdateOutcome
import com.uzairansar.hermex.core.model.HermesUpdateReceipt
import com.uzairansar.hermex.core.model.HermesUpdateStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * The card every machine and check state maps to, against iOS
 * `Features/Settings/HermesUpdateCallout.swift` `card`: same symbol, tint, title, message,
 * command and action for the same state. No state is fabricated: each machine is driven into
 * its state through [HermesUpdateMachine.handle], the way the host drives it.
 */
class HermesUpdateCalloutTest {
    private val earlier = HermesUpdateReceipt(
        outcome = HermesUpdateOutcome.Success,
        startedAt = "2026-10-01T09:00:00+00:00",
        postVersion = "0.21.5",
    )
    private val pid = 4242
    private val checkedAt: (Long) -> String = { "09:41" }

    private fun receipt(outcome: HermesUpdateOutcome, version: String? = "0.22.0") = HermesUpdateReceipt(
        outcome = outcome,
        startedAt = "2026-10-06T18:00:00+00:00",
        postVersion = version,
    )

    private fun check(
        offer: HermesUpdateOffer = HermesUpdateOffer.Nothing,
        behind: Int? = null,
        updateAvailable: Boolean = false,
        canApply: Boolean = true,
        currentVersion: String? = "0.21.5",
        message: String? = null,
        updateCommand: String? = null,
        installMethod: String? = "git",
    ) = HermesUpdateCheck(
        installMethod = installMethod,
        currentVersion = currentVersion,
        behind = behind,
        updateAvailable = updateAvailable,
        canApply = canApply,
        updateCommand = updateCommand,
        message = message,
        offer = offer,
    )

    private fun answered(check: HermesUpdateCheck) = HermesUpdateCheckState.Answered(check, 1_760_000_000_000)

    private fun newRun() = HermesUpdateMachine(baseline = earlier, pid = pid, at = 0.seconds)

    private fun status(
        running: Boolean,
        exitCode: Int?,
        pid: Int?,
        lines: List<String> = emptyList(),
        receipt: HermesUpdateReceipt?,
    ) = HermesUpdateMachine.Event.Status(
        HermesUpdateStatus(running = running, exitCode = exitCode, pid = pid, lines = lines, receipt = receipt),
    )

    private fun applying() = newRun()

    private fun recovering() = newRun().also {
        it.handle(HermesUpdateMachine.Event.Unreachable, 3.seconds)
    }

    private fun done(installed: String?, postVersion: String? = installed) = newRun().also { machine ->
        machine.handle(
            status(running = false, exitCode = 0, pid = null, receipt = receipt(HermesUpdateOutcome.Success, postVersion)),
            3.seconds,
        )
        machine.handle(HermesUpdateMachine.Event.Health(version = installed), 6.seconds)
    }

    private fun partial(lines: List<String>) = newRun().also { machine ->
        machine.handle(
            status(running = false, exitCode = 1, pid = null, lines = lines, receipt = receipt(HermesUpdateOutcome.Partial)),
            3.seconds,
        )
    }

    private fun failed(lines: List<String>) = newRun().also { machine ->
        machine.handle(
            status(running = false, exitCode = 1, pid = null, lines = lines, receipt = receipt(HermesUpdateOutcome.Failed)),
            3.seconds,
        )
    }

    private fun needsRestart(runningVersion: String?) = newRun().also { machine ->
        machine.handle(status(running = false, exitCode = 0, pid = null, receipt = receipt(HermesUpdateOutcome.Success)), 3.seconds)
        for (second in 6..123 step 3) {
            machine.handle(
                if (runningVersion != null) {
                    HermesUpdateMachine.Event.Health(version = runningVersion)
                } else {
                    HermesUpdateMachine.Event.Unreachable
                },
                second.seconds,
            )
        }
    }

    private fun stillRunning() = newRun().also { machine ->
        for (second in 3..600 step 3) {
            machine.handle(
                status(running = true, exitCode = null, pid = pid, receipt = earlier),
                second.seconds,
            )
        }
    }

    private fun following(machine: HermesUpdateMachine) = HermesUpdateUiState(run = HermesUpdateRun.Following(machine))

    private fun card(state: HermesUpdateUiState, version: String? = null) =
        hermesUpdateCallout(state, version, checkedAt).card

    private fun cardOf(machine: HermesUpdateMachine, version: String? = null) = card(following(machine), version)

    // Nothing until the host's check answers (iOS `checkCard`: `case nil: return nil`).

    @Test
    fun noCardUntilTheHostsCheckAnswers() {
        assertNull(card(HermesUpdateUiState()))
    }

    @Test
    fun checkFailureShowsTheRefusalsStatusInAWarningCard() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Warning,
                tint = HermesUpdateCardTint.Warning,
                title = HermesUpdateText("Couldn't check for updates"),
                message = HermesUpdateText(
                    "This Hermes host refused the step (HTTP %lld). Check the host’s logs, then try again.",
                    listOf(500),
                ),
                action = HermesUpdateCardAction.LookAgain,
            ),
            card(HermesUpdateUiState(check = HermesUpdateCheckState.Failed(HermesUpdateFailure.Refused(500)))),
        )
    }

    @Test
    fun checkFailureShowsTheConnectionsOwnWords() {
        assertEquals(
            "The tunnel closed the connection.",
            card(HermesUpdateUiState(check = HermesUpdateCheckState.Failed(HermesUpdateFailure.Detail("The tunnel closed the connection."))))
                ?.message
                ?.englishText(),
        )
    }

    @Test
    fun heldCheckShowsTheNewerCard() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Check,
                tint = HermesUpdateCardTint.Secondary,
                title = HermesUpdateText("Newer than the latest release"),
                message = HermesUpdateText("0.23.0 is ahead of 0.22.1."),
                action = HermesUpdateCardAction.Check,
            ),
            card(
                HermesUpdateUiState(
                    check = answered(
                        check(offer = HermesUpdateOffer.Held, updateAvailable = true, message = "0.23.0 is ahead of 0.22.1."),
                    ),
                ),
            ),
        )
    }

    @Test
    fun moveBackThatCanApplyOffersMoveBack() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.TurnBack,
                tint = HermesUpdateCardTint.Secondary,
                title = HermesUpdateText("Newer than the latest release"),
                message = HermesUpdateText("0.21.0 is the only release."),
                action = HermesUpdateCardAction.MoveBack,
            ),
            card(
                HermesUpdateUiState(
                    check = answered(
                        check(
                            offer = HermesUpdateOffer.MoveBack,
                            canApply = true,
                            message = "0.21.0 is the only release.",
                            updateCommand = "hermes update --rollback",
                        ),
                    ),
                ),
            ),
        )
    }

    @Test
    fun moveBackTheHostMustRunShowsTheCommandAndNoAction() {
        val card = card(
            HermesUpdateUiState(
                check = answered(
                    check(
                        offer = HermesUpdateOffer.MoveBack,
                        canApply = false,
                        message = "0.21.0 is the only release.",
                        updateCommand = "hermes update --rollback",
                    ),
                ),
            ),
        )

        assertNull(card?.action)
        assertEquals("hermes update --rollback", card?.command)
        assertEquals(HermesUpdateCardIcon.TurnBack, card?.icon)
    }

    @Test
    fun updateAvailableOffersUpdateWithTheCommitCount() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.ArrowUp,
                tint = HermesUpdateCardTint.Accent,
                title = HermesUpdateText("Update available"),
                message = HermesUpdateText("%lld commits behind.", listOf(3)),
                action = HermesUpdateCardAction.Update,
            ),
            card(
                HermesUpdateUiState(
                    check = answered(
                        check(offer = HermesUpdateOffer.Update, behind = 3, updateAvailable = true),
                    ),
                ),
            ),
        )
    }

    @Test
    fun updateAvailableWithoutACountSaysANewerHermesIsAvailable() {
        assertEquals(
            "A newer Hermes is available.",
            card(
                HermesUpdateUiState(
                    check = answered(check(offer = HermesUpdateOffer.Update, behind = -1, updateAvailable = true)),
                ),
            )?.message?.englishText(),
        )
    }

    @Test
    fun updateAvailableTheHostOwnsShowsTheCommandWithTheCount() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.ArrowUp,
                tint = HermesUpdateCardTint.Accent,
                title = HermesUpdateText("Update available"),
                message = HermesUpdateText("%lld commits behind.", listOf(2)) +
                    HermesUpdateText("This install updates on your host, not from Hermex. Run:"),
                command = "hermes update",
            ),
            card(
                HermesUpdateUiState(
                    check = answered(
                        check(
                            offer = HermesUpdateOffer.Update,
                            behind = 2,
                            updateAvailable = true,
                            canApply = false,
                            updateCommand = "hermes update",
                        ),
                    ),
                ),
            ),
        )
    }

    @Test
    fun managedRuntimeHostHasNoCommandToCopy() {
        val card = card(
            HermesUpdateUiState(
                check = answered(
                    check(
                        offer = HermesUpdateOffer.Update,
                        behind = 2,
                        updateAvailable = true,
                        canApply = false,
                        updateCommand = "This container updates with your orchestrator.",
                        installMethod = HermesUpdateCheck.MANAGED_RUNTIME,
                    ),
                ),
            ),
        )

        assertNull(card?.command)
        assertNull(card?.action)
    }

    @Test
    fun upToDateShowsTheSavedVersionAndTheCheckTime() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Check,
                tint = HermesUpdateCardTint.Success,
                title = HermesUpdateText("Up to date"),
                message = HermesUpdateText("Hermes %@ is current. Checked today at %@.", listOf("0.21.6", "09:41")),
                action = HermesUpdateCardAction.Check,
            ),
            card(
                HermesUpdateUiState(check = answered(check(behind = 0))),
                version = "0.21.6",
            ),
        )
    }

    @Test
    fun upToDateFallsBackToTheHostsCurrentVersion() {
        assertEquals(
            "Hermes 0.21.5 is current. Checked today at 09:41.",
            card(HermesUpdateUiState(check = answered(check(behind = 0))))?.message?.englishText(),
        )
    }

    @Test
    fun anInstallTheDashboardCannotUpdateShowsHowItUpdates() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.ArrowUp,
                tint = HermesUpdateCardTint.Secondary,
                title = HermesUpdateText("Update Hermes on your host"),
                message = HermesUpdateText("Hermes is managed by Docker."),
                command = "docker pull nousresearch/hermes",
                action = HermesUpdateCardAction.Check,
            ),
            card(
                HermesUpdateUiState(
                    check = answered(
                        check(
                            behind = -1,
                            updateAvailable = false,
                            canApply = false,
                            message = "Hermes is managed by Docker.",
                            updateCommand = "docker pull nousresearch/hermes",
                        ),
                    ),
                ),
            ),
        )
    }

    @Test
    fun aCheckThatCouldNotRunSaysWhy() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Warning,
                tint = HermesUpdateCardTint.Warning,
                title = HermesUpdateText("Couldn't check for updates"),
                message = HermesUpdateText("The release feed timed out."),
                action = HermesUpdateCardAction.LookAgain,
            ),
            card(
                HermesUpdateUiState(
                    check = answered(check(behind = null, updateAvailable = false, message = "The release feed timed out.")),
                ),
            ),
        )
    }

    @Test
    fun startingShowsUpdatingWithTheCommitCountFromTheCheck() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Progress,
                tint = HermesUpdateCardTint.Secondary,
                title = HermesUpdateText("Updating…"),
                message = HermesUpdateText("Hermes is installing %lld commits on your host.", listOf(4)),
            ),
            card(
                HermesUpdateUiState(
                    check = answered(check(behind = 4, updateAvailable = true)),
                    run = HermesUpdateRun.Starting,
                ),
            ),
        )
    }

    @Test
    fun startingWithoutACountShowsTheGenericInstallingMessage() {
        assertEquals(
            "Hermes is installing the update on your host.",
            card(HermesUpdateUiState(run = HermesUpdateRun.Starting))?.message?.englishText(),
        )
    }

    @Test
    fun refusedRunShowsUpdateAvailableWithTheHostsCommand() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.ArrowUp,
                tint = HermesUpdateCardTint.Accent,
                title = HermesUpdateText("Update available"),
                message = HermesUpdateText("This install updates outside Hermex."),
                command = "hermes update",
            ),
            card(HermesUpdateUiState(run = HermesUpdateRun.Refused("This install updates outside Hermex.", "hermes update"))),
        )
    }

    @Test
    fun couldNotStartShowsUpdateFailedWithRetry() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Warning,
                tint = HermesUpdateCardTint.Danger,
                title = HermesUpdateText("Update failed"),
                message = HermesUpdateText(
                    "This Hermes host refused the step (HTTP %lld). Check the host’s logs, then try again.",
                    listOf(500),
                ),
                action = HermesUpdateCardAction.Retry,
            ),
            card(HermesUpdateUiState(run = HermesUpdateRun.CouldNotStart(HermesUpdateFailure.Refused(500)))),
        )
    }

    @Test
    fun couldNotStartWithoutAConnectionAsksToConnectFirst() {
        assertEquals(
            "Connect to this Hermes host first.",
            card(HermesUpdateUiState(run = HermesUpdateRun.CouldNotStart(HermesUpdateFailure.NotConnected)))
                ?.message
                ?.englishText(),
        )
    }

    @Test
    fun applyingShowsUpdating() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Progress,
                tint = HermesUpdateCardTint.Secondary,
                title = HermesUpdateText("Updating…"),
                message = HermesUpdateText("Hermes is installing the update on your host."),
            ),
            cardOf(applying()),
        )
    }

    @Test
    fun recoveringShowsRestartingHermes() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Progress,
                tint = HermesUpdateCardTint.Secondary,
                title = HermesUpdateText("Restarting Hermes…"),
                message = HermesUpdateText("Waiting for Hermes to come back"),
            ),
            cardOf(recovering()),
        )
    }

    @Test
    fun doneShowsTheInstalledRelease() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Check,
                tint = HermesUpdateCardTint.Success,
                title = HermesUpdateText("Updated to %@", listOf("0.22.0")),
                message = HermesUpdateText("Hermes is back and Hermex reconnected."),
            ),
            cardOf(done(installed = "0.22.0")),
        )
    }

    @Test
    fun doneWithoutAReleaseUsesTheSavedVersion() {
        assertEquals(
            "Updated to 0.23.0",
            cardOf(done(installed = null), version = "0.23.0")?.title?.englishText(),
        )
    }

    @Test
    fun partialShowsPartlyUpdatedWithTheHostsWords() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Warning,
                tint = HermesUpdateCardTint.Warning,
                title = HermesUpdateText("Partly updated"),
                message = HermesUpdateText("Node.js dependencies did not refresh."),
                action = HermesUpdateCardAction.LookAgain,
            ),
            cardOf(partial(listOf("⚠ Node.js dependencies did not refresh."))),
        )
    }

    @Test
    fun partialWithoutWordsSaysTheLogHasDetails() {
        assertEquals(
            "Hermes didn’t say what went wrong. Its update log on the host has the details.",
            cardOf(partial(emptyList()))?.message?.englishText(),
        )
    }

    @Test
    fun failedShowsUpdateFailedWithTheHostsWords() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Warning,
                tint = HermesUpdateCardTint.Danger,
                title = HermesUpdateText("Update failed"),
                message = HermesUpdateText("Merge conflict — update stopped."),
                action = HermesUpdateCardAction.Retry,
            ),
            cardOf(failed(listOf("✗ Merge conflict — update stopped."))),
        )
    }

    @Test
    fun needsDashboardRestartOnAnotherReleaseNamesItAndTheCommand() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Warning,
                tint = HermesUpdateCardTint.Danger,
                title = HermesUpdateText("Restart the dashboard on the host"),
                message = HermesUpdateText(
                    "The update finished, but Hermes still runs %@. Run this on your host, then check again.",
                    listOf("0.21.5"),
                ),
                command = "hermes dashboard",
                action = HermesUpdateCardAction.CheckAgain,
            ),
            cardOf(needsRestart(runningVersion = "0.21.5")),
        )
    }

    @Test
    fun needsDashboardRestartWhenSilentSaysTwoMinutes() {
        assertEquals(
            "The update finished, but Hermes hasn’t answered for 2 minutes. Run this on your host, then check again.",
            cardOf(needsRestart(runningVersion = null))?.message?.englishText(),
        )
    }

    @Test
    fun stillRunningSaysTenMinutesAndOffersCheckAgain() {
        assertEquals(
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Progress,
                tint = HermesUpdateCardTint.Secondary,
                title = HermesUpdateText("Updating…"),
                message = HermesUpdateText("Hermes is still updating after 10 minutes. Check again later."),
                action = HermesUpdateCardAction.CheckAgain,
            ),
            cardOf(stillRunning()),
        )
    }

    @Test
    fun movesBackFollowsTheHostsOffer() {
        assertTrue(movesBack(HermesUpdateUiState(check = answered(check(offer = HermesUpdateOffer.MoveBack)))))
        assertFalse(movesBack(HermesUpdateUiState(check = answered(check(offer = HermesUpdateOffer.Update)))))
        assertFalse(movesBack(HermesUpdateUiState()))
    }

    @Test
    fun actionLabelsFollowTheWorkingState() {
        val idle = HermesUpdateUiState()
        assertEquals(HermesUpdateText("Check"), hermesUpdateActionLabel(HermesUpdateCardAction.Check, idle))
        assertEquals(
            HermesUpdateText("Checking…"),
            hermesUpdateActionLabel(HermesUpdateCardAction.Check, idle.copy(isChecking = true)),
        )
        assertEquals(HermesUpdateText("Check again"), hermesUpdateActionLabel(HermesUpdateCardAction.LookAgain, idle))
        assertEquals(
            HermesUpdateText("Checking…"),
            hermesUpdateActionLabel(HermesUpdateCardAction.LookAgain, idle.copy(isChecking = true)),
        )
        assertEquals(HermesUpdateText("Update…"), hermesUpdateActionLabel(HermesUpdateCardAction.Update, idle))
        assertEquals(HermesUpdateText("Move back…"), hermesUpdateActionLabel(HermesUpdateCardAction.MoveBack, idle))
        assertEquals(HermesUpdateText("Try again…"), hermesUpdateActionLabel(HermesUpdateCardAction.Retry, idle))
        assertEquals(HermesUpdateText("Check again"), hermesUpdateActionLabel(HermesUpdateCardAction.CheckAgain, idle))
        assertEquals(
            HermesUpdateText("Checking…"),
            hermesUpdateActionLabel(HermesUpdateCardAction.CheckAgain, idle.copy(isWorking = true)),
        )
    }
}
