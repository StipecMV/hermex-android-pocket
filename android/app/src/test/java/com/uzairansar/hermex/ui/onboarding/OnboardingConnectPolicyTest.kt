package com.uzairansar.hermex.ui.onboarding

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.model.SignInMethod
import com.uzairansar.hermex.data.repository.DetectedHost
import com.uzairansar.hermex.ui.settings.AddServerProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #434: the onboarding Connect screen's dashboard sign-in — the fields a probe shows
 * (`showsUsername`, `showsDashboardPassword`, `versionLine`) and the submit rule, ported from iOS
 * `OnboardingViewModel.showsHermesCredentials` / `canSubmit`.
 */
class OnboardingConnectPolicyTest {
    private val url = "https://dashboard.richtar.bratislava"
    private val dashboard = DetectedHost(
        kind = ServerKind.Dashboard,
        signInMethods = listOf(SignInMethod.Password, SignInMethod.Browser),
        version = "0.23.5",
        installId = "install-1",
    )

    private fun detectedWith(vararg methods: SignInMethod) =
        AddServerProbe.detected(dashboard.copy(signInMethods = methods.toList()), url)

    @Test
    fun aBlankAddressCannotSubmit() {
        assertFalse(OnboardingConnectPolicy.canSubmit(OnboardingUiState()))
    }

    @Test
    fun theWebuiPathSubmitsWithTheAddressAlone() {
        val state = OnboardingUiState(serverUrl = "https://hp-z6-workstation.example.ts.net:9443")

        assertFalse(state.showsUsername)
        assertTrue(OnboardingConnectPolicy.canSubmit(state))
    }

    @Test
    fun aDetectedDashboardShowsItsUsernameAndNeedsBothCredentials() {
        val detection = detectedWith(SignInMethod.Password, SignInMethod.Browser)
        val base = OnboardingUiState(serverUrl = url, detection = detection)

        assertTrue(base.showsUsername)
        assertTrue(base.showsDashboardPassword)
        assertTrue(base.versionLine == "Hermes 0.23.5")
        assertFalse(OnboardingConnectPolicy.canSubmit(base))
        assertFalse(OnboardingConnectPolicy.canSubmit(base.copy(username = "admin")))
        assertFalse(OnboardingConnectPolicy.canSubmit(base.copy(password = "pw")))
        assertTrue(OnboardingConnectPolicy.canSubmit(base.copy(username = "admin", password = "pw")))
        assertFalse(OnboardingConnectPolicy.canSubmit(base.copy(username = "  ", password = "pw")))
    }

    @Test
    fun aBrowserOnlyDashboardCanSubmitWithItsBrowserSignIn() {
        val state = OnboardingUiState(
            serverUrl = url,
            username = "admin",
            password = "secret",
            detection = detectedWith(SignInMethod.Browser),
        )

        assertFalse("a browser-only host shows no username field", state.showsUsername)
        assertFalse(state.showsPasswordField)
        assertTrue(OnboardingConnectPolicy.canSubmit(state))
        assertEquals("This server signs in through your browser.", state.browserHint)
        assertEquals("Sign In with Browser", state.submitTitle)
    }

    @Test
    fun anOpenDashboardCanSubmitWithoutCredentials() {
        val state = OnboardingUiState(
            serverUrl = url,
            detection = detectedWith(SignInMethod.Open),
        )

        assertFalse(state.showsPasswordField)
        assertTrue(OnboardingConnectPolicy.canSubmit(state))
        assertTrue(state.openDashboardWarning != null)
        assertEquals("Connect", state.submitTitle)
    }

    @Test
    fun thePickerSelectsTheBrowserMethodWhenBothAreOffered() {
        val detection = detectedWith(SignInMethod.Password, SignInMethod.Browser)
        val state = OnboardingUiState(serverUrl = url, detection = detection)

        assertTrue(state.offersSignInChoice)
        assertEquals(SignInMethod.Password, state.signInMethod)
        val browserState = state.copy(
            detection = AddServerProbe.selectSignInMethod(detection, SignInMethod.Browser),
        )
        assertFalse(browserState.showsUsername)
        assertTrue(OnboardingConnectPolicy.canSubmit(browserState))
        assertEquals("Sign In with Browser", browserState.submitTitle)
    }

    @Test
    fun editingTheAddressForgetsTheDashboardBackToTheWebuiRule() {
        val detection = detectedWith(SignInMethod.Password)

        val edited = AddServerProbe.afterEdit(detection, "https://other.example")

        assertFalse(edited.isDashboard)
        assertTrue(
            "with the probe gone the address is a plain webui again",
            OnboardingConnectPolicy.canSubmit(
                OnboardingUiState(serverUrl = "https://other.example", detection = edited),
            ),
        )
        assertTrue("the same address keeps the probe", AddServerProbe.afterEdit(detection, "  $url  ") == detection)
    }
}
