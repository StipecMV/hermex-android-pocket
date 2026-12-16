package com.uzairansar.hermex.ui.onboarding

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.network.CustomHeader
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.PersistentCookieJar
import com.uzairansar.hermex.data.connection.BotConnection
import com.uzairansar.hermex.data.connection.BotConnectionAddress
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.data.secure.BotConnectionStore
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
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/**
 * iOS `AuthManagerStateTests.testASavedSignInIsOfferedOnlyAtExactlyTheSameAddress` (#364):
 * onboarding's Add/Connect flow offers a webui server's saved Hermes sign-in by server name and
 * copies it into the fields; an edit moving to another parsed address drops its copies.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelSavedSignInTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun offersSavedSignInByNameAndDropsItsCopiesWhenAddressMoves() = runTest {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/status" -> json(
                        """{"auth_required":true,"auth_providers":["basic"],"version":"0.23.5","install_id":"install-1"}""",
                    )
                    else -> json("""{}""")
                }
            }
            server.start()
            val secretStore = SavedSignInSecretStore()
            val registry = ServerRegistry(secretStore)
            val webui = registry.activate(
                url = "https://webui.example:8787/".toHttpUrl(),
                displayName = "Studio Mac",
                kind = ServerKind.Webui,
            )
            val address = BotConnectionAddress.absoluteString(
                BotConnection.address(server.url("/").toString()),
            )
            val side = BotConnection(
                id = "side",
                name = "Side",
                address = address,
                username = "me",
                password = "saved",
                installID = "install-1",
                headers = listOf(CustomHeader("CF-Access-Client-Id", "id.access")),
            )
            BotConnectionStore(secretStore).save(side, webui.urlString)
            val cookieJar = PersistentCookieJar(secretStore)
            val okHttpClient = OkHttpClient.Builder().cookieJar(cookieJar).build()
            val repository = AuthRepository(
                registry = registry,
                clientFactory = { url -> HermesApiClient(baseUrl = url, client = okHttpClient) },
                probeClientFactory = { url, headers ->
                    HermesApiClient(baseUrl = url, client = okHttpClient, customHeaders = { headers })
                },
                cookieJar = cookieJar,
            )
            val viewModel = OnboardingViewModel(repository)
                .also { mainDispatcherRule.trackViewModel(it) }

            viewModel.updateServerUrl(address)
            viewModel.testConnection()
            val detected = withContext(Dispatchers.Default) {
                withTimeout(5_000) { viewModel.state.first { it.detection.isDashboard && !it.isBusy } }
            }
            assertEquals(listOf("Studio Mac"), detected.savedSignIns.map { it.serverName })

            viewModel.useSavedSignIn(detected.savedSignIns.single())
            val filled = viewModel.state.value
            assertEquals("me", filled.username)
            assertEquals("saved", filled.password)
            assertEquals("CF-Access-Client-Id: id.access", filled.customHeadersText)
            assertEquals("Studio Mac", filled.reusedSignIn?.serverName)

            viewModel.updateServerUrl("https://other.example")
            val moved = viewModel.state.value
            assertEquals("", moved.username)
            assertEquals("", moved.password)
            assertEquals("", moved.customHeadersText)
            assertNull(moved.reusedSignIn)
            assertEquals(true, moved.savedSignIns.isEmpty())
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

private class SavedSignInSecretStore : SecretStore {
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
