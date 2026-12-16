package com.uzairansar.hermex.data.connection

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.network.CustomHeader
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.PersistentCookieJar
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.data.secure.BotConnectionStore
import com.uzairansar.hermex.data.secure.SecretStore
import com.uzairansar.hermex.data.secure.ServerRegistry
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `AuthManagerStateTests.testASavedSignInIsOfferedOnlyAtExactlyTheSameAddress`
 * (`AuthManager.savedHermesSignIns(at:)`, `AuthManager.swift:425-444`, #364).
 */
class SavedHermesSignInsTest {
    @Test
    fun offersOnlyWebuiSignInsAtTheExactParsedAddressNeverByInstallId() {
        val secretStore = MemorySecretStore()
        val registry = ServerRegistry(secretStore)
        val webui = registry.activate(
            url = "https://webui.example:8787/".toHttpUrl(),
            displayName = "Studio Mac",
            kind = ServerKind.Webui,
        )
        val store = BotConnectionStore(secretStore)
        val side = BotConnection(
            id = "side",
            name = "Side",
            address = "https://HERMES.example:9119/login?next=%2F",
            username = "me",
            password = "saved",
            installID = "install-1",
            headers = listOf(CustomHeader("CF-Access-Client-Id", "id.access")),
        )
        store.save(side, webui.urlString)
        val repository = repository(registry, secretStore)

        val offered = repository.savedHermesSignInsAt("hermes.example:9119")
        assertEquals(listOf("Studio Mac"), offered.map { it.serverName })
        assertEquals(side, offered.single().connection)

        // The same install_id at another address is never offered.
        assertTrue(repository.savedHermesSignInsAt("https://other.example").isEmpty())

        // A dashboard server at the address is not a webui server keeping a side sign-in.
        registry.activate(
            url = "https://dashboard.example/".toHttpUrl(),
            displayName = "Dashboard",
            kind = ServerKind.Dashboard,
        )
        store.save(side.copy(address = "https://dashboard.example"), "https://dashboard.example/")
        assertTrue(repository.savedHermesSignInsAt("https://dashboard.example").isEmpty())
    }

    @Test
    fun namesTheServerAsSettingsServersDoesWhenItHasNoDisplayName() {
        val secretStore = MemorySecretStore()
        val registry = ServerRegistry(secretStore)
        val webui = registry.activate(
            url = "https://webui.example:8787/".toHttpUrl(),
            kind = ServerKind.Webui,
        )
        val store = BotConnectionStore(secretStore)
        store.save(
            BotConnection(address = "https://hermes.example", username = "me", password = "saved"),
            webui.urlString,
        )
        val repository = repository(registry, secretStore)

        val offered = repository.savedHermesSignInsAt("https://hermes.example/")
        assertEquals(listOf("webui.example"), offered.map { it.serverName })
    }

    @Test
    fun addingADashboardServerSavesItsSignInUnderItsAddress() = runBlocking {
        val server = MockWebServer()
        try {
            server.dispatcher = object : mockwebserver3.Dispatcher() {
                override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/status" -> json(
                        """{"auth_required":true,"auth_providers":["basic"],"version":"0.23.5","install_id":"install-9"}""",
                    )
                    "/auth/password-login" -> json("""{"ok":true,"next":"/"}""")
                    "/api/auth/me" -> json("""{"provider":"basic","user_id":"ada"}""")
                    else -> json("""{}""")
                }
            }
            server.start()
            val secretStore = MemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = repository(registry, secretStore)
            val headers = listOf(CustomHeader("CF-Access-Client-Id", "id.access"))
            val address = server.url("/").toString()

            repository.addDashboardServer(
                serverUrlString = address,
                username = "me",
                password = "secret",
                customHeaders = headers,
            )

            val saved = repository.botConnectionStore.load(address)
            assertEquals("me", saved?.username)
            assertEquals("secret", saved?.password)
            assertEquals("0.23.5", saved?.hermesVersion)
            assertEquals("install-9", saved?.installID)
            assertEquals(headers, saved?.headers)
            assertEquals("https://hermes.example", BotConnectionAddress.absoluteString(
                BotConnection.address("https://HERMES.example/"),
            ))
        } finally {
            server.close()
        }
    }

    private fun repository(registry: ServerRegistry, secretStore: SecretStore): AuthRepository {
        val cookieJar = PersistentCookieJar(secretStore)
        val okHttpClient = OkHttpClient.Builder().cookieJar(cookieJar).build()
        return AuthRepository(
            registry = registry,
            clientFactory = { url ->
                HermesApiClient(baseUrl = url, client = okHttpClient)
            },
            probeClientFactory = { url, headers ->
                HermesApiClient(baseUrl = url, client = okHttpClient, customHeaders = { headers })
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

private class MemorySecretStore : SecretStore {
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
