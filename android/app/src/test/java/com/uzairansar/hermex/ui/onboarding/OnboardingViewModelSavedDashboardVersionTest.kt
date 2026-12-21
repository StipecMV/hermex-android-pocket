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
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/**
 * The silent saved-dashboard switch from Connect refreshes the server's release from the host's
 * public `/health` (#546): a record saved before the version pin, or a host upgraded since the
 * last sign-in, must not leave Settings' Active Server Version row reading `Unknown`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelSavedDashboardVersionTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun switchingToASavedDashboardRefreshesItsReleaseFromHealth() = runTest {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/health" -> json("""{"status":"ok","version":"1.0.6"}""")
                    else -> json("""{}""")
                }
            }
            server.start()
            val secretStore = VersionSecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)
            val address = server.url("/").toString()
            // A dashboard saved before the pin existed: no release on the record.
            registry.activate(server.url("/"), kind = ServerKind.Dashboard)
            val saved = registry.snapshot.value.servers.single()
            assertNull(saved.serverVersion)

            val viewModel = OnboardingViewModel(repository)
                .also { mainDispatcherRule.trackViewModel(it) }
            viewModel.updateServerUrl(address)
            viewModel.connect()

            val settled = withContext(Dispatchers.Default) {
                withTimeout(5_000) { viewModel.state.first { it.isConnected } }
            }
            assertEquals("no error: ${settled.message}", null, settled.message)

            val refreshed = withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    repository.servers.first { snapshot ->
                        snapshot.servers.firstOrNull { it.id == saved.id }?.serverVersion == "1.0.6"
                    }
                }
            }
            assertEquals("1.0.6", refreshed.servers.single { it.id == saved.id }.serverVersion)
        } finally {
            server.close()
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

private class VersionSecretStore : SecretStore {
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
