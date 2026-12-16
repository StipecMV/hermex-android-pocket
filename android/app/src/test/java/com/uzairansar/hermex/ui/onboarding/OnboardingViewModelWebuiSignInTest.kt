package com.uzairansar.hermex.ui.onboarding

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.PersistentCookieJar
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.data.secure.SecretStore
import com.uzairansar.hermex.data.secure.ServerRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

/**
 * Issue #363 (iOS `AuthManager.unsupportedSignInMessage(for:)` 24-55, onboarding
 * `passwordValidationMessage`): a webui whose `/api/auth/status` says it signs in with single
 * sign-on or an identity proxy that did not authorize this request is never shown as a passkey-only
 * server asking for a password, and one the proxy already signed in asks for no password at all.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelWebuiSignInTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun aTrustedHeaderServerThatAlreadySignedUsInAsksForNoPassword() = runTest {
        val state = probeWebui(
            """{"auth_enabled":true,"logged_in":true,"password_auth_enabled":false,"trusted_auth_enabled":true}""",
        )

        assertEquals("Connection ok. Password not required.", state.message)
        assertFalse(state.messageIsError)
        assertFalse("the proxy already signed this client in", state.isPasswordRequired)
    }

    @Test
    fun anOidcOnlyServerSaysSingleSignOnInsteadOfPasskeys() = runTest {
        val state = probeWebui(
            """{"auth_enabled":true,"logged_in":false,"password_auth_enabled":false,"oidc_enabled":true}""",
        )

        assertEquals(AuthRepository.oidcOnlyMessage, state.message)
        assertEquals(true, state.messageIsError)
        assertFalse(state.isPasswordRequired)
    }

    @Test
    fun aTrustedHeaderServerWithoutASessionExplainsTheProxy() = runTest {
        val state = probeWebui(
            """{"auth_enabled":true,"logged_in":false,"password_auth_enabled":false,"trusted_auth_enabled":true}""",
        )

        assertEquals(AuthRepository.trustedAuthNotSignedInMessage, state.message)
        assertEquals(true, state.messageIsError)
        assertFalse(state.isPasswordRequired)
    }

    private suspend fun probeWebui(authStatusJson: String): OnboardingUiState {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/status" -> MockResponse.Builder()
                        .code(404)
                        .addHeader("Content-Type", "application/json")
                        .body("""{"error":"not found"}""")
                        .build()
                    "/health" -> json("""{"status":"ok","version":"0.23.5"}""")
                    "/api/auth/status" -> json(authStatusJson)
                    else -> json("""{}""")
                }
            }
            server.start()
            val secretStore = WebuiSignInSecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val okHttpClient = OkHttpClient.Builder().cookieJar(cookieJar).build()
            val repository = AuthRepository(
                registry = registry,
                clientFactory = { url ->
                    HermesApiClient(
                        baseUrl = url,
                        client = okHttpClient,
                        customHeaders = { registry.customHeaders(ServerRegistry.normalizedId(url)) },
                    )
                },
                probeClientFactory = { url, headers ->
                    HermesApiClient(baseUrl = url, client = okHttpClient, customHeaders = { headers })
                },
                cookieJar = cookieJar,
            )
            val viewModel = OnboardingViewModel(repository)
                .also { mainDispatcherRule.trackViewModel(it) }
            viewModel.updateServerUrl(server.url("/").toString())
            viewModel.testConnection()
            return withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    viewModel.state.first { !it.isBusy && it.reportedVersion != null }
                }
            }
        } finally {
            server.close()
        }
    }

    private fun json(body: String): MockResponse =
        MockResponse.Builder()
            .code(200)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()
}

private class WebuiSignInSecretStore : SecretStore {
    private val values = mutableMapOf<String, String>()

    override fun getString(key: String): String? = values[key]

    override fun putString(key: String, value: String) {
        values[key] = value
    }

    override fun remove(key: String) {
        values.remove(key)
    }

    override fun clearPrefix(prefix: String) {
        values.keys.filter { it.startsWith(prefix) }.forEach(values::remove)
    }

    override fun update(transform: (Map<String, String>) -> Map<String, String>) {
        val updated = transform(values.toMap())
        values.clear()
        values.putAll(updated)
    }
}
