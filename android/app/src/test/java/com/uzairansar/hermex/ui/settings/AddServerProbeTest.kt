package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.model.SignInCopy
import com.uzairansar.hermex.core.model.SignInMethod
import com.uzairansar.hermex.data.repository.DetectedHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Add Server sheet's pure state transitions: what a probe found, what an edit to the
 * address drops (iOS `invalidateProbedAuthStatusIfNeeded` / `forgetProbe`), which sign-in the
 * dialog can complete, and what it says when this build cannot complete the host's only one.
 */
class AddServerProbeTest {
    private val dashboard = DetectedHost(
        kind = ServerKind.Dashboard,
        signInMethods = listOf(SignInMethod.Password, SignInMethod.Browser),
        version = "0.23.5",
        installId = "install-1",
    )

    @Test
    fun aDetectedDashboardStartsOnTheHostsFirstOfferedMethod() {
        val detection = AddServerProbe.detected(dashboard, "hermes.example.com")

        assertEquals(ServerKind.Dashboard, detection.kind)
        assertEquals(SignInMethod.Password, detection.signInMethod)
        assertEquals(listOf(SignInMethod.Password, SignInMethod.Browser), detection.signInMethods)
        assertEquals("Hermes 0.23.5", detection.versionLine)
        assertTrue(detection.showsUsername)
        assertTrue(detection.showsDashboardPassword)
        assertTrue(detection.offersSignInChoice)
        assertNull(detection.unsupportedCopy)
        assertFalse(detection.isUnsupported)
    }

    @Test
    fun editingTheAddressForgetsEverythingTheOldOneAnsweredIncludingThePassword() {
        val detected = AddServerProbe.detected(dashboard, "hermes.example.com")
        assertEquals(detected, AddServerProbe.afterEdit(detected, "  hermes.example.com  "))

        val edited = AddServerProbe.afterEdit(detected, "other.example.com")

        assertEquals(AddServerDetection(), edited)
        assertNull(edited.kind)
        assertNull(edited.version)
        assertTrue(edited.signInMethods.isEmpty())
        assertFalse(edited.showsUsername)
        assertNull(edited.versionLine)
        assertNull(edited.unsupportedCopy)
    }

    @Test
    fun editingTheHeadersForgetsWhatTheProbeSawForThem() {
        val detected = AddServerProbe.detected(dashboard, "hermes.example.com")

        assertEquals(AddServerDetection(), AddServerProbe.afterHeadersEdit(detected))
        assertEquals(AddServerDetection(), AddServerProbe.afterHeadersEdit(AddServerDetection()))
    }

    @Test
    fun anAddressThatWasNeverProbedKeepsItsEmptyDetection() {
        assertEquals(AddServerDetection(), AddServerProbe.afterEdit(AddServerDetection(), "hermes.example.com"))
    }

    @Test
    fun aBrowserOnlyHostOffersAWORKINGBrowserSignIn() {
        val browserOnly = AddServerProbe.detected(
            dashboard.copy(signInMethods = listOf(SignInMethod.Browser)),
            "hermes.example.com",
        )

        assertEquals(SignInMethod.Browser, browserOnly.signInMethod)
        assertNull(browserOnly.unsupportedCopy)
        assertFalse(browserOnly.isUnsupported)
        assertFalse(browserOnly.offersSignInChoice)
        assertTrue(browserOnly.isBrowserSignIn)
        assertEquals("This server signs in through your browser.", browserOnly.browserHint)
        assertEquals("Sign In with Browser", AddServerProbe.submitTitle(browserOnly))
        assertFalse(browserOnly.showsUsername)
        assertTrue(AddServerProbe.canSubmit(browserOnly, "hermes.example.com", "", ""))
    }

    @Test
    fun aPickerOverPasswordAndBrowserKeepsOnlyAnOfferedMethod() {
        val detected = AddServerProbe.detected(dashboard, "hermes.example.com")

        val browser = AddServerProbe.selectSignInMethod(detected, SignInMethod.Browser)
        assertEquals(SignInMethod.Browser, browser.signInMethod)
        assertFalse(browser.showsUsername)
        assertEquals("Sign In with Browser", AddServerProbe.submitTitle(browser))
        assertTrue(AddServerProbe.canSubmit(browser, "hermes.example.com", "", ""))

        val switchedBack = AddServerProbe.selectSignInMethod(browser, SignInMethod.Password)
        assertEquals(SignInMethod.Password, switchedBack.signInMethod)
        assertTrue(switchedBack.showsUsername)

        assertEquals("an open method is not offered here", detected, AddServerProbe.selectSignInMethod(detected, SignInMethod.Open))
        assertEquals(
            "a host offering only the password cannot pick the browser",
            browser.copy(signInMethods = listOf(SignInMethod.Browser)),
            AddServerProbe.selectSignInMethod(browser.copy(signInMethods = listOf(SignInMethod.Browser)), SignInMethod.Password),
        )
    }

    @Test
    fun submitTitlesMatchIos() {
        assertEquals("Continue", AddServerProbe.submitTitle(AddServerDetection()))
        assertEquals("Connect", AddServerProbe.submitTitle(AddServerDetection(), webuiNeedsPassword = true))
        assertEquals("Connect", AddServerProbe.submitTitle(AddServerProbe.detected(dashboard, "hermes.example.com")))
        assertEquals(
            "Sign In with Browser",
            AddServerProbe.submitTitle(
                AddServerProbe.detected(
                    dashboard.copy(signInMethods = listOf(SignInMethod.Browser)),
                    "hermes.example.com",
                ),
            ),
        )
    }

    @Test
    fun anOpenDashboardSignsInWithoutCredentials() {
        val open = AddServerProbe.detected(
            dashboard.copy(signInMethods = listOf(SignInMethod.Open)),
            "hermes.example.com",
        )

        assertTrue(open.hasNoCredentials)
        assertEquals(SignInCopy.OpenDashboard, open.openDashboardWarning)
        assertNull(open.unsupportedCopy)
        assertFalse(open.isUnsupported)
        assertNull(open.versionLine)
        assertFalse(open.offersSignInChoice)
        assertEquals("Connect", AddServerProbe.submitTitle(open))
        assertTrue(AddServerProbe.canSubmit(open, "hermes.example.com", "", ""))
    }

    @Test
    fun theOpenDashboardWarningBelongsToTheAddressAndItsProbe() {
        val open = AddServerProbe.detected(
            dashboard.copy(signInMethods = listOf(SignInMethod.Open)),
            "hermes.example.com",
        )
        assertEquals(open, AddServerProbe.afterEdit(open, "hermes.example.com"))
        assertEquals(SignInCopy.OpenDashboard, open.openDashboardWarning)

        val edited = AddServerProbe.afterEdit(open, "other.example.com")
        assertNull(edited.openDashboardWarning)
        assertFalse(edited.hasNoCredentials)
        assertNull(AddServerProbe.afterHeadersEdit(open).openDashboardWarning)
    }

    @Test
    fun aDashboardWithAPasswordOffersNoOpenWarning() {
        val detection = AddServerProbe.detected(dashboard, "hermes.example.com")
        assertFalse(detection.hasNoCredentials)

        assertNull(detection.openDashboardWarning)
        assertNull(
            AddServerProbe.detected(
                dashboard.copy(signInMethods = listOf(SignInMethod.Browser)),
                "hermes.example.com",
            ).openDashboardWarning,
        )
    }

    @Test
    fun aDashboardPasswordSignInNeedsBothCredentials() {
        val detection = AddServerProbe.detected(dashboard, "hermes.example.com")

        assertFalse(AddServerProbe.canSubmit(detection, "hermes.example.com", username = "", password = "p"))
        assertFalse(AddServerProbe.canSubmit(detection, "hermes.example.com", username = "u", password = ""))
        assertTrue(AddServerProbe.canSubmit(detection, "hermes.example.com", username = "u", password = "p"))
    }

    @Test
    fun anUnprobedAddressCanBeSubmittedAndABlankOneCannot() {
        assertFalse(AddServerProbe.canSubmit(AddServerDetection(), address = "  ", username = "", password = ""))
        assertTrue(AddServerProbe.canSubmit(AddServerDetection(), address = "hermes.example.com", username = "", password = ""))
    }

    @Test
    fun aWebuiThatAnsweredAJsonUnauthorizedIsSubmittedOnTheWebuiPath() {
        // The address answered /api/status with the webui's own 401, so it is no dashboard and the
        // next tap goes straight to the webui sign-in without probing again (#170).
        val asked = AddServerProbe.webuiAnswered("webui.example.com")

        assertFalse(asked.isDashboard)
        assertTrue(AddServerProbe.canSubmit(asked, "webui.example.com", username = "", password = ""))
        assertEquals(asked, AddServerProbe.afterEdit(asked, "webui.example.com"))
    }

    @Test
    fun aWebuiThatAskedForItsPasswordIsRememberedAgainstItsAddress() {
        val asked = AddServerProbe.webuiAnswered("webui.example.com")

        assertNull(asked.kind)
        assertFalse(asked.isDashboard)
        assertEquals(asked, AddServerProbe.afterEdit(asked, "webui.example.com"))
        assertEquals(AddServerDetection(), AddServerProbe.afterEdit(asked, "moved.example.com"))
    }
}
