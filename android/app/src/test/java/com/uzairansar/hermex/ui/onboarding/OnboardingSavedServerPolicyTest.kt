package com.uzairansar.hermex.ui.onboarding

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.data.secure.ServerAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The onboarding saved-server shortcut (iOS `OnboardingViewModel.opensSavedHermesServer`,
 * #1331): typing a saved dashboard's address from Connect switches to it without a probe.
 */
class OnboardingSavedServerPolicyTest {
    private fun account(id: String, kind: ServerKind?) = ServerAccount(
        id = id,
        urlString = id,
        displayName = "server",
        initials = "SE",
        kind = kind,
    )

    @Test
    fun aSavedDashboardsAddressSwitchesToIt() {
        val saved = account("https://hermes.example.com/", ServerKind.Dashboard)
        assertEquals(
            saved,
            OnboardingSavedServerPolicy.savedDashboardServer(
                typedAddress = "https://hermes.example.com",
                servers = listOf(saved),
            ),
        )
    }

    @Test
    fun aWebuiAtTheSameAddressKeepsTheNormalProbePath() {
        val webui = account("https://hermes.example.com/", ServerKind.Webui)
        assertNull(
            OnboardingSavedServerPolicy.savedDashboardServer(
                typedAddress = "https://hermes.example.com/",
                servers = listOf(webui),
            ),
        )
    }

    @Test
    fun anUnclassifiedRecordIsNotASavedDashboard() {
        val unknown = account("https://hermes.example.com/", null)
        assertNull(
            OnboardingSavedServerPolicy.savedDashboardServer(
                typedAddress = "hermes.example.com",
                servers = listOf(unknown),
            ),
        )
    }

    @Test
    fun anUnknownOrBlankAddressNamesNoServer() {
        val saved = account("https://hermes.example.com/", ServerKind.Dashboard)
        assertNull(OnboardingSavedServerPolicy.savedDashboardServer("https://other.example.com", listOf(saved)))
        assertNull(OnboardingSavedServerPolicy.savedDashboardServer("", listOf(saved)))
        assertNull(OnboardingSavedServerPolicy.savedDashboardServer("::not a url::", listOf(saved)))
    }
}
