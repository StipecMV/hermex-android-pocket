package com.uzairansar.hermex.ui.onboarding

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.PersistentCookieJar
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.data.secure.SecretStore
import com.uzairansar.hermex.data.secure.ServerRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * A saved dashboard whose session has expired must not swallow a fresh Connect: after Test
 * Connection detected the dashboard, Connect signs in with the typed credentials instead of
 * re-activating the stale server (which bounced straight back to onboarding).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelSavedDashboardConnectTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun aDetectedDashboardSignsInWithTypedCredentialsOverASavedServer() = runTest {
        val server = MockWebServer()
        val passwordLogins = AtomicInteger(0)
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/health" -> json("""{"status":"ok"}""")
                    "/api/status" -> json(
                        """{"auth_required":true,"auth_providers":["basic"],"auth_flows":["cookie","native_pkce"],"version":"1.0.6"}""",
                    )
                    "/auth/password-login" -> {
                        passwordLogins.incrementAndGet()
                        json("""{"ok":true,"next":"/"}""").newBuilder()
                            .addHeader("Set-Cookie", "session=dashboard; Path=/")
                            .build()
                    }
                    "/api/auth/me" -> json("""{"provider":"basic","user_id":"admin"}""")
                    else -> json("""{}""")
                }
            }
            server.start()
            val secretStore = ConnectSecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val repository = authRepository(registry, secretStore, cookieJar)
            val address = server.url("/").toString()
            // A dashboard saved earlier: its session is stale, the record stays in the registry.
            repository.addDashboardServer(address, "admin", "old")
            val saved = registry.snapshot.value.servers.single()
            repository.updateServerIdentity(saved, "Saved", "S", "#FFD700")
            assertEquals(ServerKind.Dashboard, saved.kind)

            val viewModel = OnboardingViewModel(repository)
                .also { mainDispatcherRule.trackViewModel(it) }
            viewModel.updateServerUrl(address)
            viewModel.testConnection()
            awaitState(viewModel) { it.detection.isDashboard && !it.isBusy }

            val before = passwordLogins.get()
            viewModel.updateUsername("admin")
            viewModel.updatePassword("new-secret")
            viewModel.connect()
            val settled = withContext(Dispatchers.Default) {
                withTimeout(8_000) { viewModel.state.first { it.isConnected || it.message != null } }
            }
            assertEquals("no error: ${settled.message}", null, settled.message)
            assertTrue("signed in", settled.isConnected)

            assertEquals("Connect must sign in with the typed credentials", before + 1, passwordLogins.get())
            assertTrue("a fresh login replaced the stale session", passwordLogins.get() >= 2)
        } finally {
            server.close()
        }
    }

    private suspend fun awaitState(
        viewModel: OnboardingViewModel,
        predicate: (OnboardingUiState) -> Boolean,
    ) {
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { viewModel.state.first(predicate) }
        }
    }

    private fun authRepository(
        registry: ServerRegistry,
        secretStore: SecretStore,
        cookieJar: PersistentCookieJar = PersistentCookieJar(secretStore),
    ): AuthRepository {
        val okHttpClient = OkHttpClient.Builder().cookieJar(cookieJar).build()
        return AuthRepository(
            registry = registry,
            clientFactory = { url ->
                HermesApiClient(
                    baseUrl = url,
                    client = okHttpClient,
                    customHeaders = { registry.customHeaders(ServerRegistry.normalizedId(url)) },
                )
            },
            probeClientFactory = { url, headers ->
                HermesApiClient(
                    baseUrl = url,
                    client = okHttpClient,
                    customHeaders = { headers },
                )
            },
            cookieJar = cookieJar,
        )
    }

    private fun json(body: String): MockResponse =
        MockResponse.Builder()
            .code(200)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()
}

private class ConnectSecretStore : SecretStore {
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
