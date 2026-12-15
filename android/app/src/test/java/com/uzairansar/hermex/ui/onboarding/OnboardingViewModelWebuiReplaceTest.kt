package com.uzairansar.hermex.ui.onboarding

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.ServerKind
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
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * iOS f56f4df8 (#1032, issue #1027): a dashboard where a webui server is saved stops Connect
 * with "A webui server is saved at this address." and offers Replace…, which signs in first and
 * only then swaps the servers, keeping the webui server's identity (#365, #412).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelWebuiReplaceTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun aDashboardAtASavedWebuiAddressReplacesItOnlyAfterItsSignInSucceeds() = runTest {
        val server = MockWebServer()
        val passwordLogins = AtomicInteger(0)
        val refusesSignIn = AtomicBoolean(true)
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/health" -> json("""{"status":"ok"}""")
                    "/api/auth/status" -> json("""{"auth_enabled":false,"password_auth_enabled":true}""")
                        .newBuilder()
                        .addHeader("Set-Cookie", "session=webui; Path=/")
                        .build()
                    "/api/status" -> json(
                        """{"auth_required":true,"auth_providers":["basic"],"version":"0.23.5"}""",
                    )
                    "/auth/password-login" -> {
                        passwordLogins.incrementAndGet()
                        if (refusesSignIn.get()) {
                            MockResponse.Builder()
                                .code(401)
                                .addHeader("Content-Type", "application/json")
                                .body("""{"error":"invalid_credentials"}""")
                                .build()
                        } else {
                            json("""{"ok":true,"next":"/"}""")
                                .newBuilder()
                                .addHeader("Set-Cookie", "session=dashboard; Path=/")
                                .build()
                        }
                    }
                    "/api/auth/me" -> json("""{"provider":"basic","user_id":"ada"}""")
                    else -> json("""{}""")
                }
            }
            server.start()
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val repository = authRepository(registry, secretStore, cookieJar)
            val address = server.url("/").toString()
            // A webui server saved at the address with its own identity.
            repository.configure(address, password = "")
            val webui = requireNotNull(registry.activeServer())
            repository.updateServerIdentity(webui, "Studio Mac", "SM", "#34C759")
            val viewModel = OnboardingViewModel(repository)
                .also { mainDispatcherRule.trackViewModel(it) }

            viewModel.updateServerUrl(address)
            // The first Connect only finds the dashboard.
            viewModel.connect()
            awaitState(viewModel) { it.detection.isDashboard && !it.isBusy }
            viewModel.updateUsername("me")
            viewModel.updatePassword("secret")

            // The second Connect stops on the saved webui server and offers Replace…, with no
            // sign-in attempt at all.
            viewModel.connect()
            awaitState(viewModel) { it.offersWebuiReplace && !it.isBusy }
            assertEquals("A webui server is saved at this address.", viewModel.state.value.message)
            assertEquals("no sign-in before Replace", 0, passwordLogins.get())

            // A refused sign-in leaves the webui server as it was.
            viewModel.connectReplacingWebuiServer()
            awaitState(viewModel) {
                !it.isBusy && it.messageIsError && !it.offersWebuiReplace && it.message != null
            }
            assertEquals(listOf(ServerKind.Webui), registry.snapshot.value.servers.map { it.kind })
            assertEquals("Studio Mac", registry.activeServer()?.displayName)
            assertEquals("webui", cookieJar.loadForRequest(server.url("/")).single { it.name == "session" }.value)
            assertEquals(1, passwordLogins.get())

            // The confirmed Replace signs in once and swaps the servers, keeping the webui's
            // name and colour.
            refusesSignIn.set(false)
            viewModel.connectReplacingWebuiServer()
            awaitState(viewModel) { it.isConnected && !it.isBusy }

            assertEquals(listOf(ServerKind.Dashboard), registry.snapshot.value.servers.map { it.kind })
            assertEquals("Studio Mac", registry.activeServer()?.displayName)
            assertEquals("SM", registry.activeServer()?.initials)
            assertEquals("#34C759", registry.activeServer()?.headerLogoColorHex)
            assertEquals("dashboard", cookieJar.loadForRequest(server.url("/")).single { it.name == "session" }.value)
            assertEquals(2, passwordLogins.get())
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

private class InMemorySecretStore : SecretStore {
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
