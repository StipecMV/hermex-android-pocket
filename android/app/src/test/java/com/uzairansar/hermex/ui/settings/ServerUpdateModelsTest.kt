package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.model.HermesUpdateCheck
import com.uzairansar.hermex.core.model.HermesUpdateOffer
import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.model.UpdateTargetInfo
import com.uzairansar.hermex.core.model.UpdatesApplyResponse
import com.uzairansar.hermex.core.model.UpdatesCheckResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerUpdateModelsTest {
    @Test
    fun checkResponseDistinguishesForcedOutcomes() {
        assertEquals(
            ForcedUpdateCheckOutcome.UpdateAvailable(3),
            UpdatesCheckResponse(webui = UpdateTargetInfo(behind = 3)).forcedCheckOutcome(),
        )
        assertEquals(
            ForcedUpdateCheckOutcome.UpToDate,
            UpdatesCheckResponse(webui = UpdateTargetInfo(behind = 0)).forcedCheckOutcome(),
        )
        assertEquals(
            ForcedUpdateCheckOutcome.Disabled,
            UpdatesCheckResponse(disabled = true).forcedCheckOutcome(),
        )
        assertEquals(
            ForcedUpdateCheckOutcome.Error,
            UpdatesCheckResponse(webui = UpdateTargetInfo(error = "fetch failed")).forcedCheckOutcome(),
        )
        assertEquals(
            ForcedUpdateCheckOutcome.Error,
            UpdatesCheckResponse(webui = UpdateTargetInfo(behind = 1, staleCheck = true)).forcedCheckOutcome(),
        )
    }

    @Test
    fun passiveUpdateStateCollapsesDisabledAndErrors() {
        assertEquals(
            WebUiUpdateState.UpdateAvailable(2),
            UpdatesCheckResponse(webui = UpdateTargetInfo(behind = 2)).webUiUpdateState(),
        )
        assertEquals(
            WebUiUpdateState.UpToDate,
            UpdatesCheckResponse(webui = UpdateTargetInfo(behind = 0)).webUiUpdateState(),
        )
        assertEquals(
            WebUiUpdateState.Unavailable,
            UpdatesCheckResponse(disabled = true).webUiUpdateState(),
        )
    }

    private fun hostCheck(behind: Int?, updateAvailable: Boolean = true, offer: HermesUpdateOffer = HermesUpdateOffer.Update) =
        HermesUpdateCheck(
            installMethod = "git",
            currentVersion = "1.0.6",
            behind = behind,
            updateAvailable = updateAvailable,
            canApply = true,
            updateCommand = "hermes update",
            message = null,
            offer = offer,
        )

    @Test
    fun unknownBehindKeepsUpdateAvailableWithoutACount() {
        // #564: the host's -1 sentinel and an omitted count must never fabricate "1 behind".
        assertEquals(
            ForcedUpdateCheckOutcome.UpdateAvailable(null),
            hostCheck(behind = -1).forcedCheckOutcome(),
        )
        assertEquals(
            ForcedUpdateCheckOutcome.UpdateAvailable(null),
            hostCheck(behind = null).forcedCheckOutcome(),
        )
        assertEquals(
            WebUiUpdateState.UpdateAvailable(null),
            hostCheck(behind = -1).webUiUpdateState(),
        )
        assertEquals(
            WebUiUpdateState.UpdateAvailable(null),
            hostCheck(behind = 2, updateAvailable = false, offer = HermesUpdateOffer.MoveBack)
                .copy(behind = null).webUiUpdateState(),
        )
    }

    @Test
    fun knownBehindKeepsTheHostCount() {
        assertEquals(
            ForcedUpdateCheckOutcome.UpdateAvailable(2),
            hostCheck(behind = 2).forcedCheckOutcome(),
        )
        assertEquals(
            WebUiUpdateState.UpdateAvailable(2),
            hostCheck(behind = 2).webUiUpdateState(),
        )
    }

    @Test
    fun updateCheckResponseKeepsUnknownCountWithoutInventingOne() {
        assertEquals(
            ForcedUpdateCheckOutcome.UpdateAvailable(null),
            UpdatesCheckResponse(
                webui = UpdateTargetInfo(behind = -1, updateAvailable = true),
            ).forcedCheckOutcome(),
        )
        assertEquals(
            WebUiUpdateState.UpdateAvailable(null),
            UpdatesCheckResponse(
                webui = UpdateTargetInfo(behind = null, updateAvailable = true),
            ).webUiUpdateState(),
        )
    }

    @Test
    fun forcedUpdateTitleShowsCountOnlyWhenKnown() {
        assertEquals("Update available", forcedUpdateTitle(ForcedUpdateCheckOutcome.UpdateAvailable(-1)))
        assertEquals("Update available", forcedUpdateTitle(ForcedUpdateCheckOutcome.UpdateAvailable(null)))
        assertEquals("Update available", forcedUpdateTitle(ForcedUpdateCheckOutcome.UpdateAvailable(0)))
        assertEquals("Update available - 2 behind", forcedUpdateTitle(ForcedUpdateCheckOutcome.UpdateAvailable(2)))
    }

    @Test
    fun applyOutcomePrioritizesRestartBlockedBeforeOkFalse() {
        assertEquals(
            ServerUpdateApplyOutcome.RestartBlocked,
            UpdatesApplyResponse(ok = false, restartBlocked = true).applyOutcome(),
        )
        assertEquals(
            ServerUpdateApplyOutcome.Applying,
            UpdatesApplyResponse(ok = true, restartScheduled = true).applyOutcome(),
        )
        assertEquals(
            ServerUpdateApplyOutcome.Failed,
            UpdatesApplyResponse(ok = false, conflict = true).applyOutcome(),
        )
        assertEquals(
            "Server said no",
            UpdatesApplyResponse(message = " Server said no ").displayMessage("Fallback"),
        )
    }

    /** #700: only a webui server gets the webui update row; a Hermes host has its own card. */
    @Test
    fun onlyAWebuiServerShowsTheWebuiUpdateRow() {
        assertTrue(showsServerUpdateControls(ServerKind.Webui))
        assertFalse(showsServerUpdateControls(ServerKind.Dashboard))
        assertFalse(showsServerUpdateControls(null))
    }
}
